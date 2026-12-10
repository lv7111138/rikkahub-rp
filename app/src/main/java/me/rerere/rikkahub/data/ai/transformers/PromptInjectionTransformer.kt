package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.SelectiveLogicSerializer
import me.rerere.rikkahub.data.model.TavernBookEntry
import me.rerere.rikkahub.data.model.TavernCharacterData
import me.rerere.rikkahub.data.model.extractContextForMatching
import me.rerere.rikkahub.data.model.isTriggered
import me.rerere.rikkahub.data.model.matchedKeyScore
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlin.uuid.Uuid

/**
 * 提示词注入转换器（世界书 / 模式注入）。
 *
 * # 来源
 * 整份实现从扩展规范 `data/ai/transformers/PromptInjectionTransformer.kt`（1117 行）搬过来，
 * 行为逐条对齐官方 SillyTavern `world-info.js`：
 *
 * | 源分支 | 本文件实现 |
 * |---|---|
 * | 常驻条目（`constant`） | [collectInjections] 扫描循环里的 `entry.constantActive` 分支 |
 * | 关键词 / 二级关键词 / 整词 / 正则 key | `isTriggered` + `keyMatches` + `parseRegexFromString`（模型层） |
 * | `selective` + `selectiveLogic`(AND_ANY/AND_ALL/NOT_ANY/NOT_ALL/OR_ANY) | 同上（模型层，见 `Assistant.kt`） |
 * | 概率抽样（`useProbability` / `probability`，sticky 免掷） | 组选后的 `accepted` 循环 + `failedProbabilityIds` |
 * | 分组竞争（`group` / `inclusionGroup` / `groupWeight` / `groupOverride` / `useGroupScoring`） | [selectGroupWinners] |
 * | `sticky` / `cooldown`（含 sticky 到期自动进冷却） | [handleStickyCooldown] / [tickSticky] / [tickCooldowns] |
 * | `delay`（消息数未到不激活） | 扫描循环里的 `entry.delay > 0 && nonSystemMessages.size < entry.delay` |
 * | `scanDepth`（条目级 → 全局深度 + skew） | 扫描循环里的 `entry.scanDepth ?: (worldInfoDepth + skew)` |
 * | 二次扫描 / 递归 / `delayUntilRecursion` / `excludeRecursion` / `preventRecursion` / `max_recursion_steps` | 扫描循环的 `while (scanState)` 状态机 |
 * | `min_activations` 深度递增重扫 | 状态机里的 `MIN_ACTIVATIONS` 分支（`skew++`） |
 * | `match_*`（按角色卡字段/人设扩展扫描面） | `buildCharScanContext` |
 * | 注入位置（before/after_char、antagonize、after_dialog、em_top/em_bottom、at_depth…） | [applyInjections] |
 * | 尾部锚点冻结（避免 agentic 每步推移注入点） | [applyInjections] 的 `resolveTailIndex` |
 * | 按用户轮冻结激活集合 / 概率掷点 | `frozenTurnInjections` + `lastTickedUserTurn` |
 * | `vectorized` 向量检索 | **未移植**（本仓库没有嵌入检索链路，见下） |
 *
 * # 适配（目标仓库没有的上下文）
 * - **人设（persona）**：`TransformerContext` 里没有 personas，`personaDescription` 恒为 `""`，
 *   因此 `matchPersonaDescription` 条目**只跳过该条匹配条件**（不额外往扫描文本里拼人设），
 *   其余条件照常参与匹配 —— 不会因为取不到人设而整条失效。
 * - **群聊 / 多角色**：本仓库没有群聊上下文，`match_*` 里凡是"另一个角色"的字段都不存在，
 *   按同样的"取不到就跳过该条件"处理。
 * - **生成类型（triggers）**：`TransformerContext` 没有 generation type，这里固定按 `"normal"`
 *   过滤（`triggers=["swipe"]` 这种条目在普通发送时不激活；swipe/continue 也按 normal 走）。
 * - **会话级注入绑定**：源仓库已废弃会话级绑定（`PreferenceStoreV4Migration`），这里同样只认
 *   `assistant.modeInjectionIds` / `assistant.lorebookIds`。
 * - **`vectorized`**：本仓库没有 `VectorStoreCache` / 嵌入模型解析链路，`vectorized=true` 的条目
 *   **跳过向量激活**：仍按关键词路径参与匹配；关键词为空则不激活（官方此时只靠向量）。
 *   字段与导入已经落地，等第二批接上嵌入检索即可生效。
 * - **全局世界书参数**：源仓库这些值来自 `Settings.worldInfo*`（worldInfoBudget / worldInfoDepth /
 *   worldInfoRecursive / worldInfoMaxRecursionSteps / worldInfoMinActivations / …）。本仓库已把那 10 个
 *   字段搬进 `data/datastore/Settings.kt` 并登记到 `SETTINGS_FIELDS`，由
 *   [Settings.toWorldInfoRuntime] 一次性取出、喂给 [transformMessages] 的同名参数。
 *   [WorldInfoRuntimeDefaults] 现在只剩"默认参数值"这一个角色（单测/直接调用方用），
 *   且必须与设置字段默认值逐项相等。
 * - **`vectorStorage{Enabled,Threshold,ScanDepth}` 三个字段没有搬**：本仓库没有世界书向量激活链路
 *   （见上面 `vectorized` 一条），搬过来就只是三个改不动的假开关；等嵌入检索接上再补
 *   （理由与清单记在 `docs/PORT_NOTES.md` 未实现项）。
 * - **优先级顺序**：扩展规范按 `order`（= 本仓库的 `priority`）**升序**注入（先写的在前），
 *   见 `PromptInjectionTransformer.kt:469-471`。本仓库原先用 `sortedByDescending`，已按扩展规范翻回
 *   [transformMessages] 里的 `sortedBy { it.priority }`（单测同步改成断言升序）。
 * - **`AUTHOR_NOTE`**：本仓库没有「作者备注位置」设置，`InjectionPosition` 里不引入该档，
 *   导入时落 `AT_DEPTH`（见导入器）。
 */
