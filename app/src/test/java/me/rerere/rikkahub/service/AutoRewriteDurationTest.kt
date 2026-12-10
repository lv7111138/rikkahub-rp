package me.rerere.rikkahub.service

import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 二次生成（初稿 + 反思重写）各分支独立记录生成耗时的回归单测。
 */
class AutoRewriteDurationTest {

    @Test
    fun `two passes record independent generationTimeMs on branch 1 and branch 2`() {
        val nodeId = Uuid.random()
        val draftMsg = UIMessage(
            id = Uuid.random(),
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("初稿正文")),
            usage = TokenUsage(promptTokens = 1000, completionTokens = 400, totalTokens = 1400),
            generationTimeMs = 15L, // 模拟抗截断代理攒包导致 AgentLoop 只记到极短首包耗时（显示 0.0s）
        )
        val rewriteMsg = UIMessage(
            id = Uuid.random(),
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("重写正文")),
            usage = TokenUsage(promptTokens = 1600, completionTokens = 500, totalTokens = 2100),
            generationTimeMs = 12L,
        )

        var conversation = Conversation(
            id = Uuid.random(),
            assistantId = Uuid.random(),
            messageNodes = listOf(
                MessageNode(id = nodeId, messages = listOf(draftMsg), selectIndex = 0)
            ),
        )

        // 第一轮结束：把第一轮真实耗时 18s 写入第 1 分支
        conversation = conversation.withMessageGenerationTime(
            targetNodeId = nodeId,
            targetMessageId = draftMsg.id,
            elapsedMs = 18_000L,
        )

        // 第二轮追加为第 2 分支并选中
        conversation = conversation.upsertMessage(nodeId, rewriteMsg)

        // 第二轮结束：把第二轮独立耗时 12s 写入第 2 分支（不得覆盖第 1 分支）
        conversation = conversation.withMessageGenerationTime(
            targetNodeId = nodeId,
            targetMessageId = rewriteMsg.id,
            elapsedMs = 12_000L,
        )

        val node = conversation.messageNodes.single()
        assertEquals(2, node.messages.size)
        assertEquals(18_000L, node.messages[0].generationTimeMs)
        assertEquals(12_000L, node.messages[1].generationTimeMs)
        assertEquals(1, node.selectIndex)
    }

    @Test
    fun `non-matching targetMessageId does not clobber existing branch duration`() {
        val nodeId = Uuid.random()
        val draftMsg = UIMessage(
            id = Uuid.random(),
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("初稿正文")),
            generationTimeMs = 20_000L,
        )
        val conversation = Conversation(
            id = Uuid.random(),
            assistantId = Uuid.random(),
            messageNodes = listOf(
                MessageNode(id = nodeId, messages = listOf(draftMsg), selectIndex = 0)
            ),
        )

        // 第二轮在未产生新消息前被取消或失败，使用不存在的消息 id 时不改写第一轮耗时
        val unchanged = conversation.withMessageGenerationTime(
            targetNodeId = nodeId,
            targetMessageId = Uuid.random(),
            elapsedMs = 2_000L,
        )

        assertEquals(20_000L, unchanged.messageNodes.single().messages.single().generationTimeMs)
    }
}
