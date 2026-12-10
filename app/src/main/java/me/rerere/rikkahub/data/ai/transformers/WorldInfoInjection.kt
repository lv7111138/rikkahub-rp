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
 * 世界书注入的纯逻辑层（本项目移植件）。
 *
 * 从 `PromptInjectionTransformer.kt` 里拆出来，只为了让**上游那个文件尽量小**：
 * 上游发新版时要合并的是 `PromptInjectionTransformer`，不该被我们这一千行世界书语义拖住。
 * 包名不变，所以调用点不需要改 import。
 *
 * 这里只有纯函数与数据类，唯一的可变状态集中在 `PromptInjectionTransformer` 自己身上
 * （sticky / cooldown / 按用户轮冻结）。
 */

object WorldInfoRuntimeDefaults {
    // 官方 `world_info_budget` 默认 25；源仓库因为不再裁剪条目把它调成 100，这里跟随源仓库
    const val BUDGET: Int = 100
    const val BUDGET_CAP: Int = 0
    const val DEPTH: Int = 2
    const val RECURSIVE: Boolean = false
    const val MAX_RECURSION_STEPS: Int = 0
    const val MIN_ACTIVATIONS: Int = 0
    const val MIN_ACTIVATIONS_DEPTH_MAX: Int = 0
    const val CHARACTER_STRATEGY: Int = 1
    const val OVERFLOW_ALERT: Boolean = false
    const val USE_GROUP_SCORING: Boolean = false
}

/**
 * 全局世界书参数的运行时快照：`Settings.worldInfo*` → [collectInjections] 的同名参数。
 *
 * 单独抽成一个纯函数是为了可测：注入器本身要 `TransformerContext`（带 Android `Context`），
 * JVM 单测构造不出来；而这条映射是纯 Kotlin，单测能直接断言"哪个设置项进了哪个参数"
 * （错位赋值会被 `WorldInfoSettingsTest` 当场抓住）。
 */
internal data class WorldInfoRuntime(
    val budget: Int,
    val budgetCap: Int,
    val minActivations: Int,
    val minActivationsDepthMax: Int,
    val recursive: Boolean,
    val maxRecursionSteps: Int,
    val depth: Int,
    val characterStrategy: Int,
    val overflowAlert: Boolean,
    val useGroupScoring: Boolean,
)

/** 设置 → 注入参数的唯一映射点（默认值与 [WorldInfoRuntimeDefaults] 逐项相等）。 */
internal fun Settings.toWorldInfoRuntime(): WorldInfoRuntime = WorldInfoRuntime(
    budget = worldInfoBudget,
    budgetCap = worldInfoBudgetCap,
    minActivations = worldInfoMinActivations,
    minActivationsDepthMax = worldInfoMinActivationsDepthMax,
    recursive = worldInfoRecursive,
    maxRecursionSteps = worldInfoMaxRecursionSteps,
    depth = worldInfoDepth,
    characterStrategy = worldInfoCharacterStrategy,
    overflowAlert = worldInfoOverflowAlert,
    useGroupScoring = worldInfoUseGroupScoring,
)

/**
 * 角色卡内嵌世界书 → RegexInjection 列表。
 *
 * 官方模型（world-info.js）：角色卡的 character_book 属于 characterLore，始终随卡生效，
 * 与全局/会话世界书合并扫描，互不覆盖。这里直接从卡片构建，不走"物化成独立外置书"，
 * 从结构上杜绝内嵌书与全局书互相覆盖。
 *
 * 同一卡片的同一条目在多次调用间需要稳定 id（sticky/cooldown 按 id 追踪），
 * 用卡内 entry.id + 内容哈希生成，保证跨轮一致。
 */
internal fun buildCharacterBookEntries(tav: TavernCharacterData?): List<PromptInjection.RegexInjection> {
    if (tav == null) return emptyList()
    val entries = mutableListOf<PromptInjection.RegexInjection>()
    // 内嵌世界书条目
    tav.embeddedBook?.let { book ->
        entries.addAll(book.entries.map { tavernEntryToRegexInjection(it) })
    }
    // PHI（post_history_instructions）→ 官方行为：聊天历史末尾之后追加
    if (tav.postHistoryInstructions.isNotBlank()) {
        entries.add(
            PromptInjection.RegexInjection(
                id = stableCharacterEntryId("phi", tav.postHistoryInstructions),
                name = "历史后续指令",
                enabled = true,
                priority = 0,
                position = InjectionPosition.AFTER_DIALOG,
                content = tav.postHistoryInstructions,
                constantActive = true,
            )
        )
    }
    // 官方深度提示（extensions.depth_prompt）→ 按深度/角色注入对话（默认深度4、system）
    if (tav.depthPrompt.isNotBlank()) {
        entries.add(
            PromptInjection.RegexInjection(
                id = stableCharacterEntryId("depth", tav.depthPrompt),
                name = "深度提示",
                enabled = true,
                priority = 0,
                position = InjectionPosition.AT_DEPTH,
                injectDepth = tav.depthPromptDepth,
                content = tav.depthPrompt,
                constantActive = true,
                role = mapTavernRole(tav.depthPromptRole),
            )
        )
    }
    return entries
}

