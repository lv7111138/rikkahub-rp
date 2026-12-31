package me.rerere.rikkahub.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import kotlin.uuid.Uuid

@Serializable
data class Assistant(
    val id: Uuid = Uuid.random(),
    val chatModelId: Uuid? = null, // 如果为null, 使用全局默认模型
    val name: String = "",
    val avatar: Avatar = Avatar.Dummy,
    val useAssistantAvatar: Boolean = false, // 使用助手头像替代模型头像
    val tags: List<Uuid> = emptyList(),
    val systemPrompt: String = "",
    val temperature: Float? = null,
    val topP: Float? = null,
    // 上下文消息条数上限, 超出后阶梯式截断; 0 表示不限制
    val contextMessageLimit: Int = 0,
    val streamOutput: Boolean = true,
    val enableMemory: Boolean = false,
    val useGlobalMemory: Boolean = false, // 使用全局共享记忆而非助手隔离记忆
    val autoConsolidateMemory: Boolean = true, // 对话停下来后在后台自动整理记忆; 关闭后只能手动整理
    val enableRecentChatsReference: Boolean = false,
    val messageTemplate: String = "{{ message }}",
    val presetMessages: List<UIMessage> = emptyList(),
    val quickMessageIds: Set<Uuid> = emptySet(),
    val regexes: List<AssistantRegex> = emptyList(),
    val reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    val maxTokens: Int? = null,
    val customHeaders: List<CustomHeader> = emptyList(),
    val customBodies: List<CustomBody> = emptyList(),
    val mcpServers: Set<Uuid> = emptySet(),
    val localTools: List<LocalToolOption> = emptyList(),
    val enableWebSearch: Boolean = false, // 网络搜索开关(每个助手独立)
    val workspaceId: Uuid? = null, // 主工作区，会话的工作目录属于它
    val extraWorkspaceIds: Set<Uuid> = emptySet(), // 附加工作区，只能是远程的
    val background: String? = null, // 聊天页背景图地址(本地文件 URI 或网络 URL), 为 null 时无背景
    val backgroundOpacity: Float = 1.0f, // 背景图不透明度(0~1)
    val useGradientBackground: Boolean = false, // 开启后聊天页使用动态渐变背景
    val showBackgroundScrim: Boolean = true, // 本项目：背景图上叠加渐变遮罩（静态背景与角色立绘共用）
    val backgroundArtConfig: CharacterArtConfig = CharacterArtConfig(), // 本项目：角色立绘背景的标签体系与提示词设定
    val useCharacterBackground: Boolean = false, // 本项目：按 AI 标记的出场角色自动切换立绘背景（见 data/ai/SceneTags.kt）
    val modeInjectionIds: Set<Uuid> = emptySet(), // 关联的模式注入 ID
    val lorebookIds: Set<Uuid> = emptySet(), // 关联的 Lorebook ID
    val enabledSkills: Set<String> = emptySet(), // 启用的 skill 名称列表
    val enableTimeReminder: Boolean = false, // 时间间隔提醒注入
    val timeReminderIntervalMinutes: Int = 60, // 时间提醒间隔（分钟，至少 1 分钟）
    val allowConversationSystemPrompt: Boolean = false, // 允许对话单独重写 system prompt
    val tavernData: TavernCharacterData? = null, // 酒馆角色卡结构化数据（从PNG/JSON导入时填充；老数据为 null）
    val antiRouteShieldLevel: String = "", // 本项目：反路由护盾档位（空=关闭；TAIL_ONLY/HEAD_AND_TAIL/FULL）
    val kunlunBypass: Boolean = false, // 本项目：工具载体封装开关（将对话历史放入工具定义发送）
    val gameContentTool: Boolean = false, // 本项目：抗截断（正文经 game_content 工具参数输出，再还原成气泡）
    val threeStageThinking: Boolean = false, // 本项目：三段式思考（在系统提示词尾部注入三段交替写作流程与格式）
    val inputEscapeMode: String = "", // 本项目：输入转义档位（空=关闭；JSON_ESCAPE/COMPACT/FULL_ARMOR）
    val kunlunBypassForOracle: Boolean = false, // 本项目：抗输入审是否同时作用于辅助模型（剧情辅助全系），默认仅主模型以保护辅助模型前缀缓存
    val inputEscapeForOracle: Boolean = false, // 本项目：输入转义是否同时作用于辅助模型（剧情辅助全系），默认仅主模型
    val antiRouteShieldForOracle: Boolean = false, // 本项目：随机片段注入是否同时作用于辅助模型（剧情辅助全系），默认仅主模型

    /**
     * 本项目：行动选项（聊天建议）的助手级开关。
     *
     * **行动选项只由这一个开关决定**（`InlineOptionsInstructionTransformer`），
     * 与全局 [Settings.enableSuggestion] 无关 —— 那个是上游「对话建议（独立请求）」的总闸，
     * 只管每轮额外发一次请求生成建议。以前两者相与，关掉对话建议的人会静默失去行动选项。
     * 关掉这里，本轮不注入 `<options>` 指令。
     */
    val suggestionsEnabled: Boolean = true,
    // 本项目：二次生成（第一轮用草稿模型生成初稿，第二轮用当前聊天模型批评并重写一版）
    val autoRewrite: Boolean = false,
    val autoRewriteDraftModelId: Uuid? = null,
    // 本项目：剧情助手的「设定摘要」。跟着助手走，AI 压过、已删掉写作技巧与输出格式
    val advanceContextSnippet: String = "",
    // 本项目：剧情参谋 / 大纲参谋自定义提示词（绑定角色卡，最高优先级，留空仅用内置规则；结构化解析格式由代码锁定）
    val beatAdvisorCustomPrompt: String = "",
    val outlineAdvisorCustomPrompt: String = "",

    // 本项目：缓存友好时间宏：`{{time}}` / `{{datetimeformat}}` 等按 5 分钟粒度取值，
    // 减少提示词前缀缓存失效（源：扩展规范 `Assistant.kt:125`）
    val cacheFriendlyTimeMacros: Boolean = true,
    // 本项目：缓存友好随机宏：`{{random}}` / `{{pick}}` / `{{roll}}` 按（会话 + 内容 + 位置）
    // 稳定取值，减少前缀缓存失效（源：扩展规范 `Assistant.kt:126`）
    val cacheFriendlyRandomMacros: Boolean = true,
)

