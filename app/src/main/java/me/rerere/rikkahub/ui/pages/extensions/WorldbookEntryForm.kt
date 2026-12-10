package me.rerere.rikkahub.ui.pages.extensions

import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.SelectiveLogic
import kotlin.uuid.Uuid

/**
 * 世界书条目编辑器的「模型 ↔ 表单」映射。
 *
 * 这个文件是**纯 Kotlin**（不 import 任何 Compose/Android 类型），目的是让
 * 「30+ 扩展字段往返不丢」这件事可以用普通 JVM 单测锁住：界面上每一个可编辑字段
 * 都必须在这里有对应的一行，漏掉任何一行单测立刻红。
 *
 * 字段与 [PromptInjection.RegexInjection] 逐字段一一对应（含 id，保证编辑时身份不变），
 * 顺序也与模型声明顺序一致，方便对照维护。
 *
 * [toEntry] / [from] 是全等映射：`entry.toForm().toEntry() == entry`。
 */
data class WorldbookEntryForm(
    val id: Uuid = Uuid.random(),
    val name: String = "",
    val enabled: Boolean = true,
    val priority: Int = 0,
    val position: InjectionPosition = InjectionPosition.AFTER_SYSTEM_PROMPT,
    val content: String = "",
    val injectDepth: Int = 4,
    val role: MessageRole = MessageRole.USER,
    // 触发条件
    val keywords: List<String> = emptyList(),
    val secondaryKeys: List<String> = emptyList(),
    val useRegex: Boolean = false,
    val caseSensitive: Boolean = false,
    val matchWholeWords: Boolean = false,
    /** null = 用全局默认扫描深度（官方 world_info_depth） */
    val scanDepth: Int? = null,
    val constantActive: Boolean = false,
    val selective: Boolean = false,
    val selectiveLogic: SelectiveLogic = SelectiveLogic.AND_ANY,
    // 分组与概率
    val group: String = "",
    val groupWeight: Int = 100,
    val groupOverride: Boolean = false,
    val probability: Int = 100,
    val useProbability: Boolean = true,
    // 时序
    val sticky: Int = 0,
    val cooldown: Int = 0,
    val delay: Int = 0,
    // 递归控制
    val excludeRecursion: Boolean = false,
    val preventRecursion: Boolean = false,
    val delayUntilRecursion: Int = 0,
    // 酒馆透传字段
    val inclusionGroup: String = "",
    val useGroupScoring: Boolean = false,
    val vectorized: Boolean = false,
    val groupPriority: Boolean = false,
    val automationId: String = "",
    val displayIndex: Int = 0,
    val displayPosition: Int = 0,
    val triggers: List<String> = emptyList(),
    // 扫描范围（把角色卡/人设字段纳入关键词扫描）
    val matchPersonaDescription: Boolean = false,
    val matchCharacterDescription: Boolean = false,
    val matchCharacterPersonality: Boolean = false,
    val matchCharacterDepthPrompt: Boolean = false,
    val matchScenario: Boolean = false,
    val matchCreatorNotes: Boolean = false,
    val ignoreBudget: Boolean = false,
) {
    /** 表单 → 模型。这里必须逐字段写全，漏字段 = 编辑时静默丢数据。 */
    fun toEntry(): PromptInjection.RegexInjection = PromptInjection.RegexInjection(
        id = id,
        name = name,
        enabled = enabled,
        priority = priority,
        position = position,
        content = content,
        injectDepth = injectDepth,
        role = role,
        keywords = keywords,
        secondaryKeys = secondaryKeys,
        useRegex = useRegex,
        caseSensitive = caseSensitive,
        matchWholeWords = matchWholeWords,
        scanDepth = scanDepth,
        constantActive = constantActive,
        selective = selective,
        selectiveLogic = selectiveLogic,
        group = group,
        groupWeight = groupWeight,
        groupOverride = groupOverride,
        probability = probability,
        sticky = sticky,
        cooldown = cooldown,
        delay = delay,
        excludeRecursion = excludeRecursion,
        preventRecursion = preventRecursion,
        delayUntilRecursion = delayUntilRecursion,
        useProbability = useProbability,
        inclusionGroup = inclusionGroup,
        useGroupScoring = useGroupScoring,
        vectorized = vectorized,
        groupPriority = groupPriority,
        automationId = automationId,
        displayIndex = displayIndex,
        displayPosition = displayPosition,
        triggers = triggers,
        matchPersonaDescription = matchPersonaDescription,
        matchCharacterDescription = matchCharacterDescription,
        matchCharacterPersonality = matchCharacterPersonality,
        matchCharacterDepthPrompt = matchCharacterDepthPrompt,
        matchScenario = matchScenario,
        matchCreatorNotes = matchCreatorNotes,
        ignoreBudget = ignoreBudget,
    )

    companion object {
        /** 模型 → 表单。与 [toEntry] 成对，保证往返全等。 */
        fun from(entry: PromptInjection.RegexInjection): WorldbookEntryForm = WorldbookEntryForm(
            id = entry.id,
            name = entry.name,
            enabled = entry.enabled,
            priority = entry.priority,
            position = entry.position,
            content = entry.content,
            injectDepth = entry.injectDepth,
            role = entry.role,
            keywords = entry.keywords,
            secondaryKeys = entry.secondaryKeys,
            useRegex = entry.useRegex,
            caseSensitive = entry.caseSensitive,
            matchWholeWords = entry.matchWholeWords,
            scanDepth = entry.scanDepth,
            constantActive = entry.constantActive,
            selective = entry.selective,
            selectiveLogic = entry.selectiveLogic,
            group = entry.group,
            groupWeight = entry.groupWeight,
            groupOverride = entry.groupOverride,
            probability = entry.probability,
            sticky = entry.sticky,
            cooldown = entry.cooldown,
            delay = entry.delay,
            excludeRecursion = entry.excludeRecursion,
            preventRecursion = entry.preventRecursion,
            delayUntilRecursion = entry.delayUntilRecursion,
            useProbability = entry.useProbability,
            inclusionGroup = entry.inclusionGroup,
            useGroupScoring = entry.useGroupScoring,
            vectorized = entry.vectorized,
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
}

/** 模型 → 表单（扩展函数版，界面上写起来短一点）；反方向用成员 [WorldbookEntryForm.toEntry]。 */
fun PromptInjection.RegexInjection.toForm(): WorldbookEntryForm = WorldbookEntryForm.from(this)

// ==================== 输入解析辅助（纯函数，单测覆盖） ====================

/** 数字输入框文本 → Int。空串/非法输入回落到 [fallback]（拖动中不闪 0）。 */
fun parseWorldbookIntOr(text: String, fallback: Int): Int =
    text.trim().toIntOrNull() ?: fallback

/** 可空数字输入框（扫描深度）：空串 = null（= 用全局默认）。 */
fun parseWorldbookNullableInt(text: String): Int? =
    text.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()

/** 可空数字输入框回显：null 显示为空串而不是 "0"。 */
fun formatWorldbookNullableInt(value: Int?): String = value?.toString().orEmpty()

/** 概率一律夹在 0..100，滑块的浮点值也走这里。 */
fun clampWorldbookProbability(value: Int): Int = value.coerceIn(0, 100)

/** 时序/递归轮数不允许负数。 */
fun clampWorldbookRound(value: Int): Int = value.coerceAtLeast(0)

/**
 * 关键词/触发词输入框文本 → List<String>。
 *
 * 同时吃半角逗号、全角逗号和换行：中文输入法下打出来的是全角逗号，只认半角会让用户
 * 以为"点了没反应"。
 */
fun parseWorldbookKeywordList(text: String): List<String> =
    text.split(',', '，', '\n', '、')
        .map { it.trim() }
        .filter { it.isNotEmpty() }

/** List<String> → 输入框回显。 */
fun formatWorldbookKeywordList(values: List<String>): String = values.joinToString(", ")