object PromptInjectionTransformer : InputMessageTransformer {

    // 粘性追踪：assistantId:conversationId → (injectionId → 剩余轮数)
    // ConcurrentHashMap：单例 transformer 被并发生成共享，普通 HashMap 会丢条目/CME
    private val stickyTracker = ConcurrentHashMap<String, MutableMap<Uuid, Int>>()

    // 冷却追踪：assistantId:conversationId → (injectionId → 剩余冷却轮数)
    private val cooldownTracker = ConcurrentHashMap<String, MutableMap<Uuid, Int>>()

    // 已推进过的用户轮（agentic 步骤去重）
    private val lastTickedUserTurn = ConcurrentHashMap<String, String>()

    // 按用户轮冻结的世界书注入：agentic 工具循环每步重跑本 transformer，若每步重扫
    // 增长的消息列表，激活集合/概率掷点/尾部锚点都会漂移，前缀缓存每步归零。
    // key = assistantId:conversationId，value = (lastUserMsgId, 冻结数据)
    private val frozenTurnInjections = ConcurrentHashMap<String, Pair<String, FrozenTurnInjection>>()

    // 冻结缓存上限（超出清空，防长期驻留内存）：每条目只有几 KB，64 个会话绰绰有余
    private const val MAX_FROZEN_TURNS = 64

    private class FrozenTurnInjection(
        val injections: List<PromptInjection>,
        val anchors: Map<String, String>,
        val fingerprint: Int,
    )

    // 绑定的预设/世界书（含启用状态与内容）指纹：改动后当前轮立即重算，而非等新会话
    private fun injectionFingerprint(ctx: TransformerContext): Int {
        val assistant = ctx.assistant
        val settings = ctx.settings
        var h = assistant.modeInjectionIds.hashCode()
        h = 31 * h + assistant.lorebookIds.hashCode()
        for (id in assistant.modeInjectionIds) {
            val injection = settings.modeInjections.firstOrNull { it.id == id } ?: continue
            h = 31 * h + injection.hashCode()
        }
        for (id in assistant.lorebookIds) {
            val book = settings.lorebooks.firstOrNull { it.id == id } ?: continue
            h = 31 * h + book.hashCode()
        }
        h = 31 * h + assistant.tavernData.hashCode()
        return h
    }

    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        // 官方把 sticky/cooldown 存在 chat_metadata（按对话），这里也必须按对话隔离，
        // 避免 A 对话的粘性/冷却泄漏到同一助手的 B 对话
        val key = "${ctx.assistant.id}:${ctx.conversationId ?: "no-conversation"}"

        val lastUserMsgId = messages.lastOrNull { it.role == MessageRole.USER }?.id?.toString()
        val fingerprint = injectionFingerprint(ctx)
        val frozen = lastUserMsgId?.let { id ->
            frozenTurnInjections[key]?.takeIf { it.first == id && it.second.fingerprint == fingerprint }?.second
        }

        // sticky/cooldown 按用户轮推进（对齐酒馆 chat_metadata 语义）。agentic 工具循环每步
        // 都会重跑本 transformer，不按轮去重的话 sticky=3 一轮就走完 3 步
        val alreadyTicked = lastUserMsgId != null && run {
            if (lastTickedUserTurn.size >= MAX_FROZEN_TURNS) lastTickedUserTurn.clear()
            lastTickedUserTurn.put(key, lastUserMsgId) == lastUserMsgId
        }

