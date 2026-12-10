package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMessageNerdLineTest {
    @Test
    fun `正文字数统计忽略空白与思考分片`() {
        val msg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Reasoning("思考过程不应计入正文字数"),
                UIMessagePart.Text("夜风起了，\n她推开门。\n\n  桌上的茶已经凉了。"),
            ),
        )
        assertEquals(19, countVisibleBodyChars(msg))
    }

    @Test
    fun `多段正文分片会累加非空白字符数`() {
        val msg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("第一段 123"),
                UIMessagePart.Reasoning("忽略"),
                UIMessagePart.Text("\t第二段\n"),
            ),
        )
        assertEquals(9, countVisibleBodyChars(msg))
    }

    @Test
    fun `仅含空白或非正文分片时返回零`() {
        val msg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Reasoning("只有思考"),
                UIMessagePart.Text(" \n\t "),
            ),
        )
        assertEquals(0, countVisibleBodyChars(msg))
    }
}