@Serializable
data class QuickMessage(
    val id: Uuid = Uuid.random(),
    val title: String = "",
    val content: String = "",
)

@Serializable
enum class AssistantAffectScope {
    USER,
    ASSISTANT,
}

@Serializable
data class AssistantRegex(
    val id: Uuid,
    val name: String = "",
    val enabled: Boolean = true,
    val findRegex: String = "", // 正则表达式
    val replaceString: String = "", // 替换字符串
    val affectingScope: Set<AssistantAffectScope> = setOf(),
    val visualOnly: Boolean = false, // 仅显示层生效（对应酒馆 markdownOnly）
    // 酒馆 promptOnly：只改「发送给 AI」的内容，显示用原文。
    // 单靠 visualOnly 无法表达三态（酒馆默认是两层都生效）。
    // 默认 false：老数据行为不变（两层都生效）。
    val promptOnly: Boolean = false,
    // 官方酒馆深度过滤：1 = 最新一条消息；0 = 不过滤（老数据默认）
    val minDepth: Int = 0,
    val maxDepth: Int = 0,
)

// 正则替换引擎（缓存 / 三态层级 / 深度过滤 / 变长 lookbehind）见 AssistantRegexEngine.kt：
// 从扩展规范整体搬过来，签名与本文件旧实现一致，调用点无需改动。

/**
 * 对用户输入的文本应用助手作用于用户消息的正则替换。
 *
 * 提示词层（`visual = false`）：`promptOnly` 生效、显示层专用脚本跳过。
 */
fun List<UIMessagePart>.replaceUserRegexes(assistant: Assistant): List<UIMessagePart> = map { part ->
    if (part is UIMessagePart.Text) {
        part.copy(text = part.text.replaceRegexes(assistant, AssistantAffectScope.USER, visual = false))
    } else {
        part
    }
}

/**
 * 注入位置
 *
 * 与扩展规范 `data/model/Assistant.kt` 的 `InjectionPosition` 对齐（多出角色卡/示例消息/对话末尾锚点）。
 * 唯一的差别：扩展规范还有 `AUTHOR_NOTE`（由全局「作者备注位置」设置决定落点），本仓库没有那套设置，
 * 因此不引入该档——酒馆 `position=author_note` 的条目在导入时直接落到 `AT_DEPTH`。
 */
@Serializable
enum class InjectionPosition {
    @SerialName("before_system_prompt")
    BEFORE_SYSTEM_PROMPT, // 系统提示词之前

    @SerialName("after_system_prompt")
    AFTER_SYSTEM_PROMPT, // 系统提示词之后（最常用）