        val anchors = ConcurrentHashMap<String, String>()
        if (frozen != null) anchors.putAll(frozen.anchors)

        // 全局世界书参数：设置 → 注入参数。设置没改过时与 WorldInfoRuntimeDefaults 完全一致，
        // 所以"接上设置"这一步不会改变既有行为的默认表现。
        val worldInfo = ctx.settings.toWorldInfoRuntime()

        return transformMessages(
            messages = messages,
            assistant = ctx.assistant,
            modeInjections = ctx.settings.modeInjections,
            lorebooks = ctx.settings.lorebooks,
            activeStickyEntries = stickyTracker.getOrPut(key) { ConcurrentHashMap() },
            cooldownEntries = cooldownTracker.getOrPut(key) { ConcurrentHashMap() },
            worldInfoBudget = worldInfo.budget,
            worldInfoBudgetCap = worldInfo.budgetCap,
            worldInfoMinActivations = worldInfo.minActivations,
            worldInfoMinActivationsDepthMax = worldInfo.minActivationsDepthMax,
            worldInfoRecursive = worldInfo.recursive,
            worldInfoMaxRecursionSteps = worldInfo.maxRecursionSteps,
            worldInfoDepth = worldInfo.depth,
            worldInfoCharacterStrategy = worldInfo.characterStrategy,
            worldInfoOverflowAlert = worldInfo.overflowAlert,
            worldInfoUseGroupScoring = worldInfo.useGroupScoring,
            // 目标仓库没有生成类型上下文：固定 normal（triggers 过滤见文件头说明）
            generationType = GENERATION_TYPE_NORMAL,
            // 目标仓库没有 personas：取不到人设 → 该匹配条件跳过，其余条件照常
            personaDescription = "",
            vectorActivatedIds = emptySet(),
            tickState = !alreadyTicked,
            frozenInjections = frozen?.injections,
            anchors = anchors,
            onResolved = { resolved ->
                // 本轮首次计算：冻结激活集合与尾部锚点，供本轮后续 agentic 步骤复用
                if (frozen == null && lastUserMsgId != null) {
                    if (frozenTurnInjections.size >= MAX_FROZEN_TURNS) frozenTurnInjections.clear()
                    frozenTurnInjections[key] = lastUserMsgId to
                        FrozenTurnInjection(resolved, anchors.toMap(), fingerprint)
                }
            },
            // 本项目：开启昆仑载体时保留基础系统提示词独立，世界书/预设不并入基础 SYSTEM
            separateSystemInjections = ctx.kunlunCarrierApplied,
        )
    }

    /** 单测/诊断用：清空全部时序与冻结状态（避免用例之间互相污染）。 */
    internal fun resetRuntimeState() {
        stickyTracker.clear()
        cooldownTracker.clear()
        lastTickedUserTurn.clear()
        frozenTurnInjections.clear()
    }

    /** 官方的普通发送类型（`triggers` 过滤用；本仓库只有这一种）。 */
    const val GENERATION_TYPE_NORMAL = "normal"
}

/**
 * 全局世界书参数的默认值（必须与 `Settings.worldInfo*` 的字段默认值逐项相等）。
 *
 * 这里只剩两个角色：
 * 1. [transformMessages] / [collectInjections] 的默认参数值 —— 单测和直接调用方走这条；
 * 2. 设置默认值的对照表 —— 生产路径走 `Settings.worldInfo*`（[Settings.toWorldInfoRuntime]）。
 *
 * 两条路径的默认值一旦不相等，就会出现"用户从没改过设置、但行为与默认参数路径不同"的怪现象，
 * 所以 `WorldInfoSettingsTest` 断言这条不变量。
 *
 * 语义（对齐官方 `world-info.js`）：
 * - `BUDGET` / `BUDGET_CAP`：条目 token 预算（百分比）与绝对上限；本仓库与源仓库一样
 *   **不按预算裁剪条目**（见 [collectInjections] 里那段注释），两个参数只登记不参与筛选
 * - `DEPTH`：条目没写 `scanDepth` 时的扫描深度（官方 `world_info_depth` 默认 2）
 * - `RECURSIVE` / `MAX_RECURSION_STEPS`：递归扫描开关与步数上限（0 = 不限制）
 * - `MIN_ACTIVATIONS` / `MIN_ACTIVATIONS_DEPTH_MAX`：最少激活条数与递增扫描深度上限
 * - `CHARACTER_STRATEGY`：角色卡内嵌书与全局书的排序策略（0 evenly / 1 character_first / 2 global_first）
 * - `OVERFLOW_ALERT`：预算溢出提示（只在 `BUDGET_CAP > 0` 时可能触发）
 * - `USE_GROUP_SCORING`：分组按匹配关键词数评分
 */
