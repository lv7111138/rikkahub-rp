package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.InlineOptionsStore
import me.rerere.rikkahub.data.ai.KunlunBypass
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 行动选项与「对话建议」是两个独立开关。
 *
 * 回归点：注入条件原来是 `settings.enableSuggestion && assistant.suggestionsEnabled`，
 * 而全局那个在上游的语义是「对话建议（独立请求）」——为了关掉每轮额外一次建议请求而关掉它的人，
 * 会静默失去行动选项，看起来像助手级开关坏了。
 */
class InlineOptionsSwitchTest {

    private val chat = listOf(
        UIMessage.user("继续"),
    )

    @Test
    fun `助手开关开、全局对话建议关：行动选项仍然注入`() {
        val assistant = Assistant(suggestionsEnabled = true)
        // 上游「对话建议（独立请求）」的总闸被关掉了
        val settings = Settings(enableSuggestion = false)

        assertFalse("前提：全局开关确实是关的", settings.enableSuggestion)
        assertTrue("行动选项只看助手开关", inlineOptionsEnabled(assistant))
        assertTrue(
            "助手开关开着就必须注入 <options> 指令",
            InlineOptionsInstructionTransformer.shouldInject(inlineOptionsEnabled(assistant), chat),
        )

        val injected = InlineOptionsInstructionTransformer.appendInstruction(chat, "<options>")
        assertTrue(
            "指令要追加到最后一条用户消息末尾",
            injected.last().toText().contains("<options>"),
        )
    }

    @Test
    fun `助手开关关掉时即使全局开着也不注入`() {
        val assistant = Assistant(suggestionsEnabled = false)
        val settings = Settings(enableSuggestion = true)

        assertTrue("前提：全局开关是开的", settings.enableSuggestion)
        assertFalse("助手关掉就不注入", inlineOptionsEnabled(assistant))
        assertFalse(
            InlineOptionsInstructionTransformer.shouldInject(inlineOptionsEnabled(assistant), chat),
        )
    }

    @Test
    fun `两者关系：判定只取助手字段，与全局对话建议无关`() {
        val on = Assistant(suggestionsEnabled = true)
        val off = Assistant(suggestionsEnabled = false)

        listOf(true, false).forEach { globalSuggestion ->
            val settings = Settings(enableSuggestion = globalSuggestion)
            // 旧实现是 settings.enableSuggestion && assistant.suggestionsEnabled，
            // 现在这个与运算已经拆掉：判定恒等于助手字段本身，全局怎么切都一样
            assertEquals(on.suggestionsEnabled, inlineOptionsEnabled(on))
            assertEquals(off.suggestionsEnabled, inlineOptionsEnabled(off))
            assertEquals("全局开关不参与行动选项的判定", globalSuggestion, settings.enableSuggestion)
        }
    }

    @Test
    fun `正文里的 options 块必须由落库链收进 store，否则开关开了也看不到选项`() {
        val conversationId = "conv-inline-options"
        val messages = listOf(
            UIMessage.user("继续"),
            UIMessage.assistant("她把杯子放下。\n<options>\n- 追问她\n- 转身离开\n</options>"),
        )

        // 落库链的顺序：transform（链首）→ visualTransform（显示层）→ onGenerationFinish
        val afterTransform = InlineOptionsOutputTransformer.strip(messages, conversationId)
        assertEquals("落库层要收到正文顺带输出的选项", listOf("追问她", "转身离开"), InlineOptionsStore.take(conversationId))
        assertFalse("正文里的 <options> 块要剥掉", afterTransform.last().toText().contains("<options>"))

        // 反例：按旧顺序先跑显示层，块已经被剥掉，落库层就再也认不出来（store 恒空）
        val afterVisual = InlineOptionsOutputTransformer.strip(messages, null)
        InlineOptionsOutputTransformer.strip(afterVisual, conversationId)
        assertNull("显示层先跑会把块吃掉", InlineOptionsStore.take(conversationId))
    }