    @SerialName("before_character")
    BEFORE_CHARACTER, // 角色卡信息之前（酒馆 before_char）

    @SerialName("after_character")
    AFTER_CHARACTER, // 角色卡信息之后（酒馆 after_char）

    @SerialName("antagonize")
    ANTAGONIZE, // 对抗位：角色卡与对话之间（酒馆 antagonize）

    @SerialName("top_of_chat")
    TOP_OF_CHAT, // 对话最开头（第一条用户消息之前）

    @SerialName("bottom_of_chat")
    BOTTOM_OF_CHAT, // 最新消息之前（当前用户输入之前）

    @SerialName("after_dialog")
    AFTER_DIALOG, // 最近一条 AI 回复之后（酒馆 after_dialog）

    @SerialName("at_depth")
    AT_DEPTH, // 在指定深度位置插入（从最新消息往前数）

    @SerialName("em_top")
    EM_TOP, // 官方 EMTop：示例消息之前

    @SerialName("em_bottom")
    EM_BOTTOM, // 官方 EMBottom：示例消息之后
}

/**
 * 提示词注入
 *
 * - ModeInjection: 基于模式开关的注入（如学习模式）
 * - RegexInjection: 基于正则匹配的注入（Lorebook）
 */
@Serializable
sealed class PromptInjection {
    abstract val id: Uuid
    abstract val name: String
    abstract val enabled: Boolean
    abstract val priority: Int
    abstract val position: InjectionPosition
    abstract val content: String
    abstract val injectDepth: Int // 当 position 为 AT_DEPTH 时使用，表示从最新消息往前数的位置
    abstract val role: MessageRole // 注入角色：USER 或 ASSISTANT

    /**
     * 模式注入 - 基于开关状态触发
     */
    @Serializable
    @SerialName("mode")
    data class ModeInjection(
        override val id: Uuid = Uuid.random(),
        override val name: String = "",
        override val enabled: Boolean = true,
        override val priority: Int = 0,
        override val position: InjectionPosition = InjectionPosition.AFTER_SYSTEM_PROMPT,
        override val content: String = "",
        override val injectDepth: Int = 4,
        override val role: MessageRole = MessageRole.USER,
    ) : PromptInjection()

    /**
     * 正则注入 - 基于内容匹配触发（世界书）
     *
     * 字段与扩展规范 `data/model/Assistant.kt` 的 `RegexInjection` 逐字段对齐（30 个扩展字段）。
     * 全部带默认值，因此**老 JSON 缺这些字段 → 用默认值**，行为与移植前完全一致：
     * `useProbability=true`+`probability=100` = 必中，`selective=false` = 只认主关键词，
     * `sticky/cooldown/delay=0` = 无附加时序，`group=""` = 不参与分组竞争。
     */
    @Serializable
    @SerialName("regex")
    data class RegexInjection(
        override val id: Uuid = Uuid.random(),
        override val name: String = "",
        override val enabled: Boolean = true,
        override val priority: Int = 0,
        override val position: InjectionPosition = InjectionPosition.AFTER_SYSTEM_PROMPT,
        override val content: String = "",
        override val injectDepth: Int = 4,
        override val role: MessageRole = MessageRole.USER,
        val keywords: List<String> = emptyList(), // 主触发关键词
        val secondaryKeys: List<String> = emptyList(), // 二级触发关键词
        val useRegex: Boolean = false, // 是否使用正则匹配
        val caseSensitive: Boolean = false, // 大小写敏感
        val matchWholeWords: Boolean = false, // 整词匹配（酒馆 match_whole_words）
        val scanDepth: Int? = null, // 扫描最近N条消息；null = 用全局默认（官方 world_info_depth=2）
        val constantActive: Boolean = false, // 常驻激活（无需匹配）
        val selective: Boolean = false, // 是否启用二级关键词逻辑
        @Serializable(with = SelectiveLogicSerializer::class)
        val selectiveLogic: SelectiveLogic = SelectiveLogic.AND_ANY, // 触发逻辑
        val group: String = "", // 分组标签（同组条目互斥时只激活一个）
        val groupWeight: Int = 100, // 同组权重（随机选择时使用）
        val groupOverride: Boolean = false, // 是否覆盖同组其他条目
        val probability: Int = 100, // 触发概率 0-100
        val sticky: Int = 0, // 激活后持续保留N轮（0=不粘）
        val cooldown: Int = 0, // 冷却轮数（0=无冷却）
        val delay: Int = 0, // 延迟激活轮数（0=立即，酒馆 extensions.delay）
        val excludeRecursion: Boolean = false, // 内容不参与递归扫描（酒馆 extensions.exclude_recursion）
        val preventRecursion: Boolean = false, // 禁止被递归触发（酒馆 extensions.prevent_recursion）
        // 官方 extensions.delay_until_recursion：true 或数字层级（1/2/3…），0=关闭
        @Serializable(with = DelayUntilRecursionSerializer::class)
        val delayUntilRecursion: Int = 0,
        val useProbability: Boolean = true, // 是否启用概率过滤（false=忽略 probability 直接触发）
        val inclusionGroup: String = "", // 本地遗留字段（官方无此字段；官方分组用顶层 group 逗号分隔）
        val useGroupScoring: Boolean = false, // 酒馆 extensions.use_group_scoring（按匹配关键词数选组胜者）
        val vectorized: Boolean = false, // 酒馆 vectorized：向量检索激活（本仓库无嵌入检索，跳过）
        val groupPriority: Boolean = false, // 本地遗留字段（官方无此字段；官方优先用 group_override）
        val automationId: String = "", // 酒馆 extensions.automation_id（本仓库暂不执行，仅保留）
        val displayIndex: Int = 0, // 酒馆 display_index（展示顺序）
        val displayPosition: Int = 0, // 酒馆 display_position（展示位置）
        val triggers: List<String> = emptyList(), // 酒馆 triggers（生成类型过滤）
        val matchPersonaDescription: Boolean = false, // 酒馆 extensions.match_persona_description
        val matchCharacterDescription: Boolean = false, // 酒馆 extensions.match_character_description
        val matchCharacterPersonality: Boolean = false, // 酒馆 extensions.match_character_personality
        val matchCharacterDepthPrompt: Boolean = false, // 酒馆 extensions.match_character_depth_prompt
        val matchScenario: Boolean = false, // 酒馆 extensions.match_scenario
        val matchCreatorNotes: Boolean = false, // 酒馆 extensions.match_creator_notes
        val ignoreBudget: Boolean = false, // 酒馆 extensions.ignore_budget
    ) : PromptInjection()
}

