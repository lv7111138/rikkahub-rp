package me.rerere.rikkahub.ui.pages.chat

import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 滚动翻阅跟随场景：视口中心那一轮的选法（照扩展规范 `ChatList.kt:464-478`）。
 *
 * 这几条钉住的是「什么时候不该跟随」：停在最底部、列表为空、中心落在空白上——
 * 只要这里判错，背景就会卡在拖动途中经过的场景上，回不到最新一眼。
 */
class SceneScrollMatchTest {

    private fun item(index: Int, offset: Int, size: Int = 100) = ListItemViewport(index, offset, size)

    @Test
    fun `centered item is the one containing viewport center`() {
        val items = listOf(item(0, -400), item(1, -300), item(2, -200), item(3, -100))
        // 视口 0..1000，中心 500 —— 没有任何一项包含它（都在 0 以上），取距离最近的
        val picked = centeredItemIndex(
            canScrollForward = true,
            viewportStart = 0,
            viewportEnd = 1000,
            items = items,
        )
        // 最近的是第 3 项（中心 50，距离 450）
        assertEquals(3, picked)
    }

    @Test
    fun `item containing the center wins over nearer edges`() {
        val items = listOf(item(5, 400), item(6, 500), item(7, 600))
        val picked = centeredItemIndex(
            canScrollForward = true,
            viewportStart = 0,
            viewportEnd = 1000,
            items = items,
        )
        // 中心 500 正好是第 5 项的结束、第 6 项的开始；闭开区间 [offset, offset+size) 判给后一项
        assertEquals(6, picked)
    }

    @Test
    fun `at physical bottom nothing is followed`() {
        val picked = centeredItemIndex(
            canScrollForward = false,
            viewportStart = 0,
            viewportEnd = 1000,
            items = listOf(item(0, -100), item(1, 0)),
        )
        assertEquals(-1, picked)
    }

    @Test
    fun `empty viewport yields minus one`() {
        val picked = centeredItemIndex(
            canScrollForward = true,
            viewportStart = 0,
            viewportEnd = 1000,
            items = emptyList(),
        )
        assertEquals(-1, picked)
    }

    @Test
    fun `zero size items are skipped when looking for the containing item`() {
        val items = listOf(item(0, 0, size = 0), item(1, 450, size = 100))
        val picked = centeredItemIndex(
            canScrollForward = true,
            viewportStart = 0,
            viewportEnd = 1000,
            items = items,
        )
        assertEquals(1, picked)
    }

    @Test
    fun `scene match comes from the round being viewed, not the latest round`() {
        val conversation = Conversation.ofId(
            Uuid.random(),
            messages = listOf(
                MessageNode.of(UIMessage.assistant("<scene>凛</scene>\n第一轮")),
                MessageNode.of(UIMessage.assistant("<scene>雪</scene>\n第二轮")),
            ),
        )
        // 往上翻到第一轮时取的是凛，不是最新一轮的雪
        assertEquals("凛", sceneMatchAt(conversation, 0)?.name)
        assertEquals("雪", sceneMatchAt(conversation, 1)?.name)
    }

    @Test
    fun `rounds without a closed scene tag keep the current background`() {
        val conversation = Conversation.ofId(
            Uuid.random(),
            messages = listOf(
                MessageNode.of(UIMessage.user("没有标记")),
                MessageNode.of(UIMessage.assistant("<scene>凛 未闭合")),
            ),
        )
        assertNull(sceneMatchAt(conversation, 0))
        assertNull(sceneMatchAt(conversation, 1))
        // 越界（底部提示 / 空气泡）也不该换背景
        assertNull(sceneMatchAt(conversation, 2))
    }
}
