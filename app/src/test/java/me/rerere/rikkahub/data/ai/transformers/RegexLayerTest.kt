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
 * 酒馆正则三态分层：「发送给模型的文本 / 落库的文本 / 显示出来的文本」各自该改还是不该改。
 *
 * 生产路径就是这三个函数：
 * - 发送：[RegexPromptOnlyTransformer] → [promptLayerRegexes] + [replaceRegexesForLayer]；
 * - 落库：[RegexOutputTransformer.transform] → [storageLayerRegexes] + [replaceRegexesForLayer]；
 * - 显示：渲染侧直接调 `String.replaceRegexes(visual = true)`（`ChatMessage` / `ChatMessageReasoning`）。
 *
 * 回归点：以前 `RegexOutputTransformer` 只有 `visualTransform` 且硬写 `visual = false`，
 * 而 `finishStep` 的返回值会被 `AgentLoop` 直接落进会话 —— `promptOnly` 的脚本因此被写进正文，
 * 气泡、历史、导出全是改后的文本。
 */
class RegexLayerTest {

    private val original = "他把<hidden>钥匙</hidden>放在桌上。"
    private val stripped = "他把钥匙放在桌上。"

    /** 去掉 `<hidden>` 标记；三态由参数决定。 */
    private fun hiddenTag(promptOnly: Boolean = false, visualOnly: Boolean = false) = AssistantRegex(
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

    /** 组装请求时那一趟（作用在副本上，不写回会话）。 */
    private fun sent(assistant: Assistant): String =
        history.replaceRegexesForLayer(assistant, assistant.regexes.promptLayerRegexes(), "conv")
            .last().text()

    /** 落库那一趟（`finishStep` 的 `transforms` 阶段）。 */
    private fun stored(assistant: Assistant): String =
        history.replaceRegexesForLayer(assistant, assistant.regexes.storageLayerRegexes(), "conv")
            .last().text()

    /** 渲染时那一趟（`visual = true`）。 */
    private fun displayed(assistant: Assistant): String =
        original.replaceRegexes(assistant, AssistantAffectScope.ASSISTANT, visual = true)

    @Test
    fun `两层都生效的脚本：发送改、落库改、显示改`() {
        val assistant = assistant(hiddenTag())

        assertEquals("落库要改", stripped, stored(assistant))
        assertEquals("显示要改", stripped, displayed(assistant))
        // 存档里已经是改后的文本，发送层不再重复套一遍（否则替换串会叠双份）
        assertEquals("默认脚本不该在发送层重复应用", original, sent(assistant))
    }

    @Test
    fun `visualOnly 的脚本：只改显示，落库与发送都是原文`() {
        val assistant = assistant(hiddenTag(visualOnly = true))

        assertEquals("落库必须是原文", original, stored(assistant))
        assertEquals("发送不能受显示层影响", original, sent(assistant))
        assertEquals("只有显示层生效", stripped, displayed(assistant))
    }

    @Test
    fun `promptOnly 的脚本：只改发送，落库与显示都是原文`() {
        val assistant = assistant(hiddenTag(promptOnly = true))

        assertEquals("落库必须是原文", original, stored(assistant))
        assertEquals("发给模型的文本要改", stripped, sent(assistant))
        assertEquals("显示必须是原文", original, displayed(assistant))
    }

    @Test
    fun `三层混用各走各的那一份`() {
        val assistant = assistant(
            hiddenTag(promptOnly = true),
            AssistantRegex(
                id = Uuid.random(),
                name = "去掉眼睛标记",
                findRegex = "</?eye>",
                replaceString = "",
                affectingScope = setOf(AssistantAffectScope.ASSISTANT),
                visualOnly = true,
            ),
        )
        val mixed = listOf(
            UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("继续"))),
            UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("<eye>$original</eye>"))),
        )

        assertEquals(
            "落库只跑默认脚本，两种标记都还在",
            "<eye>$original</eye>",
            mixed.replaceRegexesForLayer(assistant, assistant.regexes.storageLayerRegexes(), "conv").last().text(),
        )
        assertEquals(
            "发送只跑 promptOnly",
            "<eye>$stripped</eye>",
            mixed.replaceRegexesForLayer(assistant, assistant.regexes.promptLayerRegexes(), "conv").last().text(),
        )
        assertEquals(
            "显示跑 visualOnly + 默认（<eye> 被剥掉，promptOnly 的 <hidden> 原样留着）",
            original,
            "<eye>$original</eye>".replaceRegexes(assistant, AssistantAffectScope.ASSISTANT, visual = true),
        )
    }
}