/**
 * selectiveLogic 触发逻辑（官方 world_info_logic 的四种 + 本地遗留一种）。
 *
 * 数值映射（酒馆 JSON 里常常直接是数字）：0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL。
 */
@Serializable
enum class SelectiveLogic {
    @SerialName("and_any")
    AND_ANY, // 官方 0：主关键词命中 + 任一二级关键词命中（默认）

    @SerialName("and_all")
    AND_ALL, // 官方 3：主关键词命中 + 全部二级关键词命中

    @SerialName("or_any")
    OR_ANY, // 本地遗留扩展（官方无此模式）

    @SerialName("not_any")
    NOT_ANY, // 官方 2：主关键词命中 + 没有任何二级关键词命中

    @SerialName("not_all")
    NOT_ALL, // 官方 1：主关键词命中 + 二级关键词非全部命中
}

/**
 * [SelectiveLogic] 的宽容序列化器（老数据安全）。
 *
 * 酒馆的 `selectiveLogic` 在不同导出里是 `0..3` 或 `"and_any"` 之类的字符串；
 * 直接吃默认枚举序列化器会在遇到数字时抛 `SerializationException`，整张卡导入失败。
 * 这里两种都收，认不出的一律回落到 [SelectiveLogic.AND_ANY]（官方默认），永不抛异常。
 * 写回时统一写字符串名（与源仓库的 `@SerialName` 一致）。
 */