/** 卡内条目 → RegexInjection（id 稳定，保证 sticky/cooldown 跨轮生效）。 */
internal fun tavernEntryToRegexInjection(entry: TavernBookEntry): PromptInjection.RegexInjection {
    return PromptInjection.RegexInjection(
        id = stableCharacterEntryId("entry:${entry.id}", entry.content),
        name = entry.comment.ifEmpty { entry.keys.firstOrNull() ?: "Entry ${entry.id}" },
        enabled = !entry.disable,
        priority = entry.priority,
        position = mapTavernPosition(entry.position),
        injectDepth = entry.depth,
        content = entry.content,
        role = mapTavernRole(entry.role),
        keywords = entry.keys,
        secondaryKeys = entry.secondaryKeys,
        useRegex = entry.useRegex,
        caseSensitive = entry.caseSensitive,
        matchWholeWords = entry.matchWholeWords,
        excludeRecursion = entry.excludeRecursion,
        preventRecursion = entry.preventRecursion,
        delayUntilRecursion = entry.delayUntilRecursion,
        scanDepth = entry.scanDepth,
        constantActive = entry.constant,
        selective = entry.selective,
        selectiveLogic = SelectiveLogicSerializer.fromTavernLogic(entry.selectiveLogic),
        group = entry.group,
        probability = entry.probability,
        sticky = entry.sticky,
        cooldown = entry.cooldown,
        delay = entry.delay,
        groupWeight = entry.groupWeight,
        groupOverride = entry.groupOverride,
        useProbability = entry.useProbability,
        inclusionGroup = entry.inclusionGroup,
        useGroupScoring = entry.useGroupScoring,
        groupPriority = entry.groupPriority,
        automationId = entry.automationId,
        displayIndex = entry.displayIndex,
        displayPosition = entry.displayPosition,
        triggers = entry.triggers,
        matchPersonaDescription = entry.matchPersonaDescription,
        matchCharacterDescription = entry.matchCharacterDescription,
        matchCharacterPersonality = entry.matchCharacterPersonality,
        matchCharacterDepthPrompt = entry.matchCharacterDepthPrompt,
        matchScenario = entry.matchScenario,
        matchCreatorNotes = entry.matchCreatorNotes,
        ignoreBudget = entry.ignoreBudget,
    )
}

/**
 * 卡内条目在排序时借用的占位书：只用于 world_info_character_strategy 的 isCharacterBook 判定，
 * 不会作为"外置绑定书"被引用。
 */
private val CHARACTER_BOOK_PLACEHOLDER = Lorebook(name = "character_book", isCharacterBook = true)

/**
 * 卡内条目的稳定 id：以 (卡内 key, 内容) 哈希生成，同一卡同一条目每次得到同一个 id。
 */
internal fun stableCharacterEntryId(key: String, content: String): Uuid {
    val h = (key.hashCode().toLong() shl 32) or (content.hashCode().toLong() and 0xFFFFFFFFL)
    val h2 = (h * 31 + content.length).toLong()
    return Uuid.fromLongs(h, h2)
}

/** 官方 `world_info_position` 数值 → 本地位置（对齐源仓库 `mapTavernPosition`）。 */
internal fun mapTavernPosition(position: Int): InjectionPosition = when (position) {
    0 -> InjectionPosition.BEFORE_CHARACTER // 官方 before_char：主提示之后、角色卡之前
    1 -> InjectionPosition.AFTER_CHARACTER // 官方 after_char：角色卡之后
    // 2 ANTop / 3 ANBottom：本仓库没有「作者备注位置」设置（源仓库的 AUTHOR_NOTE 档），
    // 落到 AT_DEPTH（用条目自带的 depth），不丢条目
    2, 3 -> InjectionPosition.AT_DEPTH
    4 -> InjectionPosition.AT_DEPTH
    5 -> InjectionPosition.EM_TOP // 官方 EMTop：示例消息之前
    6 -> InjectionPosition.EM_BOTTOM // 官方 EMBottom：示例消息之后
    else -> InjectionPosition.AFTER_CHARACTER // 官方 outlet 等暂不支持，落到角色卡后
}

/** 官方 `role`（system/user/assistant 或 0/1/2）→ `MessageRole`。 */
internal fun mapTavernRole(role: String): MessageRole = when (role.trim().lowercase()) {
    "user", "1" -> MessageRole.USER
    "assistant", "2" -> MessageRole.ASSISTANT
    else -> MessageRole.SYSTEM
}

/**
 * 核心注入逻辑（可测试的纯函数）
 *
 * @param frozenInjections 本轮已冻结的激活集合（agentic 工具循环复用首轮扫描结果）
 */
