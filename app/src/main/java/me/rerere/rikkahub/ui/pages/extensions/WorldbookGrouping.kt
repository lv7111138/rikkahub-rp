package me.rerere.rikkahub.ui.pages.extensions

import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import kotlin.uuid.Uuid

/**
 * 世界书条目的分组 / 排序 / 批量操作逻辑。
 *
 * 与 [WorldbookEntryForm] 一样是**纯 Kotlin**，不碰 Compose：这些逻辑最容易写出
 * "拖一下跳到别处""禁用一整组结果只变了一条"这类脏 bug，用单测锁住比手点靠谱。
 *
 * 分组顺序 = 条目在书里第一次出现的顺序（不是字母序），这样用户在列表里拖动条目
 * 时组的位置不会跟着乱跳。
 */
data class WorldbookGroup(
    val name: String,
    val entries: List<PromptInjection.RegexInjection>,
)

/** 一本书的条目按分组切好的视图：有名字的组 + 没分组的散条目。 */
data class GroupedWorldbook(
    val groups: List<WorldbookGroup>,
    val ungrouped: List<PromptInjection.RegexInjection>,
) {
    val isEmpty: Boolean get() = groups.isEmpty() && ungrouped.isEmpty()
    val totalCount: Int get() = groups.sumOf { it.entries.size } + ungrouped.size
}

/**
 * 按 [PromptInjection.RegexInjection.group] 切分条目。
 *
 * 组名首尾空格会被忽略（酒馆导出的分组名常带空格），组名为空/全空白的算"未分组"。
 */
fun groupWorldbookEntries(
    entries: List<PromptInjection.RegexInjection>
): GroupedWorldbook {
    val groups = LinkedHashMap<String, MutableList<PromptInjection.RegexInjection>>()
    val ungrouped = mutableListOf<PromptInjection.RegexInjection>()
    entries.forEach { entry ->
        val name = entry.group.trim()
        if (name.isEmpty()) {
            ungrouped += entry
        } else {
            groups.getOrPut(name) { mutableListOf() } += entry
        }
    }
    return GroupedWorldbook(
        groups = groups.map { (name, list) -> WorldbookGroup(name, list.toList()) },
        ungrouped = ungrouped.toList(),
    )
}

/** 书里已经用到的组名（首次出现顺序，已去空格去空）。条目编辑器的"已有分组"快捷选项用。 */
fun existingWorldbookGroupNames(
    entries: List<PromptInjection.RegexInjection>
): List<String> = entries.map { it.group.trim() }.filter { it.isNotEmpty() }.distinct()

/** 按 id 替换条目；不存在时原样返回（不会把列表搞长）。 */
fun replaceWorldbookEntry(
    entries: List<PromptInjection.RegexInjection>,
    entry: PromptInjection.RegexInjection,
): List<PromptInjection.RegexInjection> {
    val index = entries.indexOfFirst { it.id == entry.id }
    if (index < 0) return entries
    return entries.toMutableList().apply { set(index, entry) }
}

/** 按 id 存在则替换、不存在则追加（编辑器"新建/编辑"同一个入口）。 */
fun upsertWorldbookEntry(
    entries: List<PromptInjection.RegexInjection>,
    entry: PromptInjection.RegexInjection,
): List<PromptInjection.RegexInjection> {
    return if (entries.any { it.id == entry.id }) {
        replaceWorldbookEntry(entries, entry)
    } else {
        entries + entry
    }
}

/**
 * 把 [from] 位置的条目挪到 [to] 位置（拖拽排序）。
 *
 * 越界一律原样返回：拖到列表外松手不应该崩，也不应该悄悄删条目。
 */
fun moveWorldbookEntry(
    entries: List<PromptInjection.RegexInjection>,
    from: Int,
    to: Int,
): List<PromptInjection.RegexInjection> {
    if (from == to) return entries
    if (from !in entries.indices) return entries
    if (to !in 0..entries.size) return entries
    val list = entries.toMutableList()
    val item = list.removeAt(from)
    list.add(to.coerceAtMost(list.size), item)
    return list
}

/**
 * 把条目在**所属分组内**上移/下移一位（delta = -1 / +1）。
 *
 * 跨组条目在整表里是交错的（导入顺序决定），直接对整表 ±1 很可能换到隔壁组、
 * 用户看到的列表却毫无变化。所以先取出同组条目的整表下标，再和同组的邻居交换。
 */
fun moveWorldbookEntryWithinGroup(
    entries: List<PromptInjection.RegexInjection>,
    id: Uuid,
    delta: Int,
): List<PromptInjection.RegexInjection> {
    val target = entries.indexOfFirst { it.id == id }
    if (target < 0) return entries
    val group = entries[target].group.trim()
    val siblings = entries.indices.filter { entries[it].group.trim() == group }
    val position = siblings.indexOf(target)
    if (position < 0) return entries
    val neighborPosition = position + delta
    if (neighborPosition !in siblings.indices) return entries
    val neighbor = siblings[neighborPosition]
    val list = entries.toMutableList()
    list[target] = entries[neighbor]
    list[neighbor] = entries[target]
    return list
}

