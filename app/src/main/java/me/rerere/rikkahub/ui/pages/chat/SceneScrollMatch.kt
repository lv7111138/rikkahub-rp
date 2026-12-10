package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.SceneCharacterMatch
import me.rerere.rikkahub.data.ai.extractSceneCharacterMatch
import me.rerere.rikkahub.data.model.Conversation
import kotlin.math.abs

/**
 * 「滚动翻阅跟随场景」：把列表视口**中心**那一轮回复的角色标记解析出来，
 * 供背景切换用（照扩展规范 `ui/pages/chat/ChatList.kt:461-502` 的 `onVisibleSceneMatch`）。
 *
 * 为什么在背景侧算、而不是在列表里回调：目标仓库的背景画在 `Scaffold` 之外
 * （`ChatPage` 的 `Surface` 里），而 `LazyListState` 由 `ChatPage` 持有并传给 `ChatList`，
 * 所以这里直接读同一个 `LazyListState`，不必给列表加回调参数。
 *
 * 切换纪律（与扩展规范一致）：
 * - 停在底部 / 视口中心落在最新一条 → 交回「最新场景」逻辑（返回 null）；
 * - 只有**中心那一轮变化**才算一次切换（[distinctUntilChanged]），滚动过程中不重复扫描（防抖）；
 * - 中心那一轮没有可解析的标记（如用户消息）→ 保持当前背景，不回调 null。
 */
@Composable
internal fun rememberScrollSceneMatch(
    listState: LazyListState?,
    conversation: Conversation?,
): SceneCharacterMatch? {
    // 进页面时会话先是一个空壳（Conversation.ofId），历史从数据库加载完后才换成完整对象，
    // 两次的 id 相同。produceState 的 producer 只在 key 变化时重启，直接捕获 conversation
    // 会永远抱着那个空壳，导致下面 getOrNull 全部落空、背景只剩「最新场景」。
    // 所以这里读最新值（与扩展规范 ChatList 的 conversationUpdated 同一个做法）。
    val latestConversation by rememberUpdatedState(conversation)

    val match = produceState<SceneCharacterMatch?>(
        initialValue = null,
        listState,
        conversation?.id,
    ) {
    val state = listState
    if (state == null) {
        value = null
        return@produceState
    }
    // 上一段对话的残留值必须先清掉，否则切换会话会短暂显示别人的立绘
    value = null
    snapshotFlow {
        val conv = latestConversation
        val info = state.layoutInfo
        val index = centeredItemIndex(
            // canScrollForward=false 表示已滑到物理极限（停在最底部）：
            // 这时不该再跟着视口中心切背景，交给「最新场景」逻辑
            canScrollForward = state.canScrollForward,
            viewportStart = info.viewportStartOffset,
            viewportEnd = info.viewportEndOffset,
            items = info.visibleItemsInfo.map {
                ListItemViewport(index = it.index, offset = it.offset, size = it.size)
            },
        )
        // 连同中心那一轮的消息 id 一起发出去：只有「中心项换了」才算一次切换
        // （滚动过程中不重复扫描）；但历史加载完、切换分支这类「项没变、内容变了」
        // 的情况也要重新解析一次，否则会继续用空壳会话的结论。
        index to conv?.messageNodes?.getOrNull(index)?.let { node ->
            node.messages.getOrNull(node.selectIndex)?.id
        }
    }
        .distinctUntilChanged()
        .collectLatest { (index, _) ->
            val conv = latestConversation
            if (index < 0 || conv == null) {
                value = null
                return@collectLatest
            }
            if (index >= conv.messageNodes.lastIndex) {
                // 视口中心落在最新一条回复或底部空白上：与停在底部同样处理
                value = null
                return@collectLatest
            }
            // 没有标记的轮次（如用户消息）不回调，保持当前背景
            sceneMatchAt(conv, index)?.let { value = it }
        }
    }
    return match.value
}

/**
 * 第 [index] 项（即第几轮）正文里的场景标记；没有标记（用户消息 / 老消息）返回 null。
 * 调用方负责判断「是不是最新一条 / 越界」。
 */
internal fun sceneMatchAt(
    conversation: Conversation?,
    index: Int,
): SceneCharacterMatch? {
    val node = conversation?.messageNodes?.getOrNull(index) ?: return null
    val message = node.messages.getOrNull(node.selectIndex) ?: return null
    val text = message.parts
        .filterIsInstance<UIMessagePart.Text>()
        .joinToString("\n") { it.text }
    return extractSceneCharacterMatch(text)?.takeIf { it.closed }
}

/** 列表里一项在视口中的位置（[centeredItemIndex] 的输入，避免直接依赖 Compose 的 item info）。 */
internal data class ListItemViewport(
    val index: Int,
    val offset: Int,
    val size: Int,
)

/**
 * 视口中心落在哪一项上（扩展规范 `ChatList.kt:464-478` 同一套选法）：
 * 取包含中心的项；都不包含时取中心距离最近的一项。返回 -1 表示「不该跟随滚动」。
 */
internal fun centeredItemIndex(
    canScrollForward: Boolean,
    viewportStart: Int,
    viewportEnd: Int,
    items: List<ListItemViewport>,
): Int {
    if (!canScrollForward) return -1
    val center = (viewportStart + viewportEnd) / 2
    val containing = items
        .filter { it.size > 0 }
        .firstOrNull { center >= it.offset && center < it.offset + it.size }
    val picked = containing ?: items.minByOrNull { abs(it.offset + it.size / 2 - center) }
    return picked?.index ?: -1
}