internal fun transformMessages(
    messages: List<UIMessage>,
    assistant: Assistant,
    modeInjections: List<PromptInjection.ModeInjection>,
    lorebooks: List<Lorebook>,
    activeStickyEntries: MutableMap<Uuid, Int> = mutableMapOf(),
    cooldownEntries: MutableMap<Uuid, Int> = mutableMapOf(),
    tickState: Boolean = true,
    worldInfoBudget: Int = WorldInfoRuntimeDefaults.BUDGET,
    worldInfoBudgetCap: Int = WorldInfoRuntimeDefaults.BUDGET_CAP,
    worldInfoMinActivations: Int = WorldInfoRuntimeDefaults.MIN_ACTIVATIONS,
    worldInfoMinActivationsDepthMax: Int = WorldInfoRuntimeDefaults.MIN_ACTIVATIONS_DEPTH_MAX,
    worldInfoRecursive: Boolean = WorldInfoRuntimeDefaults.RECURSIVE,
    worldInfoMaxRecursionSteps: Int = WorldInfoRuntimeDefaults.MAX_RECURSION_STEPS,
    worldInfoDepth: Int = WorldInfoRuntimeDefaults.DEPTH,
    worldInfoCharacterStrategy: Int = WorldInfoRuntimeDefaults.CHARACTER_STRATEGY,
    worldInfoOverflowAlert: Boolean = WorldInfoRuntimeDefaults.OVERFLOW_ALERT,
    worldInfoUseGroupScoring: Boolean = WorldInfoRuntimeDefaults.USE_GROUP_SCORING,
    generationType: String = PromptInjectionTransformer.GENERATION_TYPE_NORMAL,
    personaDescription: String = "",
    onOverflow: () -> Unit = {},
    vectorActivatedIds: Set<Uuid> = emptySet(),
    frozenInjections: List<PromptInjection>? = null,
    anchors: ConcurrentHashMap<String, String>? = null,
    onResolved: ((List<PromptInjection>) -> Unit)? = null,
    // 本项目：开启昆仑载体时将 BEFORE/AFTER_SYSTEM_PROMPT 作为独立合成消息插入，避免拼进基础系统提示词导致世界书/预设外泄
    separateSystemInjections: Boolean = false,
): List<UIMessage> {
    // 收集所有需要注入的内容（按用户轮冻结时直接复用首轮扫描结果）
    val injections = frozenInjections ?: collectInjections(
        messages = messages,
        assistant = assistant,
        modeInjections = modeInjections,
        lorebooks = lorebooks,
        activeStickyEntries = activeStickyEntries,
        cooldownEntries = cooldownEntries,
        worldInfoBudget = worldInfoBudget,
        worldInfoBudgetCap = worldInfoBudgetCap,
        worldInfoMinActivations = worldInfoMinActivations,
        worldInfoMinActivationsDepthMax = worldInfoMinActivationsDepthMax,
        worldInfoRecursive = worldInfoRecursive,
        worldInfoMaxRecursionSteps = worldInfoMaxRecursionSteps,
        worldInfoDepth = worldInfoDepth,
        worldInfoCharacterStrategy = worldInfoCharacterStrategy,
        worldInfoOverflowAlert = worldInfoOverflowAlert,
        worldInfoUseGroupScoring = worldInfoUseGroupScoring,
        generationType = generationType,
        personaDescription = personaDescription,
        onOverflow = onOverflow,
        vectorActivatedIds = vectorActivatedIds,
    )

    if (injections.isEmpty()) {
        // 无注入时仍要推进粘性和冷却状态
        if (tickState) {
            tickSticky(activeStickyEntries, cooldownEntries, emptyList())
            tickCooldowns(cooldownEntries)
        }
        return messages
    }

    // 按位置和优先级分组。顺序照扩展规范：同一位置内按 priority **升序**（先写的在前）
    val byPosition = injections
        .sortedBy { it.priority }
        .groupBy { it.position }

    // 应用注入（尾部相对位置按锚点消息冻结，见 applyInjections 注释）
    val result = applyInjections(
        messages = messages,
        byPosition = byPosition,
        anchors = anchors,
        separateSystemInjections = separateSystemInjections,
    )
    onResolved?.invoke(injections)

    // 推进粘性和冷却
    if (tickState) {
        tickSticky(activeStickyEntries, cooldownEntries, injections.filterIsInstance<PromptInjection.RegexInjection>())
        tickCooldowns(cooldownEntries)
    }

    return result
}

/**
 * 收集需要注入的内容。
 *
 * 官方 `checkWorldInfo` 的骨架：所有选中书的条目合并成一个列表按策略排序，然后
 * `INITIAL → RECURSION / MIN_ACTIVATIONS` 状态机循环扫描，激活集合去重，最后统一掷概率。
 */