/** [moveWorldbookEntryWithinGroup] 的可用性判断（按钮置灰用）。 */
fun canMoveWorldbookEntryWithinGroup(
    entries: List<PromptInjection.RegexInjection>,
    id: Uuid,
    delta: Int,
): Boolean {
    val target = entries.indexOfFirst { it.id == id }
    if (target < 0) return false
    val group = entries[target].group.trim()
    val siblings = entries.indices.filter { entries[it].group.trim() == group }
    val position = siblings.indexOf(target)
    if (position < 0) return false
    return position + delta in siblings.indices
}

/** 勾选态批量启用/禁用（单条开关也走这里，保证只有一条代码路径）。 */fun setWorldbookEntryEnabled(
    entries: List<PromptInjection.RegexInjection>,
    ids: Set<Uuid>,
    enabled: Boolean,
): List<PromptInjection.RegexInjection> =
    entries.map { if (it.id in ids) it.copy(enabled = enabled) else it }

/** 整组批量启用/禁用。 */
fun setWorldbookGroupEnabled(
    entries: List<PromptInjection.RegexInjection>,
    group: String,
    enabled: Boolean,
): List<PromptInjection.RegexInjection> {
    val name = group.trim()
    return entries.map { if (it.group.trim() == name) it.copy(enabled = enabled) else it }
}

/** 整组删除。 */
fun removeWorldbookGroup(
    entries: List<PromptInjection.RegexInjection>,
    group: String,
): List<PromptInjection.RegexInjection> {
    val name = group.trim()
    return entries.filterNot { it.group.trim() == name }
}

/**
 * 把「组模板」应用到整组条目（源仓库 GroupSettingsDialog 的语义）：
 *
 * - **改写**：除 [PromptInjection.RegexInjection.id] / `keywords` / `secondaryKeys` 之外的所有表单字段，
 *   都从 [template] 复制（同一组共享注入位置、深度、概率、时序、递归开关……）
 * - **保留**：每条自己的 `id` 和触发关键词 —— 一组里每个条目触发词本来就不同，
 *   一起覆盖等于把整组变成一堆重复条目
 * - **组名**：统一改成 [newGroupName]（首尾空格去掉；留空 = 把整组移出分组）
 *
 * 不做同名合并：`newGroupName` 与已存在的另一组合并时，两组条目按原顺序接在一起，
 * 交给 [groupWorldbookEntries] 重新切分。
 */
fun applyWorldbookGroupTemplate(
    entries: List<PromptInjection.RegexInjection>,
    sourceGroup: String,
    newGroupName: String,
    template: PromptInjection.RegexInjection,
): List<PromptInjection.RegexInjection> {
    val source = sourceGroup.trim()
    val target = newGroupName.trim()
    return entries.map { entry ->
        if (entry.group.trim() != source) {
            entry
        } else {
            entry.copy(
                enabled = template.enabled,
                priority = template.priority,
                position = template.position,
                content = template.content,
                injectDepth = template.injectDepth,
                role = template.role,
                useRegex = template.useRegex,
                caseSensitive = template.caseSensitive,
                matchWholeWords = template.matchWholeWords,
                scanDepth = template.scanDepth,
                constantActive = template.constantActive,
                selective = template.selective,
                selectiveLogic = template.selectiveLogic,
                group = target,
                groupWeight = template.groupWeight,
                groupOverride = template.groupOverride,
                probability = template.probability,
                sticky = template.sticky,
                cooldown = template.cooldown,
                delay = template.delay,
                excludeRecursion = template.excludeRecursion,
                preventRecursion = template.preventRecursion,
                delayUntilRecursion = template.delayUntilRecursion,
                useProbability = template.useProbability,
                inclusionGroup = template.inclusionGroup,
                useGroupScoring = template.useGroupScoring,
                vectorized = template.vectorized,
                groupPriority = template.groupPriority,
                automationId = template.automationId,
                displayIndex = template.displayIndex,
                displayPosition = template.displayPosition,
                triggers = template.triggers,
                matchPersonaDescription = template.matchPersonaDescription,
                matchCharacterDescription = template.matchCharacterDescription,
                matchCharacterPersonality = template.matchCharacterPersonality,
                matchCharacterDepthPrompt = template.matchCharacterDepthPrompt,
                matchScenario = template.matchScenario,
                matchCreatorNotes = template.matchCreatorNotes,
                ignoreBudget = template.ignoreBudget,
            )
        }
    }
}

/**
 * 将世界书的条目变更立即合并持久化到世界书列表中：
 * - 该书已存在时，仅更新其 `entries`，不覆盖尚未点「确定」的书级元数据（名称 / 描述 / 启用开关）；
 * - 该书为新建世界书（尚未落库）时，直接追加整本 [draftBook]，避免刚确认的条目丢失。
 */
fun persistWorldbookEntries(
    lorebooks: List<Lorebook>,
    draftBook: Lorebook,
): List<Lorebook> {
    val index = lorebooks.indexOfFirst { it.id == draftBook.id }
    return if (index >= 0) {
        lorebooks.toMutableList().apply {
            set(index, get(index).copy(entries = draftBook.entries))
        }
    } else {
        lorebooks + draftBook
    }
}
