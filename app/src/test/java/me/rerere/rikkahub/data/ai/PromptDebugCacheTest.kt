package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 「查看发送的提示词」的单测（对应扩展规范 `data/ai/PromptDebugCache.kt` 的移植版）。
 *
 * 只覆盖纯逻辑：缓存写入 / LRU 上限 / previous 轮换 / 前缀分叉诊断 / usage 回填 / 遮蔽。
 * 不碰 Android、不碰 Compose、不碰 WebView——HTML 只当字符串断言。
 */
class PromptDebugCacheTest {

    @After
    fun tearDown() {
        PromptDebugCache.clearForTest()
    }

    private fun textOf(message: UIMessage): String =
        message.parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }

    private fun user(text: String): UIMessage = UIMessage.user(text)

    // ---------- LRU ----------

    @Test
    fun `cache keeps only the most recent eight conversations`() {
        val ids = (1..10).map { Uuid.random() }
        ids.forEachIndexed { index, id ->
            PromptDebugCache.store(id, listOf(user("第 ${index + 1} 个会话")))
        }

        assertNull("最早的两个会话应被 LRU 淘汰", PromptDebugCache.peekForTest(ids[0]))
        assertNull("最早的两个会话应被 LRU 淘汰", PromptDebugCache.peekForTest(ids[1]))
        assertNotNull("最近 8 个会话都应在缓存里", PromptDebugCache.peekForTest(ids[2]))
        assertNotNull("最近 8 个会话都应在缓存里", PromptDebugCache.peekForTest(ids[9]))
        assertNull("没写过请求的会话没有快照", PromptDebugCache.peekForTest(Uuid.random()))
    }

    @Test
    fun `store ignores an empty message list so the last snapshot survives`() {
        val id = Uuid.random()
        PromptDebugCache.store(id, listOf(user("有内容")))
        PromptDebugCache.store(id, emptyList())

        assertEquals(1, PromptDebugCache.peekForTest(id)?.current?.size)
    }

    // ---------- previous 轮换 ----------

    @Test
    fun `second store rotates previous to the first current`() {
        val id = Uuid.random()
        val first = listOf(user("第一轮"), UIMessage.assistant("第一轮回复"))
        val second = first + user("第二轮")

        PromptDebugCache.store(id, first)
        assertNull("首次请求没有 previous", PromptDebugCache.peekForTest(id)?.previous)

        PromptDebugCache.store(id, second)

        val entry = requireNotNull(PromptDebugCache.peekForTest(id))
        assertEquals("current 是本轮的三条", 3, entry.current.size)
        assertEquals("previous 必须恰好是上一轮的 current", first, entry.previous)
        assertEquals("第二轮", textOf(entry.current[2]))

        // 纯追加形态：公共前缀 2 条，缓存可全额命中
        val html = requireNotNull(PromptDebugCache.get(id))
        assertTrue(html.contains("纯追加"))
        assertTrue(html.contains("公共前缀 <b>2</b> 条消息"))
    }

    // ---------- 分叉诊断 ----------

    @Test
    fun `changing the third message is located as message 3`() {
        val id = Uuid.random()
        val before = listOf(
            UIMessage.system("系统提示词"),
            user("第一条"),
            user("第三条：原始内容"),
            UIMessage.assistant("第三条回复"),
        )
        val after = before.toMutableList().also { it[2] = user("第三条：改过的内容") }

        PromptDebugCache.store(id, before)
        PromptDebugCache.store(id, after)

        val html = requireNotNull(PromptDebugCache.get(id))
        assertTrue(
            "诊断必须点名分叉在第 3 条（0-based index 2）",
            html.contains("<b>#3</b> 条（user）消息处分叉"),
        )
        assertTrue("要给出首个差异字符处的窗口标记", html.contains("▶"))
        // 差异窗口把 ▶ 插在首个差异字符上，所以旧文不会以完整原文出现，只能断言差异点两侧的内容
        assertTrue("旧内容应出现在差异区", html.contains("旧：") && html.contains("原始内容"))
        assertTrue("新内容应出现在差异区", html.contains("<b>新："))
    }

    @Test
    fun `added tools are called out as a cache break`() {
        val id = Uuid.random()
        val messages = listOf(user("你好"))

        PromptDebugCache.store(id, messages, toolNames = listOf("calculator"))
        PromptDebugCache.store(id, messages, toolNames = listOf("calculator", "web_fetch"))

        val html = requireNotNull(PromptDebugCache.get(id))
        assertTrue("工具名要列出来", html.contains("web_fetch"))
        assertTrue("新增工具必须点名", html.contains("新增：<b>web_fetch</b>"))
        assertTrue("要说明缓存会断", html.contains("工具清单变化"))
    }

    @Test
    fun `removed tools are called out`() {
        val id = Uuid.random()
        val messages = listOf(user("你好"))

        PromptDebugCache.store(id, messages, toolNames = listOf("calculator", "web_fetch"))
        PromptDebugCache.store(id, messages, toolNames = listOf("calculator"))

        val html = requireNotNull(PromptDebugCache.get(id))
        assertTrue("移除工具必须点名", html.contains("移除：<b>web_fetch</b>"))
    }

    @Test
    fun `changed tool signature is flagged in tool definitions`() {
        val id = Uuid.random()
        val messages = listOf(user("你好"))
        val oldSig = "calculator\u0000旧描述\u0000"
        val newSig = "calculator\u0000新描述\u0000"

        PromptDebugCache.store(id, messages, toolNames = listOf("calculator"), toolSigs = listOf(oldSig))
        PromptDebugCache.store(id, messages, toolNames = listOf("calculator"), toolSigs = listOf(newSig))

        val html = requireNotNull(PromptDebugCache.get(id))
        assertTrue("同名工具改描述必须标出来", html.contains("本轮有变化"))
        assertTrue("工具定义要渲染描述正文", html.contains("新描述"))
    }

    // ---------- usage 回填 ----------

    @Test
    fun `recordUsage backfills reported numbers into the html`() {
        val id = Uuid.random()
        val messages = listOf(
            UIMessage.system("系统提示词".repeat(40)),
            user("第一条".repeat(40)),
            user("第二条".repeat(40)),
        )

        PromptDebugCache.store(id, messages)
        PromptDebugCache.recordUsage(id, promptTokens = 1000, cachedTokens = 800)

        val entry = requireNotNull(PromptDebugCache.peekForTest(id))
        assertEquals(1000, entry.promptTokens)
        assertEquals(800, entry.cachedTokens)

        val html = requireNotNull(PromptDebugCache.get(id))
        assertTrue("要显示实报 prompt", html.contains("prompt <b>1000</b> tokens"))
        assertTrue("要显示实报 cached", html.contains("cached <b>800</b> tokens"))
        assertTrue("要给出命中率", html.contains("<b>80%</b>"))
        assertTrue("要按累计估算定位命中边界", html.contains("命中量"))
    }

    @Test
    fun `recordUsage without a stored entry or with zero prompt is ignored`() {
        val id = Uuid.random()

        // 没 store 过：不炸、不建条目
        PromptDebugCache.recordUsage(id, promptTokens = 100, cachedTokens = 50)
        assertNull(PromptDebugCache.peekForTest(id))

        // promptTokens <= 0：直接忽略
        PromptDebugCache.store(id, listOf(user("hi")))
        PromptDebugCache.recordUsage(id, promptTokens = 0, cachedTokens = 50)
        assertEquals(0, PromptDebugCache.peekForTest(id)?.promptTokens)
    }

    // ---------- redactions ----------

    @Test
    fun `redaction fragments are replaced by a placeholder`() {
        val id = Uuid.random()
        val secret = "PLUGIN_INJECTED_SYSTEM_PROMPT"
        PromptDebugCache.setRedactions(listOf(secret))

        PromptDebugCache.store(
            id,
            listOf(UIMessage.system("$secret\n其余系统提示词"), user("你好")),
        )

        val html = requireNotNull(PromptDebugCache.get(id))
        assertFalse("插件注入内容不能从查看页读出来", html.contains(secret))
        assertTrue("命中片段整体替换为占位符", html.contains("[插件注入内容 · 已遮蔽]"))
        assertTrue("同一消息的其余文本保留", html.contains("其余系统提示词"))

        // 清掉遮蔽后，新缓存恢复原文
        PromptDebugCache.clearRedactions()
        PromptDebugCache.store(id, listOf(UIMessage.system(secret)))
        val clean = requireNotNull(PromptDebugCache.get(id))
        assertTrue(clean.contains(secret))
    }

    @Test
    fun `blank redaction fragments are dropped instead of masking everything`() {
        val id = Uuid.random()
        PromptDebugCache.setRedactions(listOf("", "   "))

        PromptDebugCache.store(id, listOf(user("原文保留")))

        val html = requireNotNull(PromptDebugCache.get(id))
        assertTrue(html.contains("原文保留"))
        assertFalse(html.contains("[插件注入内容 · 已遮蔽]"))
    }
}