internal fun collectInjections(
    messages: List<UIMessage>,
    assistant: Assistant,
    modeInjections: List<PromptInjection.ModeInjection>,
    lorebooks: List<Lorebook>,
    activeStickyEntries: MutableMap<Uuid, Int> = mutableMapOf(),
    cooldownEntries: MutableMap<Uuid, Int> = mutableMapOf(),
    worldInfoBudget: Int = WorldInfoRuntimeDefaults.BUDGET,
    worldInfoBudgetCap: Int = WorldInfoRuntimeDefaults.BUDGET_CAP,
    worldInfoMinActivations: Int = WorldInfoRuntimeDefaults.MIN_ACTIVATIONS,
    worldInfoMinActivationsDepthMax: Int = WorldInfoRuntimeDefaults.MIN_ACTIVATIONS_DEPTH_MAX,
    worldInfoRecursive: Boolean = WorldInfoRuntimeDefaults.RECURSIVE,
    worldInfoMaxRecursionSteps: Int = WorldInfoRuntimeDefaults.MAX_RECURSION_STEPS,
    worldInfoDepth: Int = WorldInfoRuntimeDefaults.DEPTH,
    worldInfoCharacterStrategy: Int = WorldInfoRuntimeDefaults.CHARACTER_STRATEGY,
    worldInfoOverflowAlert: Boolean = WorldInfoRuntimeDefaults.OVERFLOW_ALERT,
    worldInfoUseGroupScoring: Boolean = WorldInfoRuntimeDefaults.USE_GROUP_SCORING,
    generationType: String = PromptInjectionTransformer.GENERATION_TYPE_NORMAL,
    personaDescription: String = "",
    onOverflow: () -> Unit = {},
    vectorActivatedIds: Set<Uuid> = emptySet(),
): List<PromptInjection> {
    val injections = mutableListOf<PromptInjection>()
    // 绑定跟随助手自身，会话级绑定已废弃（与源仓库一致）
    val effectiveModeInjectionIds = assistant.modeInjectionIds
    val effectiveLorebookIds = assistant.lorebookIds

    // 1. 获取关联的 ModeInjection
    modeInjections
        .filter { it.enabled && effectiveModeInjectionIds.contains(it.id) }
        .forEach { injections.add(it) }

    // 2. 获取关联的 Lorebook 中被触发的 RegexInjection。
    //    官方模型（world-info.js checkWorldInfo）：characterLore（角色卡内嵌书）+ globalLore
    //    （绑定的外置书）合并成一个列表统一扫描，两者始终同时生效、互不覆盖。
    val boundLorebooks = lorebooks.filter {
        it.enabled && effectiveLorebookIds.contains(it.id)
    }
    // 角色卡内嵌书始终生效，不受绑定开关影响（解绑外置书不影响卡内书）
    val characterEntries = buildCharacterBookEntries(assistant.tavernData)
    if (boundLorebooks.isNotEmpty() || characterEntries.isNotEmpty()) {
        // 提取上下文用于匹配（只取非 SYSTEM 消息）
        val nonSystemMessages = messages.filter { it.role != MessageRole.SYSTEM }
        // 官方 failedProbabilityChecks：本次扫描中概率未通过的条目，后续递归/补扫不再重新掷
        val failedProbabilityIds = mutableSetOf<Uuid>()
        // 官方 match_* 开关：按条目决定哪些角色卡字段纳入扫描（默认只扫聊天）
        val tav = assistant.tavernData
        fun buildCharScanContext(entry: PromptInjection.RegexInjection): String = buildString {
            if (tav == null) return@buildString
            if (entry.matchCharacterDescription && tav.description.isNotBlank()) appendLine(tav.description)
            if (entry.matchCharacterPersonality && tav.personality.isNotBlank()) appendLine(tav.personality)
            if (entry.matchScenario && tav.scenario.isNotBlank()) appendLine(tav.scenario)
            if (entry.matchCreatorNotes && tav.creatorNotes.isNotBlank()) appendLine(tav.creatorNotes)
            if (entry.matchCharacterDepthPrompt && tav.depthPrompt.isNotBlank()) appendLine(tav.depthPrompt)
            // 目标仓库没有 personas：取不到人设 → 该条件跳过（其余条件照常参与匹配）
            if (entry.matchPersonaDescription && personaDescription.isNotBlank()) appendLine(personaDescription)
        }.trim()

        // 官方 getSortedEntries：所有选中书的条目合并成一个列表，按策略排序。
        // 排序顺序影响扫描顺序（概率/预算检查顺序），官方 sortFn = (a, b) => b.order - a.order
        // 内嵌书条目按 isCharacterBook=true 参与官方排序策略
        val sortedEntries = (
            boundLorebooks.flatMap { book -> book.entries.map { entry -> book to entry } } +
                characterEntries.map { CHARACTER_BOOK_PLACEHOLDER to it }
            ).let { pairs ->
                when (worldInfoCharacterStrategy) {
                    // 0 = evenly：全局与角色卡条目混排
                    0 -> pairs.sortedWith(compareByDescending { it.second.priority })
                    // 1 = character_first：角色卡条目在前
                    1 -> pairs.sortedWith(
                        compareByDescending<Pair<Lorebook, PromptInjection.RegexInjection>> { it.first.isCharacterBook }
                            .thenByDescending { it.second.priority }
                    )
                    // 2 = global_first：全局条目在前
                    else -> pairs.sortedWith(
                        compareBy<Pair<Lorebook, PromptInjection.RegexInjection>> { it.first.isCharacterBook }
                            .thenByDescending { it.second.priority }
                    )
                }
            }

        // 官方 checkWorldInfo 单循环共享状态：
        // allActivatedEntries（按 id 去重）、递归缓冲、failedProbabilityChecks、skew、状态机
        val activatedEntries = mutableListOf<PromptInjection.RegexInjection>()
        val knownIds = mutableSetOf<Uuid>()
        var recursionContext = ""
        var skew = 0
        var currentLevel = 0
        var count = 0
        // 官方 scan_state：INITIAL / RECURSION / MIN_ACTIVATIONS（官方 world_info_scan_type 枚举）
        var scanState = 0 // 0=INITIAL 1=RECURSION 2=MIN_ACTIVATIONS
        // 官方 availableRecursionDelayLevels：全部条目的 delay_until_recursion 去重升序，逐级开放
        val availableLevels = sortedEntries
            .map { it.second.delayUntilRecursion }
            .filter { it > 0 }
            .distinct()
            .sorted()
            .toMutableList()
        // 不再按官方世界书预算（world_info_budget）裁剪条目：预算会把短对话的条目全部挤掉，
        // 表现为世界书"随缘生效"。命中的条目全部注入。
        // 因此 [worldInfoBudget] 是**只登记、不消费**的参数（与源仓库一致：它也留着同签名但不用）；
        // 真正有行为的是 [worldInfoBudgetCap] + [worldInfoOverflowAlert]（溢出提示）。

        // 官方 while (scanState)：INITIAL → (RECURSION / MIN_ACTIVATIONS / 层级开放) 循环
        // max_recursion_steps 语义（官方）：只对 RECURSION 轮计数，循环开头检查 count >= 上限则停止
        // （INITIAL 轮不占步数）；0 = 不限制
        while (worldInfoMaxRecursionSteps <= 0 || count < worldInfoMaxRecursionSteps) {
            val isRecursion = scanState == 1
            if (isRecursion) count++
            val newlyTriggered = mutableListOf<PromptInjection.RegexInjection>()
            // 触发时的关键词匹配分（酒馆 use_group_scoring 用）
            val triggeredScores = mutableMapOf<Uuid, Int>()

            for ((_, entry) in sortedEntries) {
                // 官方：已激活条目和概率失败过的条目直接跳过
                if (knownIds.contains(entry.id) || failedProbabilityIds.contains(entry.id)) continue

                // 官方：disable 条目跳过（在 triggers 过滤之前；官方 disable 字段导入后映射为 enabled）
                if (!entry.enabled) continue

                // 生成类型过滤（酒馆 triggers）
                if (entry.triggers.isNotEmpty() && generationType !in entry.triggers) continue

                // 官方：delay 中的条目跳过（在 cooldown 之前，无豁免）
                if (entry.delay > 0 && nonSystemMessages.size < entry.delay) continue

                // 冷却中的条目跳过（官方 isCooldown && !isSticky：粘性豁免）
                if (cooldownEntries.containsKey(entry.id) && !activeStickyEntries.containsKey(entry.id)) continue

                // 官方：非递归扫描跳过所有 delay_until_recursion 条目（粘性豁免）
                if (entry.delayUntilRecursion > 0 &&
                    !isRecursion &&
                    !activeStickyEntries.containsKey(entry.id)
                ) {
                    continue
                }

                // 官方：递归扫描只放行层级 <= 当前开放层级的条目（粘性豁免）
                if (isRecursion &&
                    entry.delayUntilRecursion > currentLevel &&
                    !activeStickyEntries.containsKey(entry.id)
                ) {
                    continue
                }

                // 官方：exclude_recursion 条目在递归扫描中被跳过（官方还要求全局递归开关开启；
                // 全局递归关时 delay_until_recursion 层级开放也走 RECURSION 状态，但官方不视其为递归，不排除）
                if (isRecursion && worldInfoRecursive && entry.excludeRecursion &&
                    !activeStickyEntries.containsKey(entry.id)
                ) {
                    continue
                }

                // 官方：constant / 激活中 sticky 条目直接加入（constant 在前，sticky 在后）
                if (entry.constantActive || activeStickyEntries.containsKey(entry.id)) {
                    newlyTriggered.add(entry)
                    continue
                }

                // 官方 vectorized：本仓库没有嵌入检索（vectorActivatedIds 恒为空），
                // 有主关键词的条目照常走关键词匹配；没有主关键词时无从触发。
                if (entry.vectorized) {
                    if (entry.id in vectorActivatedIds) {
                        newlyTriggered.add(entry)
                        triggeredScores[entry.id] = 1
                        continue
                    }
                    if (entry.keywords.isEmpty()) continue
                }

                // 官方 WorldInfoBuffer.get：条目 scanDepth 优先，否则全局深度 + skew；
                // 官方 startDepth 恒为 0（advanceScan 只增 skew），min_activations 推进时整段重扫
                val depth = entry.scanDepth ?: (worldInfoDepth + skew)
                val chatContext = extractContextForMatching(nonSystemMessages, depth, 0)
                // 官方 match_*：只把该条目开启的角色卡字段纳入扫描
                val entryCharScan = buildCharScanContext(entry)
                val context = buildString {
                    if (entryCharScan.isNotEmpty()) {
                        append(entryCharScan)
                        appendLine()
                    }
                    // 官方 buffer.get：递归缓冲拼入除 MIN_ACTIVATIONS 外的所有扫描
                    if (scanState != 2 && recursionContext.isNotEmpty()) {
                        append(recursionContext)
                        appendLine()
                    }
                    append(chatContext)
                }
                if (entry.isTriggered(context, rollProbability = false)) {
                    newlyTriggered.add(entry)
                    triggeredScores[entry.id] = entry.matchedKeyScore(context)
                }
            }

            // 官方：组选后逐条掷概率（newEntries.sort：粘性优先，再按优先级）
            val found = selectGroupWinners(
                newlyTriggered = newlyTriggered,
                triggeredScores = triggeredScores,
                activeStickyEntries = activeStickyEntries,
                alreadyActivated = activatedEntries,
                globalUseGroupScoring = worldInfoUseGroupScoring,
            )
            val accepted = mutableListOf<PromptInjection.RegexInjection>()
            for (entry in found.sortedWith(
                compareByDescending<PromptInjection.RegexInjection> { activeStickyEntries.containsKey(it.id) }
                    .thenByDescending { it.priority }
            )) {
                // 官方 verifyProbability：useProbability 且 <100 才掷；sticky 免掷；失败记入 failedProbabilityChecks
                if (entry.useProbability && entry.probability < 100 && !activeStickyEntries.containsKey(entry.id)) {
                    if (Random.nextInt(100) >= entry.probability) {
                        failedProbabilityIds.add(entry.id)
                        continue
                    }
                }
                accepted.add(entry)
            }

            val newOnes = accepted.filter { it.id !in knownIds }
            newOnes.forEach { knownIds.add(it.id) }
            activatedEntries.addAll(newOnes)

            // 官方 successfulNewEntriesForRecursion：prevent_recursion 条目的内容不进递归缓冲，逐轮累积
            val newRecursionText = newOnes
                .filter { !it.preventRecursion }
                .joinToString("\n") { it.content }
            if (newRecursionText.isNotBlank()) {
                recursionContext = listOf(recursionContext, newRecursionText)
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
            }

            // 官方状态机：
            // 1. 还有未开放的 delay_until_recursion 层级 → 先开放下一级，本轮递归扫描即按新层级放行
            //    （官方要求全局递归开关开启，delay_until_recursion 才生效）
            var nextScanState = -1 // -1 = 无下一步（停止）
            if (worldInfoRecursive && availableLevels.isNotEmpty()) {
                nextScanState = 1
                currentLevel = availableLevels.removeAt(0)
            }
            // 2. 本轮有成功新条目（不含 prevent_recursion）→ 递归扫描
            if (nextScanState == -1 && worldInfoRecursive && newRecursionText.isNotBlank()) {
                nextScanState = 1
            }
            // 3. min_activations 扫描中且有递归缓冲 → 先递归一次（官方 buffer.hasRecurse() 分支）
            if (nextScanState == -1 && worldInfoRecursive &&
                scanState == 2 && recursionContext.isNotBlank()
            ) {
                nextScanState = 1
            }
            // 4. min_activations 未满足 → 扫描深度 +1 重扫（官方 buffer.advanceScan），
            //    深度超限（min_activations_depth_max 或全部消息）才停；min 扫描不带递归缓冲
            val minNotSatisfied = worldInfoMinActivations > 0 && activatedEntries.size < worldInfoMinActivations
            val overMaxDepth = (worldInfoMinActivationsDepthMax > 0 &&
                worldInfoDepth + skew > worldInfoMinActivationsDepthMax) ||
                (worldInfoDepth + skew > nonSystemMessages.size)
            if (nextScanState == -1 && minNotSatisfied && !overMaxDepth) {
                nextScanState = 2
                skew++
            }
            if (nextScanState == -1) break
            scanState = nextScanState
        }

        for (entry in activatedEntries) {
            injections.add(entry)
            handleStickyCooldown(entry, activeStickyEntries, cooldownEntries)
        }
        // 预算溢出提示（预算目前不裁剪条目，先保留回调口子）
        if (worldInfoOverflowAlert && worldInfoBudgetCap > 0 && activatedEntries.size > worldInfoBudgetCap) {
            onOverflow()
        }
    }

    return injections
}