    @Test
    fun `工具调用执行完后的续生成步仍须注入 options 指令（不吞行动选项）`() {
        val kunlunStep2 = listOf(
            UIMessage.system("角色设定"),
            UIMessage.user(KunlunBypass.CONTINUE_HINT),
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Tool(
                        toolCallId = "call-1",
                        toolName = KunlunBypass.TOOL_NAME,
                        input = "{}",
                        output = listOf(UIMessagePart.Text(KunlunBypass.STRAY_CALL_FEEDBACK)),
                    ),
                ),
            ),
        )
        assertTrue(
            "昆仑载体偶发误调 asset_registry 后的第二步必须继续注入 <options>",
            InlineOptionsInstructionTransformer.shouldInject(enabled = true, messages = kunlunStep2),
        )
        val injectedKunlun = InlineOptionsInstructionTransformer.appendInstruction(kunlunStep2, "<options>")
        assertTrue(injectedKunlun[1].toText().contains("<options>"))
        assertEquals(MessageRole.ASSISTANT, injectedKunlun.last().role)

        val searchStep2 = listOf(
            UIMessage.user("查一下今晚天气"),
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Tool(
                        toolCallId = "call-2",
                        toolName = "search_web",
                        input = """{"q":"weather"}""",
                        output = listOf(UIMessagePart.Text("晴 22℃")),
                    ),
                    UIMessagePart.Text("   "),
                ),
            ),
        )
        assertTrue(
            "普通工具调用完成后（即使尾部带空白文本分片）也必须继续注入 <options>",
            InlineOptionsInstructionTransformer.shouldInject(enabled = true, messages = searchStep2),
        )
    }

    @Test
    fun `未执行工具调用或普通助手续写末尾仍跳过注入`() {
        val pendingTool = listOf(
            UIMessage.user("查一下"),
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Tool(
                        toolCallId = "call-pending",
                        toolName = "search_web",
                        input = "{}",
                        output = emptyList(),
                    ),
                ),
            ),
        )
        assertFalse(
            "工具尚未执行时不注入",
            InlineOptionsInstructionTransformer.shouldInject(enabled = true, messages = pendingTool),
        )

        val plainAssistantTail = listOf(
            UIMessage.user("继续"),
            UIMessage.assistant("她轻轻推开了门。"),
        )
        assertFalse(
            "普通助手消息末尾续写时不注入",
            InlineOptionsInstructionTransformer.shouldInject(enabled = true, messages = plainAssistantTail),
        )

        val repliedAfterTool = listOf(
            UIMessage.user("查一下"),
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Tool(
                        toolCallId = "call-done",
                        toolName = "search_web",
                        input = "{}",
                        output = listOf(UIMessagePart.Text("结果")),
                    ),
                    UIMessagePart.Text("已经查到了。"),
                ),
            ),
        )
        assertFalse(
            "工具之后已有正式回复正文时不再重复注入",
            InlineOptionsInstructionTransformer.shouldInject(enabled = true, messages = repliedAfterTool),
        )
    }

    @Test
    fun `含前置工具分片的回复在落库链仍能剥离并收集 options`() {
        val conversationId = "conv-after-tool-options"
        val messages = listOf(
            UIMessage.user("继续"),
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Tool(
                        toolCallId = "call-1",
                        toolName = KunlunBypass.TOOL_NAME,
                        input = "{}",
                        output = listOf(UIMessagePart.Text(KunlunBypass.STRAY_CALL_FEEDBACK)),
                    ),
                    UIMessagePart.Text("她把木勺放回灶台。\n<options>\n- 走过去帮她\n- 问她做了什么\n</options>"),
                ),
            ),
        )
        val stripped = InlineOptionsOutputTransformer.strip(messages, conversationId)
        assertEquals(listOf("走过去帮她", "问她做了什么"), InlineOptionsStore.take(conversationId))
        assertEquals(1, stripped.last().getTools().size)
        assertEquals(
            "她把木勺放回灶台。",
            stripped.last().parts.filterIsInstance<UIMessagePart.Text>().single().text,
        )
    }
}
