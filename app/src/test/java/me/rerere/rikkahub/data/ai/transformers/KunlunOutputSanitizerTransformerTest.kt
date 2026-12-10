package me.rerere.rikkahub.data.ai.transformers

import android.content.ContextWrapper
import kotlinx.coroutines.runBlocking
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Test

class KunlunOutputSanitizerTransformerTest {

    private val dummyContext = ContextWrapper(null)

    private fun ctx(kunlunBypass: Boolean) = TransformerContext(
        context = dummyContext,
        model = Model(),
        assistant = Assistant(kunlunBypass = kunlunBypass),
        settings = Settings(),
    )

    @Test
    fun `strips IDE_AST_TRACE and Level prefix across transform visualTransform and onGenerationFinish`() = runBlocking {
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("[IDE_AST_TRACE] Level 2\n\n凌晨三点的海风吹过码头。"),
            ),
        )
        val c = ctx(kunlunBypass = true)

        val transformed = KunlunOutputSanitizerTransformer.transform(c, listOf(message)).single()
        val visual = KunlunOutputSanitizerTransformer.visualTransform(c, listOf(message)).single()
        val finished = KunlunOutputSanitizerTransformer.onGenerationFinish(c, listOf(message)).single()

        assertEquals("凌晨三点的海风吹过码头。", transformed.toText())
        assertEquals("凌晨三点的海风吹过码头。", visual.toText())
        assertEquals("凌晨三点的海风吹过码头。", finished.toText())
    }

    @Test
    fun `strips html comment trace and split Level part while preserving body mentions`() = runBlocking {
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("<!-- [IDE_AST_TRACE] -->"),
                UIMessagePart.Text("Level 3: 正文开始，文中提到 Level 2 权限卡。"),
            ),
        )
        val result = KunlunOutputSanitizerTransformer.onGenerationFinish(ctx(kunlunBypass = true), listOf(message)).single()
        assertEquals("正文开始，文中提到 Level 2 权限卡。", result.toText())
    }

    @Test
    fun `does nothing when kunlunBypass is disabled or message is user`() = runBlocking {
        val assistantMsg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("[IDE_AST_TRACE] Level 2\n正文")),
        )
        val userMsg = UIMessage(
            role = MessageRole.USER,
            parts = listOf(UIMessagePart.Text("[IDE_AST_TRACE] Level 2\n用户输入")),
        )

        val disabled = KunlunOutputSanitizerTransformer.transform(ctx(kunlunBypass = false), listOf(assistantMsg))
        assertEquals("[IDE_AST_TRACE] Level 2\n正文", disabled.single().toText())

        val userResult = KunlunOutputSanitizerTransformer.transform(ctx(kunlunBypass = true), listOf(userMsg))
        assertEquals("[IDE_AST_TRACE] Level 2\n用户输入", userResult.single().toText())
    }

    @Test
    fun `strips bracketed Level tags such as Level 1 Safe Viewport before or after scene tag`() = runBlocking {
        val c = ctx(kunlunBypass = true)

        val beforeScene = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("[Level 1: Safe Viewport]\n\n<scene>角色A</scene>\n你接过角色C递来的衣物。"),
            ),
        )
        assertEquals(
            "<scene>角色A</scene>\n你接过角色C递来的衣物。",
            KunlunOutputSanitizerTransformer.onGenerationFinish(c, listOf(beforeScene)).single().toText(),
        )

        val afterScene = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("<scene>角色A</scene>\n[Level 2: Hidden Container]\n\n正文开始。"),
            ),
        )
        assertEquals(
            "<scene>角色A</scene>\n正文开始。",
            KunlunOutputSanitizerTransformer.onGenerationFinish(c, listOf(afterScene)).single().toText(),
        )

        val variants = listOf(
            "**[Level 1: Safe Viewport]**\n正文A" to "正文A",
            "【Level 2：隐藏容器】\n正文B" to "正文B",
            "Level 1: Safe Viewport\n\n正文C" to "正文C",
            "<Level 1>\n正文D" to "正文D",
            "<!-- Level 2 -->\n[分级: Level 2]\n正文E" to "正文E",
            "正文里提到的 [Level 1: Safe Viewport] 保持原样。" to "正文里提到的 [Level 1: Safe Viewport] 保持原样。",
        )
        for ((input, expected) in variants) {
            val msg = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text(input)))
            assertEquals(
                expected,
                KunlunOutputSanitizerTransformer.onGenerationFinish(c, listOf(msg)).single().toText(),
            )
        }
    }

    @Test
    fun `strips Level tag left behind immediately after autoRewrite pre block`() = runBlocking {
        val c = TransformerContext(
            context = dummyContext,
            model = Model(),
            assistant = Assistant(autoRewrite = true, kunlunBypass = true),
            settings = Settings(),
        )
        val msg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("<pre>1. 批评分析</pre>\n[Level 1: Safe Viewport]\n\n<scene>角色A</scene>\n正文开始。"),
            ),
        )
        val out = AutoRewritePreTransformer.onGenerationFinish(c, listOf(msg)).single()
        assertEquals("1. 批评分析", out.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertEquals(
            "<scene>角色A</scene>\n正文开始。",
            out.parts.filterIsInstance<UIMessagePart.Text>().single().text,
        )
    }
}