/**
 * 官方 filterByInclusionGroups 的本地实现：
 * 1. 同组内有粘性条目 → 只保留粘性条目（官方 filterGroupsByTimedEffects）
 * 2. 本次运行已有同组条目被激活 → 整组跳过（官方 allActivatedEntries 检查）
 * 3. group_override 条目 → 取优先级（order）最高的
 * 4. use_group_scoring 生效 → 移除分数低于组内最高分的条目（官方仅移除非最高分，未开启评分的条目保留）
 * 5. 剩余条目按 group_weight 加权随机选 1 条
 *
 * 分组跨全部 Lorebook（官方 global/character 世界书共同参与分组）。
 */
internal fun selectGroupWinners(
    newlyTriggered: List<PromptInjection.RegexInjection>,
    triggeredScores: Map<Uuid, Int>,
    activeStickyEntries: Map<Uuid, Int>,
    alreadyActivated: List<PromptInjection.RegexInjection>,
    globalUseGroupScoring: Boolean = false,
): List<PromptInjection.RegexInjection> {
    if (newlyTriggered.isEmpty()) return emptyList()

    fun labelsOf(entry: PromptInjection.RegexInjection): List<String> = buildList {
        if (entry.group.isNotBlank()) add(entry.group)
        entry.inclusionGroup.split(",").map { it.trim() }.filter { it.isNotEmpty() }.let { addAll(it) }
    }.distinct()

    val grouped = newlyTriggered
        .filter { it.group.isNotBlank() || it.inclusionGroup.isNotBlank() }
        .flatMap { entry -> labelsOf(entry).map { label -> label to entry } }
        .groupBy({ it.first }, { it.second })
    val ungrouped = newlyTriggered.filter { it.group.isBlank() && it.inclusionGroup.isBlank() }
    val activated = mutableListOf<PromptInjection.RegexInjection>()
    activated.addAll(ungrouped)

    for ((_, entries) in grouped) {
        // 官方 filterGroupsByTimedEffects：组内粘性条目胜出，非粘性全部移除
        val stickyEntries = entries.filter { activeStickyEntries.containsKey(it.id) }
        if (stickyEntries.isNotEmpty()) {
            activated.addAll(stickyEntries)
            continue
        }

        // 官方：该组标签在本次扫描中已激活过任何条目 → 其余条目全部移除
        // （官方按 group 标签比对 allActivatedEntries，即使上轮的胜者本轮不再命中也要拦下）
        val alreadyActivatedLabels = alreadyActivated.flatMap { labelsOf(it) }.toSet()
        if (entries.any { entry -> labelsOf(entry).any { it in alreadyActivatedLabels } }) continue

        // 官方 filterGroupsByScoring：全局 use_group_scoring 与条目开关取或
        // 先移除"参与评分且分数低于组内最高"的条目（未参与评分的条目保留，随后仍参与 override/加权随机）
        val isScored = { entry: PromptInjection.RegexInjection -> entry.useGroupScoring || globalUseGroupScoring }
        val scored = entries.filter(isScored)
        val survivors = if (scored.isNotEmpty()) {
            val maxScore = scored.maxOf { triggeredScores[it.id] ?: 0 }
            entries.filter { !isScored(it) || (triggeredScores[it.id] ?: 0) == maxScore }
        } else {
            entries
        }

        // 官方 groupOverride：在评分幸存者中取 order（优先级）最高的覆盖条目
        val overrides = survivors.filter { it.groupOverride || it.groupPriority }
        val finalCandidates = if (overrides.isNotEmpty()) {
            listOf(overrides.maxByOrNull { it.priority } ?: overrides.first())
        } else {
            survivors
        }

        // 官方：加权随机选 1 条
        val totalWeight = finalCandidates.sumOf { it.groupWeight.toLong() }
        val selected = if (totalWeight <= 0) {
            finalCandidates.firstOrNull()
        } else {
            var roll = Random.nextLong(totalWeight)
            var picked: PromptInjection.RegexInjection? = null
            for (entry in finalCandidates) {
                roll -= entry.groupWeight.toLong()
                if (roll < 0) {
                    picked = entry
                    break
                }
            }
            picked ?: finalCandidates.first()
        }
        selected?.let { activated.add(it) }
    }
    return activated
}

