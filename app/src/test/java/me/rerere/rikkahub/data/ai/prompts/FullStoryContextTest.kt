package me.rerere.rikkahub.data.ai.prompts

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.context.RollingContextSummary
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullStoryContextTest {

    @Test
    fun `includes complete dialogue without 12000 char or 2400 char truncation`() {
        val longFirst = "第一轮超长剧情。".repeat(400) // > 2400 chars
        val messages = (1..12).map { index ->
            val role = if (index % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT
            val text = if (index == 1) longFirst else "第 $index 轮剧情内容。" + "细节".repeat(600)
            UIMessage(role = role, parts = listOf(UIMessagePart.Text(text)))
        }

        val block = FullStoryContext.build(
            messages = messages,
            assistantName = "角色A",
            userName = "玩家甲",
        )

        assertTrue(block.contains("【场景】角色：角色A　玩家：玩家甲"))
        assertTrue(block.contains("【对话记录】"))
        assertTrue(block.contains(longFirst))
        assertTrue(block.contains("第 12 轮剧情内容"))
        assertFalse(block.contains("\n…\n"))
    }

    @Test
    fun `replaces covered prefix with rolling summary and keeps remaining messages`() {
        val m1 = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("早期的第一句")))
        val m2 = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("早期的第二句")))
        val m3 = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("之后的第三句")))
        val m4 = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("之后的第四句")))

        val summary = RollingContextSummary(
            content = "前两轮摘要：两人在雨夜相遇。",
            sourceMessageIds = listOf(m1.id.toString(), m2.id.toString()),
        )

        val block = FullStoryContext.build(
            messages = listOf(m1, m2, m3, m4),
            rollingSummary = summary,
            assistantName = "角色A",
            userName = "玩家甲",
        )

        assertTrue(block.contains("【前情摘要】"))
        assertTrue(block.contains("前两轮摘要：两人在雨夜相遇。"))
        assertFalse(block.contains("早期的第一句"))
        assertFalse(block.contains("早期的第二句"))
        assertTrue(block.contains("玩家甲：之后的第三句"))
        assertTrue(block.contains("角色A：之后的第四句"))
    }

    @Test
    fun `respects context checkpoint and contextMessageLimit`() {
        val old1 = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("检查点之前的旧消息")))
        val checkpoint = UIMessage.user("检查点摘要：主角已抵达王城。").copy(isContextCheckpoint = true)
        val n1 = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("新消息1")))
        val n2 = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("新消息2")))
        val n3 = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("新消息3")))

        val block = FullStoryContext.build(
            messages = listOf(old1, checkpoint, n1, n2, n3),
            contextMessageLimit = 2,
            assistantName = "角色A",
            userName = "玩家甲",
        )

        assertFalse(block.contains("检查点之前的旧消息"))
        assertTrue(block.contains("【前情摘要】"))
        assertTrue(block.contains("检查点摘要：主角已抵达王城。"))
        assertFalse(block.contains("新消息1"))
        assertTrue(block.contains("玩家甲：新消息3"))
    }
}