object SelectiveLogicSerializer : KSerializer<SelectiveLogic> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(
        "SelectiveLogic",
        PrimitiveKind.STRING,
    )

    override fun serialize(encoder: Encoder, value: SelectiveLogic) {
        encoder.encodeString(
            when (value) {
                SelectiveLogic.AND_ANY -> "and_any"
                SelectiveLogic.AND_ALL -> "and_all"
                SelectiveLogic.OR_ANY -> "or_any"
                SelectiveLogic.NOT_ANY -> "not_any"
                SelectiveLogic.NOT_ALL -> "not_all"
            }
        )
    }

    override fun deserialize(decoder: Decoder): SelectiveLogic {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement()
            ?: return SelectiveLogic.AND_ANY
        val content = element.jsonPrimitive.contentOrNull?.trim() ?: return SelectiveLogic.AND_ANY
        content.toIntOrNull()?.let { return fromTavernLogic(it) }
        return when (content.lowercase()) {
            "and_any", "andany" -> SelectiveLogic.AND_ANY
            "and_all", "andall" -> SelectiveLogic.AND_ALL
            "or_any", "orany" -> SelectiveLogic.OR_ANY
            "not_any", "notany" -> SelectiveLogic.NOT_ANY
            "not_all", "notall" -> SelectiveLogic.NOT_ALL
            else -> SelectiveLogic.AND_ANY
        }
    }

    /** 官方 `world_info_logic` 数值 → 枚举（0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL）。 */
    fun fromTavernLogic(value: Int): SelectiveLogic = when (value) {
        1 -> SelectiveLogic.NOT_ALL
        2 -> SelectiveLogic.NOT_ANY
        3 -> SelectiveLogic.AND_ALL
        else -> SelectiveLogic.AND_ANY
    }
}

/**
 * Lorebook - 组织管理多个 RegexInjection
 */
@Serializable
data class Lorebook(
    val id: Uuid = Uuid.random(),
    val name: String = "",
    val description: String = "",
    val enabled: Boolean = true,
    val entries: List<PromptInjection.RegexInjection> = emptyList(),
    // 是否来自角色卡内嵌世界书（官方 world_info_character_str）；老数据缺字段 = false
    val isCharacterBook: Boolean = false,
)

/**
 * 检查 RegexInjection 是否被触发（与扩展规范 `isTriggered` 逐行对齐）。
 *
 * @param context 要扫描的上下文文本
 * @param activeSticky 该条目当前是否处于"粘性生效"状态（调用方按对话维护）
 * @param rollProbability false = 由调用方统一掷概率（组选后逐条掷，官方顺序）
 * @return 是否触发
 */
fun PromptInjection.RegexInjection.isTriggered(
    context: String,
    activeSticky: Boolean = false,
    rollProbability: Boolean = true,
): Boolean {
    if (!enabled) return false

    // 粘性条目在激活后持续生效
    if (sticky > 0 && activeSticky) return true

    // 概率过滤（useProbability=false 时跳过）
    if (rollProbability) {
        val effectiveProb = if (useProbability) probability else 100
        if (effectiveProb < 100 && kotlin.random.Random.nextInt(100) >= effectiveProb) return false
    }

    // 官方：constant 条目无需关键词即可激活（概率已参与）
    if (constantActive) return true

    // 没有关键词 → 不触发
    if (keywords.isEmpty() && secondaryKeys.isEmpty()) return false

    if (selective) {
        // 官方 checkWorldInfo：必须先命中任意主关键词，否则直接跳过
        // （NOT_ANY / NOT_ALL 也必须以主关键词命中为前提）
        if (keywords.isEmpty()) return false
        val anyPrimary = keywords.any { keyMatches(it, context, useRegex, caseSensitive, matchWholeWords) }
        if (!anyPrimary) return false

        // 官方：无二级关键词时，命中主关键词即激活（selectiveLogic 不再参与）
        if (secondaryKeys.isEmpty()) return true

        val anySecondary = secondaryKeys.any { keyMatches(it, context, useRegex, caseSensitive, matchWholeWords) }
        val allSecondary = secondaryKeys.all { keyMatches(it, context, useRegex, caseSensitive, matchWholeWords) }

        return when (selectiveLogic) {
            // 官方 AND_ANY：主关键词命中 + 任一二级关键词命中
            SelectiveLogic.AND_ANY -> anySecondary
            // 官方 AND_ALL：主关键词命中 + 全部二级关键词命中
            SelectiveLogic.AND_ALL -> allSecondary
            // 官方 NOT_ANY：主关键词命中 + 没有任何二级关键词命中
            SelectiveLogic.NOT_ANY -> !anySecondary
            // 官方 NOT_ALL：主关键词命中 + 二级关键词非全部命中
            SelectiveLogic.NOT_ALL -> !allSecondary
            // 本地遗留扩展（官方无此模式）：主关键词已命中即可
            SelectiveLogic.OR_ANY -> true
        }
    } else {
        // 非选择性模式：只检查主关键词
        if (keywords.isEmpty()) return false
        return keywords.any { keyMatches(it, context, useRegex, caseSensitive, matchWholeWords) }
    }
}