/** 估算文本 token 数：中日韩字符按 1 token，其余字符按 4 字符 1 token（近似） */
internal fun estimateTokens(text: String): Int {
    if (text.isEmpty()) return 0
    var cjk = 0
    var other = 0
    for (ch in text) {
        if (ch.code in 0x4E00..0x9FFF || ch.code in 0x3040..0x30FF || ch.code in 0xAC00..0xD7AF) {
            cjk++
        } else {
            other++
        }
    }
    return cjk + (other + 3) / 4
}

/** 处理粘性和冷却状态 */
internal fun handleStickyCooldown(
    entry: PromptInjection.RegexInjection,
    activeStickyEntries: MutableMap<Uuid, Int>,
    cooldownEntries: MutableMap<Uuid, Int>,
) {
    // 官方 setTimedEffectOfType：效果已存在时不重置计数（重复激活不延长粘性）
    if (entry.sticky > 0 && !activeStickyEntries.containsKey(entry.id)) {
        activeStickyEntries[entry.id] = entry.sticky
    }
    if (entry.cooldown > 0 && !cooldownEntries.containsKey(entry.id)) {
        cooldownEntries[entry.id] = entry.cooldown
    }
}

/** 推进粘性计数器：每次调用减1，到0时若条目有cooldown则自动进入冷却 */
internal fun tickSticky(
    activeStickyEntries: MutableMap<Uuid, Int>,
    cooldownTracker: MutableMap<Uuid, Int>,
    entries: List<PromptInjection.RegexInjection>,
) {
    val entriesById = entries.associateBy { it.id }
    val toRemove = mutableListOf<Uuid>()
    for ((id, remaining) in activeStickyEntries) {
        if (remaining <= 1) {
            toRemove.add(id)
            // sticky 到期 → 自动设 cooldown（对齐酒馆）
            val entry = entriesById[id]
            if (entry != null && entry.cooldown > 0) {
                cooldownTracker[id] = entry.cooldown
            }
        } else {
            activeStickyEntries[id] = remaining - 1
        }
    }
    toRemove.forEach { activeStickyEntries.remove(it) }
}

