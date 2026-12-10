package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.data.model.replaceRegexes
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 三态在生产链路上的实际效果（不是引擎单测，而是模拟 `finishStep` 那一趟）。
 *
 * 官方酒馆只有三种状态，用户原话：
 * 「选了仅视觉 / 选了只改发给 AI 的内容 / 两个都不选」。
 *
 * | promptOnly | visualOnly | 落库（气泡、历史、导出） | 发送给模型 | 显示 |
 * | --- | --- | --- | --- | --- |
 * | false | false | **改** | 改（存档已是改后文本） | 不改（存档已改） |
 * | true  | false | 不改 | 改 | 不改（显示原文） |
 * | false | true  | 不改 | 不改 | 改 |
 */
class RegexStoragePipelineTest {

    private val original = "他把<hidden>钥匙</hidden>放在桌上。"
    private val stripped = "他把钥匙放在桌上。"

    private fun regex(promptOnly: Boolean = false, visualOnly: Boolean = false) = AssistantRegex(
        id = Uuid.random(),
        name = "去掉 hidden 标记",
        findRegex = "</?hidden>",
        replaceString = "",
        affectingScope = setOf(AssistantAffectScope.ASSISTANT),
        promptOnly = promptOnly,
        visualOnly = visualOnly,
    )

    private fun assistant(vararg regexes: AssistantRegex) = Assistant(regexes = regexes.toList())

    private val history = listOf(
        UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("继续"))),
        UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text(original))),
    )

    private fun UIMessage.text(): String =
        parts.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }

    /** 落库：生产里就是 `RegexOutputTransformer.transform`（这里直接调同一个 helper）。 */
    private fun stored(assistant: Assistant): String =
        history.replaceRegexesForLayer(assistant, assistant.regexes.storageLayerRegexes(), "conv")
            .last().text()

    /** 显示：渲染侧走的就是这条（`visual = true`）。 */
    private fun displayed(assistant: Assistant, storedText: String): String =
        storedText.replaceRegexes(assistant, AssistantAffectScope.ASSISTANT, visual = true)

    @Test
    fun `两个都不选 —— 落库直接替换，显示不再重复替换`() {
        val assistant = assistant(regex())
        val storedText = stored(assistant)

        assertEquals("落库必须真的替换", stripped, storedText)
        assertEquals("存档已是改后文本，显示层不该再改一遍", stripped, displayed(assistant, storedText))
    }

    @Test
    fun `仅视觉 —— 落库保持原文，显示替换`() {
        val assistant = assistant(regex(visualOnly = true))
        val storedText = stored(assistant)

        assertEquals("落库必须是原文", original, storedText)
        assertEquals("显示要替换", stripped, displayed(assistant, storedText))
    }

    @Test
    fun `只改发送 —— 落库与显示都是原文`() {
        val assistant = assistant(regex(promptOnly = true))
        val storedText = stored(assistant)

        assertEquals("落库必须是原文", original, storedText)
        assertEquals("显示也必须是原文", original, displayed(assistant, storedText))
    }

    @Test
    fun `落库层只挑两个都不选的脚本`() {
        val assistant = assistant(
            regex(),
            regex(visualOnly = true),
            regex(promptOnly = true),
        )

        assertEquals(1, assistant.regexes.storageLayerRegexes().size)
        assertEquals(1, assistant.regexes.promptLayerRegexes().size)
    }
}
