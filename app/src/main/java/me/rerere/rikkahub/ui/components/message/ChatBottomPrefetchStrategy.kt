package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.layout.LazyLayoutPrefetchState
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope

/**
 * 聊天列表专用的双向预取策略（本项目）：
 *
 * 聊天消息天然呈「巨型 AI 回复（长正文/大段状态栏代码块）↔ 极矮用户气泡」交替排布。
 * Compose 默认的 `LazyListPrefetchStrategy` 只在开始滚动后向滚动方向预取 **1** 条：
 * - 刚打开列表停在底部时，上方紧邻的历史消息一条都未预取；
 * - 首次向上滑动时默认只预取紧挨着的矮用户气泡，80dp 后紧跟着的上一条巨型 AI 回复
 *   会在无预取的情况下直接撞入视口，在单帧内同步完成组合、测量与 `StaticLayout` 排版，造成明显顿挫。
 *
 * 本策略在保留默认向前预取的同时：
 * 1. 列表停留在底部附近（首屏加载完成或闲置时）自动利用帧间空闲预取视口上方最近 [backwardPrefetchCount] 条；
 * 2. 向上回翻历史时始终保持向上方预取 [backwardPrefetchCount] 条（覆盖“矮用户气泡 + 上一条巨型 AI 回复”），
 *    消除打开后首次上滑的卡顿。
 */
@OptIn(ExperimentalFoundationApi::class)
internal class ChatBottomPrefetchStrategy(
    private val backwardPrefetchCount: Int = 2,
    nestedPrefetchItemCount: Int = 2,
) : LazyListPrefetchStrategy {

    private val delegate = LazyListPrefetchStrategy(nestedPrefetchItemCount)
    private val backwardHandles = LinkedHashMap<Int, LazyLayoutPrefetchState.PrefetchHandle>()

    override fun LazyListPrefetchScope.onScroll(
        delta: Float,
        layoutInfo: LazyListLayoutInfo,
    ) {
        if (delta > 0f && layoutInfo.visibleItemsInfo.isNotEmpty()) {
            // 向上回翻历史由本策略统一预取上方 2 条（矮用户气泡 + 巨型 AI 回复），避免与 delegate 重复调度同一索引
            prefetchAboveViewport(layoutInfo)
        } else {
            if (delta < 0f) cancelAllBackwardHandles()
            with(delegate) { onScroll(delta, layoutInfo) }
        }
    }

    override fun LazyListPrefetchScope.onVisibleItemsUpdated(
        layoutInfo: LazyListLayoutInfo,
    ) {
        with(delegate) { onVisibleItemsUpdated(layoutInfo) }
        val visible = layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) {
            cancelAllBackwardHandles()
            return
        }
        val firstVisibleIndex = visible.first().index
        val lastVisibleIndex = visible.last().index
        val total = layoutInfo.totalItemsCount

        // 清理已经进入视口、越界或过远的旧句柄
        val minKeep = (firstVisibleIndex - backwardPrefetchCount).coerceAtLeast(0)
        val iter = backwardHandles.entries.iterator()
        while (iter.hasNext()) {
            val (idx, handle) = iter.next()
            if (idx >= firstVisibleIndex || idx < minKeep || idx >= total) {
                handle.cancel()
                iter.remove()
            }
        }

        // 位于底部附近时，利用空闲帧提前预组合上方最近 2 条消息（用户气泡 + 上一条 AI 回复）
        if (total > 0 && lastVisibleIndex >= total - 2 && firstVisibleIndex > 0) {
            prefetchAboveViewport(layoutInfo)
        }
    }

    override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) {
        with(delegate) { onNestedPrefetch(firstVisibleItemIndex) }
    }

    private fun LazyListPrefetchScope.prefetchAboveViewport(layoutInfo: LazyListLayoutInfo) {
        val visible = layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return
        val firstVisibleIndex = visible.first().index
        val total = layoutInfo.totalItemsCount
        val start = (firstVisibleIndex - 1).coerceAtMost(total - 1)
        val end = (firstVisibleIndex - backwardPrefetchCount).coerceAtLeast(0)
        if (start < end) return

        // 取消不再属于目标窗口的旧句柄
        val iter = backwardHandles.entries.iterator()
        while (iter.hasNext()) {
            val (idx, handle) = iter.next()
            if (idx !in end..start) {
                handle.cancel()
                iter.remove()
            }
        }

        // 从紧贴视口上沿的那条开始依次调度（先用户气泡，再紧邻的上一条 AI 回复）
        for (index in start downTo end) {
            if (!backwardHandles.containsKey(index)) {
                backwardHandles[index] = schedulePrefetch(index)
            }
        }
    }

    private fun cancelAllBackwardHandles() {
        backwardHandles.values.forEach { it.cancel() }
        backwardHandles.clear()
    }
}