/** 推进冷却计数器：每次调用减1，到0移除 */
internal fun tickCooldowns(cooldownEntries: MutableMap<Uuid, Int>) {
    val toRemove = mutableListOf<Uuid>()
    for ((id, remaining) in cooldownEntries) {
        if (remaining <= 1) {
            toRemove.add(id)
        } else {
            cooldownEntries[id] = remaining - 1
        }
    }
    toRemove.forEach { cooldownEntries.remove(it) }
}

/**
 * 应用注入到消息列表
 *
 * [anchors]：尾部相对位置（BOTTOM_OF_CHAT / AFTER_DIALOG / AT_DEPTH）的锚点缓存，
 * 按 "before/after:消息id" 记录插入参照消息。这些位置按列表长度动态计算时，agentic
 * 工具循环每步都会把注入点往后推移一格，token 流每步在注入点分叉、前缀缓存全灭；
 * 首轮记录锚定消息 id，后续步骤按 id 复位插入点。锚点消息被裁剪时退回动态计算。
 *
 * 角色卡锚点（BEFORE_CHARACTER / AFTER_CHARACTER）与示例消息锚点（EM_TOP / EM_BOTTOM）：
 * 本仓库的 `UIMessageAnnotation` 只有 `UrlCitation`，没有「角色卡字段消息」「示例消息」标记，
 * 因此这几档一律退化为"系统消息之后"——与源仓库在找不到标记时的 fallback 完全一致。
 */
