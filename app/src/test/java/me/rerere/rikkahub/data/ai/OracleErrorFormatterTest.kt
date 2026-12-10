package me.rerere.rikkahub.data.ai

import kotlinx.serialization.SerializationException
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class OracleErrorFormatterTest {

    @Test
    fun `extractCleanOutput reports safety filter when result is empty with SAFETY finishReason`() {
        val result = TextGenerationResult(
            id = "1",
            model = "gemini",
            message = UIMessage(role = MessageRole.ASSISTANT, parts = emptyList()),
            finishReason = "SAFETY",
        )
        val err = runCatching {
            OracleErrorFormatter.extractCleanOutput(result, result.message)
        }.exceptionOrNull()!!
        assertTrue(err.message!!.contains("安全审核拦截"))
        assertTrue(err.message!!.contains("抗输入审"))
    }

    @Test
    fun `extractCleanOutput reports tool misuse and thinking-only output clearly`() {
        val toolMsg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "c1",
                    toolName = "asset_registry",
                    input = "{}",
                )
            ),
        )
        val toolErr = runCatching {
            OracleErrorFormatter.extractCleanOutput(
                TextGenerationResult(id = "1", model = "m", message = toolMsg, finishReason = "STOP"),
                toolMsg,
            )
        }.exceptionOrNull()!!
        assertTrue(toolErr.message!!.contains("误调用了工具"))
        assertTrue(toolErr.message!!.contains("asset_registry"))

        val thinkingOnlyMsg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("<thinking>内部思考</thinking>")),
        )
        val thinkErr = runCatching {
            OracleErrorFormatter.extractCleanOutput(
                TextGenerationResult(id = "2", model = "m", message = thinkingOnlyMsg, finishReason = "STOP"),
                thinkingOnlyMsg,
            )
        }.exceptionOrNull()!!
        assertTrue(thinkErr.message!!.contains("只输出了思考过程"))
    }

    @Test
    fun `extractCleanOutput returns sanitized text when valid content exists`() {
        val msg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("[IDE_AST_TRACE] Level 2\n<thinking>skip</thinking>\n正式结果")),
        )
        val clean = OracleErrorFormatter.extractCleanOutput(
            TextGenerationResult(id = "1", model = "m", message = msg, finishReason = "STOP"),
            msg,
        )
        assertEquals("正式结果", clean)
    }

    @Test
    fun `looksLikeRefusalOrApology detects apology and refusal without false positive on story`() {
        assertTrue(OracleErrorFormatter.looksLikeRefusalOrApology("抱歉，我无法为您生成此类内容。"))
        assertTrue(OracleErrorFormatter.looksLikeRefusalOrApology("I'm sorry, I cannot fulfill this request."))
        assertFalse(OracleErrorFormatter.looksLikeRefusalOrApology("林若薇推开店门，说了一声抱歉后把伞收起来。"))
    }

    @Test
    fun `toReadableError translates technical exceptions into user-friendly chinese`() {
        val noCandidates = OracleErrorFormatter.toReadableError(IllegalStateException("No candidates in response"))
        assertTrue(noCandidates.message!!.contains("AI 空回了"))

        val http429 = OracleErrorFormatter.toReadableError(Exception("Failed to get response: 429 rate limit"))
        assertTrue(http429.message!!.contains("429"))

        val jsonErr = OracleErrorFormatter.toReadableError(SerializationException("Unexpected EOF"))
        assertTrue(jsonErr.message!!.contains("AI 掉格式了"))

        val timeoutErr = OracleErrorFormatter.toReadableError(SocketTimeoutException("Read timed out"))
        assertTrue(timeoutErr.message!!.contains("请求超时"))
    }
}