/** 酒馆 use_group_scoring 用：统计匹配到的关键词数（主关键词1条=1分，二级按逻辑计分） */
fun PromptInjection.RegexInjection.matchedKeyScore(context: String): Int {
    if (!enabled) return 0
    val primaryMatches = keywords.count { keyMatches(it, context, useRegex, caseSensitive, matchWholeWords) }
    if (!selective) return primaryMatches
    val secondaryMatches = secondaryKeys.count { keyMatches(it, context, useRegex, caseSensitive, matchWholeWords) }
    return when (selectiveLogic) {
        SelectiveLogic.AND_ANY -> primaryMatches + secondaryMatches
        SelectiveLogic.AND_ALL -> if (secondaryKeys.isEmpty() || secondaryMatches == secondaryKeys.size) {
            primaryMatches + secondaryMatches
        } else {
            primaryMatches
        }

        SelectiveLogic.NOT_ANY, SelectiveLogic.NOT_ALL -> primaryMatches
        SelectiveLogic.OR_ANY -> primaryMatches + secondaryMatches
    }
}

/**
 * 单个关键词匹配（酒馆 matchKeys 的 Kotlin 版）。
 *
 * 先按官方 `parseRegexFromString` 识别 `/pattern/flags` 写法（这类 key 一律按正则处理，
 * 即使 `useRegex=false`——官方就是这个行为），再按 `useRegex` / `matchWholeWords` 走。
 * 正则编译失败一律返回 false，绝不抛异常（一个坏 key 不该让整张卡不工作）。
 */
private fun keyMatches(
    key: String,
    context: String,
    useRegex: Boolean,
    caseSensitive: Boolean,
    matchWholeWords: Boolean,
): Boolean {
    val officialRegex = parseRegexFromString(key)
    if (officialRegex != null) {
        return runCatching { officialRegex.containsMatchIn(context) }.getOrDefault(false)
    }

    return if (useRegex) {
        try {
            val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            val pattern = if (matchWholeWords) "\\b(?:${key.trim().trim('^', '$')})\\b" else key
            Regex(pattern, options).containsMatchIn(context)
        } catch (_: Exception) {
            false
        }
    } else {
        val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        val pattern = if (matchWholeWords) "\\b${Regex.escape(key)}\\b" else Regex.escape(key)
        try {
            Regex(pattern, options).containsMatchIn(context)
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * 官方 parseRegexFromString 的 Kotlin 版本：
 * 形如 /pattern/flags（flags ∈ gimsuy）且模式内没有未转义斜杠时按正则处理。
 * Kotlin Regex 无 g/u/y 标志，忽略（containsMatchIn 天然全局；u=unicode 默认；y=sticky 不适用）。
 */
private fun parseRegexFromString(input: String): Regex? {
    val match = Regex("^/([\\w\\W]+?)/([gimsuy]*)$").find(input) ?: return null
    val pattern = match.groupValues[1]
    val flags = match.groupValues[2]
    // 模式里出现未转义斜杠 → 官方视为非法正则，按普通文本处理
    if (Regex("(^|[^\\\\])/").containsMatchIn(pattern)) return null
    val unescaped = pattern.replace("\\/", "/")
    return try {
        val options = buildSet {
            if ('i' in flags) add(RegexOption.IGNORE_CASE)
            if ('m' in flags) add(RegexOption.MULTILINE)
            if ('s' in flags) add(RegexOption.DOT_MATCHES_ALL)
        }
        Regex(unescaped, options)
    } catch (_: Exception) {
        null
    }
}

/**
 * 从消息列表中提取用于匹配的上下文文本
 *
 * @param messages 消息列表
 * @param scanDepth 扫描深度（最近N条消息）
 * @param startDepth 已扫过的旧层数（官方 WorldInfoBuffer slice(startDepth, depth)：跳过最靠近开头的 startDepth 条消息）
 * @return 拼接的文本内容
 */
fun extractContextForMatching(
    messages: List<UIMessage>,
    scanDepth: Int,
    startDepth: Int = 0,
): String {
    if (scanDepth <= startDepth) return ""
    return messages
        .takeLast(scanDepth)
        .dropLast(startDepth)
        .joinToString("\n") { it.toText() }
}

/**
 * 获取所有被触发的注入，按优先级排序
 *
 * @param injections 所有注入规则
 * @param context 上下文文本
 * @return 被触发的注入列表，按优先级降序排列
 */
fun getTriggeredInjections(
    injections: List<PromptInjection.RegexInjection>,
    context: String
): List<PromptInjection.RegexInjection> {
    return injections
        .filter { it.isTriggered(context) }
        .sortedByDescending { it.priority }
}
