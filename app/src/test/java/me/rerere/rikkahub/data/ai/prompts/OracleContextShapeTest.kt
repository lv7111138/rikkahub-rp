package me.rerere.rikkahub.data.ai.prompts

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 辅助功能共用的上下文构建 + 提示词形状。
 *
 * 统一形状：**SYSTEM = 任务提示词 + 设定上下文 + 剧情上下文；USER = 玩家这次的要求。**
 * 这里断言"上下文进 SYSTEM、要求进 USER"，以及预算上限确实生效。
 */
class OracleContextShapeTest {

    private val conversationText = buildString {
        repeat(60) { index ->
            appendLine(if (index % 2 == 0) "玩家$index：她推门进来。" else "角色$index：你来了。")
        }
    }

    @Test
    fun `story qa keeps the off stage analyst rules`() {
        val system = StoryQaPrompt.buildSystem("【角色设定】沈青璃")
        assertTrue(system.contains("剧情小助手"))
        assertTrue(system.contains("不代入故事角色"))
        assertTrue(system.contains("不要自行补全或编造"))
        assertTrue(system.contains("【故事上下文】"))
        assertTrue(system.contains("沈青璃"))
    }

    @Test
    fun `suggestion context puts the scene header summary and recent turns`() {
        val messages = listOf(
            UIMessage(role = MessageRole.USER, parts = listOf(me.rerere.ai.ui.UIMessagePart.Text("她推门进来。"))),
            UIMessage(role = MessageRole.ASSISTANT, parts = listOf(me.rerere.ai.ui.UIMessagePart.Text("你来了。"))),
        )
        val block = SuggestionContext.build(
            messages = messages,
            summary = "此前她在雨里等了整夜。",
            assistantName = "林若薇",
            userName = "我",
        )
        assertTrue(block.contains("【场景】角色：林若薇"))
        assertTrue(block.contains("【前情摘要】"))
        assertTrue(block.contains("此前她在雨里等了整夜。"))
        assertTrue(block.contains("【最近对话】"))
        assertTrue(block.contains("林若薇：你来了。"))
        assertTrue(block.contains("我：她推门进来。"))
    }

    @Test
    fun `suggestion context respects the character budget`() {
        val messages = (1..200).map { index ->
            UIMessage(
                role = if (index % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT,
                parts = listOf(me.rerere.ai.ui.UIMessagePart.Text("第 $index 句。" + "啊".repeat(400))),
            )
        }
        val block = SuggestionContext.build(messages = messages, budgetChars = 6_000)
        assertTrue("预算没生效：${block.length}", block.length <= 6_000 + 200)
    }

    @Test
    fun `long single turns are clipped but the newest one always survives`() {
        val messages = listOf(
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(me.rerere.ai.ui.UIMessagePart.Text("头".repeat(3000) + "尾".repeat(3000))),
            )
        )
        val block = SuggestionContext.build(messages = messages, assistantName = "角色")
        assertTrue(block.contains("…"))
        assertTrue(block.length < 3_000)
    }

    @Test
    fun `summary alone still yields a block when there are no messages`() {
        val block = SuggestionContext.build(messages = emptyList(), summary = " 只有摘要 ")
        assertEquals("只有摘要", block)
    }

    @Test
    fun `context block carries the speaker names and never drops the newest turn`() {
        // 四个功能的 SYSTEM 都靠这一层拼上下文：抬头 + 正文都在，且最新一条永远在
        val block = SuggestionContext.build(
            messages = listOf(
                UIMessage(
                    role = MessageRole.USER,
                    parts = listOf(me.rerere.ai.ui.UIMessagePart.Text(conversationText)),
                )
            ),
            assistantName = "林若薇",
        )
        assertTrue(block.contains("【场景】"))
        // 没传 userName 时，用户侧统一记作「玩家」
        assertTrue(block.contains("玩家："))
        assertTrue(block.contains("她推门进来。"))
    }
}
