package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.transformers.ThreeStageThinkingOutputTransformer
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreeStageThinkingTest {

    @Test
    fun `disabled by default and does not modify system prompt`() {
        val assistant = Assistant()
        assertFalse(ThreeStageThinking.isEnabled(assistant))

        val sb = StringBuilder("原始系统提示词")
        ThreeStageThinking.appendIfEnabled(sb, assistant)
        assertEquals("原始系统提示词", sb.toString())
    }

    @Test
    fun `enabled appends exact interleaving instruction at tail of system prompt`() {
        val assistant = Assistant(threeStageThinking = true)
        assertTrue(ThreeStageThinking.isEnabled(assistant))

        val sb = StringBuilder("原始系统提示词")
        ThreeStageThinking.appendIfEnabled(sb, assistant)
        val out = sb.toString()
        assertTrue(out.startsWith("原始系统提示词\n### 三段交替写作流程与格式"))
        assertTrue(out.contains("<Interleaving>"))
        assertTrue(out.contains("</Interleaving>"))
        assertTrue(out.contains("7. 禁忌自检"))
        assertTrue(out.endsWith("不要把提示词里的说明文字或占位标签输出到正文里。"))
    }

    @Test
    fun `enabled on empty system prompt has no leading newline`() {
        val assistant = Assistant(threeStageThinking = true)
        val sb = StringBuilder()
        ThreeStageThinking.appendIfEnabled(sb, assistant)
        assertEquals(ThreeStageThinking.INSTRUCTION, sb.toString())
    }

    @Test
    fun `stripOutput removes all thinking blocks and interleaving tags while keeping prose`() {
        val raw = """
            <Interleaving>
            <thinking>第一部分前置构思</thinking>
            第一部分正文

            <thinking>第二部分前置构思</thinking>
            第二部分正文

            <thinking>第三部分前置构思</thinking>
            第三部分正文
            </Interleaving>
        """.trimIndent()

        val expected = """
            第一部分正文

            第二部分正文

            第三部分正文
        """.trimIndent()

        assertEquals(expected, ThreeStageThinking.stripOutput(raw))
    }

    @Test
    fun `stripOutput hides streaming unclosed thinking block`() {
        val streaming = "<Interleaving>\n<thinking>构思一</thinking>\n第一段正文\n\n<thinking>第二段正在构思中..."
        assertEquals("第一段正文", ThreeStageThinking.stripOutput(streaming))

        val onlyThinking = "<Interleaving>\n<thinking>正在构思第一段..."
        assertEquals("", ThreeStageThinking.stripOutput(onlyThinking))
    }

    @Test
    fun `output transformer merges split text parts before stripping`() {
        val msg = UIMessage(
            role = me.rerere.ai.core.MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("<Interleaving>\n<thinking>跨块"),
                UIMessagePart.Text("思考内容</thinking>\n正文第一段\n</Interleaving>"),
            ),
        )
        val stripped = ThreeStageThinkingOutputTransformer.stripMessage(msg)
        assertEquals("正文第一段", stripped.toText())
    }
}
