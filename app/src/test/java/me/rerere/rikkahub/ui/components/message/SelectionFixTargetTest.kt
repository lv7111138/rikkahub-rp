package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.components.richtext.SelectionFixMode
import me.rerere.rikkahub.ui.components.richtext.SelectionFixTextToolbar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 选段校正「改哪条消息」的取目标规则。
 *
 * 这块是纯映射，出错的后果很具体：**改了别人那一段**——预览是按 A 的偏移算的，
 * 写回时按 B 的正文插进去，等于把两句不相干的话缝在一起。
 * 所以把「指定哪条就哪条」「指定没了退回到最后一条助手回复」两件事钉住。
 */
class SelectionFixTargetTest {

    private fun message(role: MessageRole, text: String) = UIMessage(
        role = role,
        parts = listOf(UIMessagePart.Text(text)),
    )

    @Test
    fun `指定了消息就改指定的那条`() {
        val first = message(MessageRole.USER, "第一句")
        val second = message(MessageRole.ASSISTANT, "第二句")
        val third = message(MessageRole.ASSISTANT, "第三句")
        val messages = listOf(first, second, third)

        assertEquals(first, resolveSelectionFixTarget(messages, first.id))
        assertEquals(second, resolveSelectionFixTarget(messages, second.id))
    }

    @Test
    fun `没指定目标就退回最后一条助手回复`() {
        val user = message(MessageRole.USER, "第一句")
        val assistant1 = message(MessageRole.ASSISTANT, "第二句")
        val assistant2 = message(MessageRole.ASSISTANT, "第三句")
        val userTail = message(MessageRole.USER, "第四句")

        assertEquals(
            assistant2,
            resolveSelectionFixTarget(listOf(user, assistant1, assistant2, userTail), null),
        )
    }

    @Test
    fun `目标消息已经不在了就退回最后一条助手回复`() {
        val user = message(MessageRole.USER, "第一句")
        val assistant = message(MessageRole.ASSISTANT, "第二句")
        val messages = listOf(user, assistant)

        // 消息被删 / 切到了别的分支：那个 id 已经不在列表里
        assertEquals(assistant, resolveSelectionFixTarget(messages, Uuid.random()))
    }

    @Test
    fun `指定用户消息也照办（用户自己发的那段也要能改）`() {
        val user = message(MessageRole.USER, "我发的话")
        val assistant = message(MessageRole.ASSISTANT, "助手的话")

        assertEquals(user, resolveSelectionFixTarget(listOf(user, assistant), user.id))
    }

    @Test
    fun `列表里没有助手回复时返回空`() {
        val user = message(MessageRole.USER, "只有这一句")

        assertNull(resolveSelectionFixTarget(listOf(user), null))
        assertNull(resolveSelectionFixTarget(emptyList(), null))
    }

    @Test
    fun `替换新版消息后只更新 targetId 而保持 sessionId 不变`() {
        val oldId = Uuid.random()
        val newId = Uuid.random()
        val binding = SelectionFixRequest.attach { }
        try {
            SelectionFixRequest.openWithSelection(
                messageId = oldId,
                selection = me.rerere.rikkahub.ui.components.richtext.SelectedBubbleText("测试片段"),
            )
            val openedSession = SelectionFixRequest.sessionId

            SelectionFixRequest.onTargetReplaced(oldId = oldId, newId = newId)
            assertEquals(newId, SelectionFixRequest.targetId)
            assertEquals(openedSession, SelectionFixRequest.sessionId)
        } finally {
            SelectionFixRequest.close()
            SelectionFixRequest.detach(binding)
        }
    }

    @Test
    fun `长按选字菜单标签为 AI校正 与 手动校正，且模式按入口正确传递并复位`() {
        assertEquals("AI校正", SelectionFixTextToolbar.LABEL_AI_FIX)
        assertEquals("手动校正", SelectionFixTextToolbar.LABEL_MANUAL_FIX)

        val targetId = Uuid.random()
        val binding = SelectionFixRequest.attach { }
        try {
            SelectionFixRequest.openWithSelection(
                messageId = targetId,
                selection = me.rerere.rikkahub.ui.components.richtext.SelectedBubbleText("测试片段"),
                mode = SelectionFixMode.MANUAL,
            )
            assertEquals(SelectionFixMode.MANUAL, SelectionFixRequest.mode)
            assertEquals(targetId, SelectionFixRequest.targetId)

            SelectionFixRequest.close()
            assertEquals(SelectionFixMode.AI, SelectionFixRequest.mode)
            assertNull(SelectionFixRequest.targetId)
        } finally {
            SelectionFixRequest.close()
            SelectionFixRequest.detach(binding)
        }
    }
}
