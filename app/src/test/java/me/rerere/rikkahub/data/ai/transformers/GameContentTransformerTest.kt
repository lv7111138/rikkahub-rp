package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.GameContentTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GameContentTransformerTest {

    private fun toolCall(arguments: String) = UIMessagePart.Tool(
        toolCallId = "call_1",
        toolName = GameContentTool.TOOL_NAME,
        input = arguments,
        output = emptyList(),
    )

    private fun assistantMessage(vararg parts: UIMessagePart) =
        UIMessage(role = MessageRole.ASSISTANT, parts = parts.toList())

    @Test
    fun `game_content call is restored to plain text`() {
        val message = assistantMessage(
            toolCall("""{"content":"这是正文"}"""),
        )

        val restored = GameContentTransformer.restoreForTest(message)

        assertEquals(listOf<UIMessagePart>(UIMessagePart.Text("这是正文")), restored.parts)
    }

    @Test
    fun `restoring is a no-op for other tools`() {
        val message = assistantMessage(
            UIMessagePart.Tool(toolCallId = "c", toolName = "search_web", input = "{}", output = emptyList()),
        )

        assertSame(message, GameContentTransformer.restoreForTest(message))
    }

    @Test
    fun `restoring is a no-op for user messages`() {
        val message = UIMessage(role = MessageRole.USER, parts = listOf(toolCall("""{"content":"x"}""")))

        assertSame(message, GameContentTransformer.restoreForTest(message))
    }

    @Test
    fun `unfinished arguments keep the tool call instead of swallowing output`() {
        val message = assistantMessage(toolCall("""{"conte"""))

        assertSame(message, GameContentTransformer.restoreForTest(message))
    }

    @Test
    fun `reasoning and text parts keep their order around the restored body`() {
        val message = assistantMessage(
            UIMessagePart.Reasoning(reasoning = "想一想"),
            toolCall("""{"content":"正文"}"""),
        )

        val restored = GameContentTransformer.restoreForTest(message)

        assertEquals(2, restored.parts.size)
        assertTrue(restored.parts[0] is UIMessagePart.Reasoning)
        assertEquals(UIMessagePart.Text("正文"), restored.parts[1])
    }

    @Test
    fun `empty content consumes the call without leaving an empty bubble`() {
        val message = assistantMessage(toolCall("""{"content":""}"""))

        val restored = GameContentTransformer.restoreForTest(message)

        assertTrue(restored.parts.isEmpty())
    }
}