internal fun applyInjections(
    messages: List<UIMessage>,
    byPosition: Map<InjectionPosition, List<PromptInjection>>,
    anchors: ConcurrentHashMap<String, String>? = null,
    separateSystemInjections: Boolean = false,
): List<UIMessage> {
    val result = messages.toMutableList()

    // 尾部相对位置解析：优先复用锚点，否则按动态计算结果记录锚点
    fun resolveTailIndex(computedIndex: Int, positionKey: String): Int {
        if (anchors == null) return computedIndex
        val existing = anchors[positionKey]
        if (existing != null) {
            val mode = existing.substringBefore(':')
            val id = existing.substringAfter(':')
            val idx = result.indexOfFirst { it.id.toString() == id }
            return if (idx >= 0) {
                if (mode == "after") idx + 1 else idx
            } else {
                computedIndex // 锚点消息已被裁剪，退回动态计算
            }
        }
        if (result.isEmpty()) return computedIndex
        val mode = if (computedIndex >= result.size) "after" else "before"
        val anchorIdx = if (mode == "after") result.size - 1 else computedIndex
        result.getOrNull(anchorIdx)?.let { anchors[positionKey] = "$mode:${it.id}" }
        return computedIndex
    }

    // 无示例消息/角色卡标记 → 退化为系统消息之后（官方 story string 之后）
    val fallbackAfterSystem = result.indexOfFirst { it.role == MessageRole.SYSTEM }
        .let { if (it >= 0) it + 1 else 0 }

    // 处理 BEFORE_CHARACTER：主提示之后（官方 promptManagerDefaultPromptOrder：main → ↑Char）
    val beforeCharInjections = byPosition[InjectionPosition.BEFORE_CHARACTER]
    if (!beforeCharInjections.isNullOrEmpty()) {
        var insertIndex = result.indexOfFirst { it.role == MessageRole.SYSTEM }
            .let { if (it >= 0) it + 1 else 0 }
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(beforeCharInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    // 处理 AFTER_CHARACTER：角色卡消息之后（官方 ↓Char；无卡标记时退化为系统消息之后）
    val afterCharInjections = byPosition[InjectionPosition.AFTER_CHARACTER]
    if (!afterCharInjections.isNullOrEmpty()) {
        var insertIndex = fallbackAfterSystem
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(afterCharInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    // 处理 EM_TOP / EM_BOTTOM：无示例消息标记 → 都退化到系统消息之后
    val emTopInjections = byPosition[InjectionPosition.EM_TOP]
    if (!emTopInjections.isNullOrEmpty()) {
        var insertIndex = fallbackAfterSystem
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(emTopInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    val emBottomInjections = byPosition[InjectionPosition.EM_BOTTOM]
    if (!emBottomInjections.isNullOrEmpty()) {
        var insertIndex = fallbackAfterSystem
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(emBottomInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    // 找到系统消息的索引（通常是第一条）
    val systemIndex = result.indexOfFirst { it.role == MessageRole.SYSTEM }

    // 处理 BEFORE_SYSTEM_PROMPT 和 AFTER_SYSTEM_PROMPT
    if (systemIndex >= 0) {
        val beforeContent = byPosition[InjectionPosition.BEFORE_SYSTEM_PROMPT]
            ?.joinToString("\n") { it.content } ?: ""
        val afterContent = byPosition[InjectionPosition.AFTER_SYSTEM_PROMPT]
            ?.joinToString("\n") { it.content } ?: ""

        if (beforeContent.isNotEmpty() || afterContent.isNotEmpty()) {
            if (separateSystemInjections) {
                var currentSystemIdx = systemIndex
                if (beforeContent.isNotEmpty()) {
                    result.add(
                        currentSystemIdx,
                        UIMessage.system(beforeContent).copy(isSynthetic = true),
                    )
                    currentSystemIdx++
                }
                if (afterContent.isNotEmpty()) {
                    result.add(
                        currentSystemIdx + 1,
                        UIMessage.system(afterContent).copy(isSynthetic = true),
                    )
                }
            } else {
                val systemMessage = result[systemIndex]
                val originalText = systemMessage.parts
                    .filterIsInstance<UIMessagePart.Text>()
                    .joinToString("") { it.text }

                val newText = buildString {
                    if (beforeContent.isNotEmpty()) {
                        append(beforeContent)
                        appendLine()
                    }
                    append(originalText)
                    if (afterContent.isNotEmpty()) {
                        appendLine()
                        append(afterContent)
                    }
                }

                result[systemIndex] = systemMessage.copy(
                    parts = listOf(UIMessagePart.Text(newText)),
                    isSynthetic = true,
                )
            }
        }
    } else {
        // 没有系统消息时，创建一个新的系统消息
        val beforeContent = byPosition[InjectionPosition.BEFORE_SYSTEM_PROMPT]
            ?.joinToString("\n") { it.content } ?: ""
        val afterContent = byPosition[InjectionPosition.AFTER_SYSTEM_PROMPT]
            ?.joinToString("\n") { it.content } ?: ""

        val combinedContent = buildString {
            if (beforeContent.isNotEmpty()) {
                append(beforeContent)
                if (afterContent.isNotEmpty()) appendLine()
            }
            if (afterContent.isNotEmpty()) {
                append(afterContent)
            }
        }

        if (combinedContent.isNotEmpty()) {
            result.add(0, UIMessage.system(combinedContent).copy(isSynthetic = true))
        }
    }

    // 处理 ANTAGONIZE：角色卡（系统消息）之后、第一条对话消息之前
    val antagonizeInjections = byPosition[InjectionPosition.ANTAGONIZE]
    if (!antagonizeInjections.isNullOrEmpty()) {
        var insertIndex = result.indexOfFirst { it.role != MessageRole.SYSTEM }
            .takeIf { it >= 0 } ?: result.size
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(antagonizeInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    // 处理 TOP_OF_CHAT：在第一条用户消息之前插入
    val topInjections = byPosition[InjectionPosition.TOP_OF_CHAT]
    if (!topInjections.isNullOrEmpty()) {
        // 重新计算索引（因为可能插入了系统消息）
        var insertIndex = result.indexOfFirst { it.role == MessageRole.USER }
            .takeIf { it >= 0 } ?: result.size
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(topInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    // 处理 BOTTOM_OF_CHAT：在最后一条消息之前插入
    val bottomInjections = byPosition[InjectionPosition.BOTTOM_OF_CHAT]
    if (!bottomInjections.isNullOrEmpty()) {
        var insertIndex = resolveTailIndex((result.size - 1).coerceAtLeast(0), "bottom_of_chat")
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(bottomInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    // 处理 AFTER_DIALOG：在最后一条 AI 回复之后插入
    val afterDialogInjections = byPosition[InjectionPosition.AFTER_DIALOG]
    if (!afterDialogInjections.isNullOrEmpty()) {
        val lastAssistantIndex = result.indexOfLast { it.role == MessageRole.ASSISTANT }
        val computed = if (lastAssistantIndex >= 0) lastAssistantIndex + 1 else result.size
        var insertIndex = resolveTailIndex(computed, "after_dialog")
        insertIndex = findSafeInsertIndex(result, insertIndex)
        createMergedInjectionMessages(afterDialogInjections).forEach { message ->
            result.add(insertIndex, message)
            insertIndex++
        }
    }

    // 处理 AT_DEPTH：在指定深度位置插入（从最新消息往前数）
    // 按 injectDepth 分组，相同深度的合并，按深度从大到小处理（避免索引变化问题）
    val atDepthInjections = byPosition[InjectionPosition.AT_DEPTH]
    if (!atDepthInjections.isNullOrEmpty()) {
        val byDepth = atDepthInjections.groupBy { it.injectDepth }
        byDepth.keys.sortedDescending().forEach { depth ->
            val injections = byDepth[depth] ?: return@forEach
            // 计算插入位置：result.size - depth，但要确保在有效范围内
            // depth=1 表示在最后一条消息之前，depth=2 表示在倒数第二条之前...
            var insertIndex = resolveTailIndex(
                (result.size - depth).coerceIn(0, result.size),
                "at_depth_$depth",
            )
            insertIndex = findSafeInsertIndex(result, insertIndex)
            createMergedInjectionMessages(injections).forEach { message ->
                result.add(insertIndex, message)
                insertIndex++
            }
        }
    }

    return result
}

/**
 * 将同一 role 的注入合并成消息列表
 * 按 role 分组后合并内容，返回合并后的消息列表
 */
internal fun createMergedInjectionMessages(injections: List<PromptInjection>): List<UIMessage> {
    return injections
        .groupBy { it.role }
        .map { (role, grouped) ->
            val mergedContent = grouped.joinToString("\n") { it.content }
            when (role) {
                MessageRole.ASSISTANT -> UIMessage.assistant(mergedContent)
                MessageRole.SYSTEM -> UIMessage.system(mergedContent)
                else -> UIMessage.user(mergedContent)
            }.copy(
                isSynthetic = true,
            )
        }
}

/**
 * 查找安全的插入位置，避免注入到 USER → ASSISTANT(含Tool) 之间
 *
 * 某些提供商（如 deepseek）要求 USER 之后紧跟带工具的 ASSISTANT，
 * 在两者之间插入消息会导致报错或破坏推理连续性。
 */
internal fun findSafeInsertIndex(messages: List<UIMessage>, targetIndex: Int): Int {
    var index = targetIndex.coerceIn(0, messages.size)

    // 向前查找，直到找到一个安全的位置
    while (index > 0) {
        val prevMessage = messages.getOrNull(index - 1)
        val currentMessage = messages.getOrNull(index)

        // 不能插入到 USER → ASSISTANT(含Tool) 之间
        val isPrevUser = prevMessage?.role == MessageRole.USER
        val isCurrentAssistantWithTools = currentMessage?.role == MessageRole.ASSISTANT
            && currentMessage.getTools().isNotEmpty()

        if (isPrevUser && isCurrentAssistantWithTools) {
            index--
        } else {
            break
        }
    }

    return index
}
