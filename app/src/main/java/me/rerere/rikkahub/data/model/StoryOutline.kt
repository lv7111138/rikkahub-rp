package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/**
 * 故事大纲（本项目自定义功能，位于节拍列表之上的一层）。
 *
 * 刻意保持极简、贴合超长篇连载与角色扮演的滚动修纲习惯：
 * - 顶层只有「核心梗」([coreHook])，由用户手动填写，大纲参谋只读不改；
 * - 列表由有序的「情节」([OutlinePlot]) 组成，每个情节对应一套节拍列表；
 * - 进度用单一游标 [currentIndex] 控制：它前面的全部算已完成（调纲保护），
 *   它自己是进行中，它后面的全部算未写；
 * - 大纲**永远不注入主聊天正文**，只服务于作者管理、大纲参谋调纲与剧情参谋拆节拍。
 */
@Serializable
data class StoryOutline(
    /** 核心梗：用户手动填写与维护，指导每个情节的设计方向。 */
    val coreHook: String = "",
    /** 有序情节列表。 */
    val items: List<OutlinePlot> = emptyList(),
    /** 当前进行中的情节下标（0 .. items.lastIndex；列表为空时为 0）。 */
    val currentIndex: Int = 0,
) {
    /** 归一化后的进行中下标；空列表时为 -1。 */
    val activeIndex: Int
        get() = if (items.isEmpty()) -1 else currentIndex.coerceIn(0, items.lastIndex)

    /** 当前进行中的情节。 */
    val current: OutlinePlot?
        get() = items.getOrNull(activeIndex)

    /** 已完成情节数量（即进行中情节前面的全部条数）。 */
    val completedCount: Int
        get() = activeIndex.coerceAtLeast(0)

    /** 是否存在下一个情节可供切换。 */
    val hasNext: Boolean
        get() = items.isNotEmpty() && activeIndex < items.lastIndex

    /** 是否完全为空（既无核心梗也无情节）。 */
    val isEmpty: Boolean
        get() = coreHook.isBlank() && items.isEmpty()

    /** 查询指定下标情节的状态。 */
    fun statusOf(index: Int): OutlinePlotStatus {
        val active = activeIndex
        return when {
            active < 0 -> OutlinePlotStatus.PLANNED
            index < active -> OutlinePlotStatus.DONE
            index == active -> OutlinePlotStatus.ACTIVE
            else -> OutlinePlotStatus.PLANNED
        }
    }

    /** 紧凑进度文案，如「第 2 / 5 情节」。 */
    val progressLabel: String
        get() = if (items.isEmpty()) "" else "第 ${activeIndex + 1} / ${items.size} 情节"

    /** 手动设置核心梗（保留所有情节与进度）。 */
    fun withCoreHook(hook: String): StoryOutline = copy(coreHook = hook.trim())

    /** 手动切换进行中的情节；它前面的全部自动算已完成。 */
    fun selectCurrent(index: Int): StoryOutline =
        if (index !in items.indices) this else copy(currentIndex = index)

    /** 切换进行中的情节到下一条（剧情参谋顶部「下一个」按钮使用）。 */
    fun advanceToNext(): StoryOutline =
        if (!hasNext) this else copy(currentIndex = activeIndex + 1)

    /** 在末尾新增一个情节。 */
    fun addItem(plot: OutlinePlot): StoryOutline {
        val updated = items + plot
        val nextIndex = if (items.isEmpty()) 0 else activeIndex
        return copy(items = updated, currentIndex = nextIndex)
    }

    /** 手动编辑指定情节的三个字段（保留 id 与进度）。 */
    fun updateItem(index: Int, title: String, conflict: String, goal: String): StoryOutline {
        if (index !in items.indices) return this
        val updated = items.toMutableList()
        updated[index] = updated[index].copy(
            title = title.trim(),
            conflict = conflict.trim(),
            goal = goal.trim(),
        )
        return copy(items = updated)
    }

    /** 删除指定情节并合理维持进度游标。 */
    fun removeItem(index: Int): StoryOutline {
        if (index !in items.indices) return this
        val active = activeIndex
        val updated = items.toMutableList().apply { removeAt(index) }
        val nextIndex = when {
            updated.isEmpty() -> 0
            index < active -> (active - 1).coerceAtLeast(0)
            else -> active.coerceAtMost(updated.lastIndex)
        }
        return copy(items = updated, currentIndex = nextIndex)
    }

    /**
     * 长按拖动调整情节顺序。
     *
     * [currentIndex] 作为进度分界线保持不变（落在合法区间内）：
     * - 未写区内调序不影响已完成和进行中；
     * - 把后续情节拖到当前进行中位置，它会直接顶替成为新的进行中情节；
     * - 把当前进行中情节往后拖，紧跟它的下一条自动补位成为进行中。
     */
    fun moveItem(fromIndex: Int, toIndex: Int): StoryOutline {
        if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) return this
        val updated = items.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(toIndex, moved)
        return copy(items = updated, currentIndex = activeIndex.coerceIn(0, updated.lastIndex))
    }
}

/**
 * 大纲里的单个情节：严格只保留 3 个核心字段（标题、目标、矛盾）。
 *
 * 先有目标（驱动剧情向前的动机与想要达成的阶段收获），再有矛盾（横在目标面前的阻力与戏剧张力）。
 */
@Serializable
data class OutlinePlot(
    val id: String = Uuid.random().toString(),
    /** 情节标题（4~12 字）。 */
    val title: String = "",
    /** 矛盾：横在目标面前的核心阻力、对立、危机或拉扯。 */
    val conflict: String = "",
    /** 目标：推动本情节向前的核心动机与想达成的阶段结果/收获。 */
    val goal: String = "",
)

enum class OutlinePlotStatus { DONE, ACTIVE, PLANNED }
