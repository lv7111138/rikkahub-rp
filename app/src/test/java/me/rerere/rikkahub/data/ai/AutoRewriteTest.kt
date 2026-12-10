package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.transformers.AutoRewritePreTransformer
import me.rerere.rikkahub.data.ai.transformers.BeatGuideTransformer
import me.rerere.rikkahub.data.ai.transformers.TransformerContext
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Beat
import me.rerere.rikkahub.data.model.BeatPlan
import me.rerere.rikkahub.ui.components.message.ManualAutoRewriteRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import android.content.ContextWrapper
import kotlinx.coroutines.test.runTest
import kotlin.uuid.Uuid

class AutoRewriteTest {

    private val dummyContext = ContextWrapper(null)

    @Test
    fun `disabled by default and resolves draft model only when configured and valid`() {
        val draftModel = Model(id = Uuid.random(), modelId = "gemini-4-hydrogen", displayName = "4H")
        val chatModel = Model(id = Uuid.random(), modelId = "claude-sonnet", displayName = "Sonnet")
        val provider = ProviderSetting.OpenAI(
            id = Uuid.random(),
            name = "Test",
            models = listOf(draftModel, chatModel),
        )
        val settings = Settings(providers = listOf(provider))

        val defaultAssistant = Assistant()
        assertFalse(AutoRewrite.isEnabled(defaultAssistant))
        assertNull(AutoRewrite.resolveDraftModelAndProvider(settings, defaultAssistant))

        val withDraft = Assistant(autoRewrite = true, autoRewriteDraftModelId = draftModel.id)
        assertTrue(AutoRewrite.isEnabled(withDraft))
        val resolved = AutoRewrite.resolveDraftModelAndProvider(settings, withDraft)
        assertEquals(draftModel.id, resolved?.first?.id)
        assertEquals(provider.id, resolved?.second?.id)

        // 不存在的模型 id 时返回 null（调用侧回退到当前聊天模型）
        val missingModel = Assistant(autoRewrite = true, autoRewriteDraftModelId = Uuid.random())
        assertNull(AutoRewrite.resolveDraftModelAndProvider(settings, missingModel))
    }

    @Test
    fun `pre transformer folds pre analysis into reasoning when autoRewrite is enabled`() = runTest {
        val assistant = Assistant(autoRewrite = true)
        val ctx = TransformerContext(
            context = dummyContext,
            model = Model(),
            assistant = assistant,
            settings = Settings(),
        )
        val msg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("<pre>1. 问题分析\n2. 重写方案</pre>\n\n重写后的正文。"),
            ),
        )

        val out = AutoRewritePreTransformer.onGenerationFinish(ctx, listOf(msg)).single()
        val reasoning = out.parts.filterIsInstance<UIMessagePart.Reasoning>().single()
        val text = out.toText().trim()
        assertEquals("1. 问题分析\n2. 重写方案", reasoning.reasoning)
        assertEquals("重写后的正文。", text)
    }

    @Test
    fun `pre transformer merges pre analysis into existing reasoning without touching disabled assistant`() = runTest {
        val msg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Reasoning(reasoning = "原生思考"),
                UIMessagePart.Text("<pre>批评内容</pre>\n正文内容"),
            ),
        )

        // 开关关闭时透传不动
        val disabledCtx = TransformerContext(
            context = dummyContext,
            model = Model(),
            assistant = Assistant(autoRewrite = false),
            settings = Settings(),
        )
        val untouched = AutoRewritePreTransformer.onGenerationFinish(disabledCtx, listOf(msg)).single()
        assertTrue(untouched.toText().contains("<pre>"))

        // 开关开启时合并进已有 Reasoning
        val enabledCtx = TransformerContext(
            context = dummyContext,
            model = Model(),
            assistant = Assistant(autoRewrite = true),
            settings = Settings(),
        )
        val merged = AutoRewritePreTransformer.onGenerationFinish(enabledCtx, listOf(msg)).single()
        val reasoning = merged.parts.filterIsInstance<UIMessagePart.Reasoning>().single()
        assertTrue(reasoning.reasoning.contains("原生思考"))
        assertTrue(reasoning.reasoning.contains("批评内容"))
        assertEquals("正文内容", merged.toText().trim())
    }

    @Test
    fun `sanitizeDraftForRewrite strips thinking and interleaving tags before second pass`() {
        val rawDraft = """
            <Interleaving>
            <thinking>
            第一段思考过程
            </thinking>
            第一段初稿正文。

            <thinking>
            第二段思考过程
            </thinking>
            第二段初稿正文。
            </Interleaving>
        """.trimIndent()

        val cleaned = AutoRewrite.sanitizeDraftForRewrite(rawDraft)
        assertFalse(cleaned.contains("<thinking>"))
        assertFalse(cleaned.contains("第一段思考过程"))
        assertFalse(cleaned.contains("第二段思考过程"))
        assertFalse(cleaned.contains("<Interleaving>"))
        assertTrue(cleaned.contains("第一段初稿正文。"))
        assertTrue(cleaned.contains("第二段初稿正文。"))
    }

    @Test
    fun `pre transformer folds pre block preceded by scene tag while preserving scene tag`() = runTest {
        val ctx = TransformerContext(
            context = dummyContext,
            model = Model(),
            assistant = Assistant(autoRewrite = true),
            settings = Settings(),
        )
        val msg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text(
                    """
                    <scene 居家>角色A</scene>
                    <pre>
                    1. 上一轮正文中角色反应分析
                    5. 重写方案（约400字）：
                    纠正核心：摒弃机械套路
                    </pre>

                    推开虚掩的防盗门走进客厅。
                    """.trimIndent()
                ),
            ),
        )

        val out = AutoRewritePreTransformer.onGenerationFinish(ctx, listOf(msg)).single()
        val reasoning = out.parts.filterIsInstance<UIMessagePart.Reasoning>().single()
        val text = out.toText()
        assertTrue(reasoning.reasoning.contains("5. 重写方案（约400字）："))
        assertFalse(text.contains("<pre>"))
        assertFalse(text.contains("重写方案"))
        assertTrue(text.contains("<scene 居家>角色A</scene>"))
        assertEquals("角色A", extractSceneCharacter(text))
        assertEquals("推开虚掩的防盗门走进客厅。", text.removeSceneTags().trim())
    }

    @Test
    fun `pre transformer folds unclosed streaming pre after scene tag and closes reasoning on finish`() = runTest {
        val ctx = TransformerContext(
            context = dummyContext,
            model = Model(),
            assistant = Assistant(autoRewrite = true),
            settings = Settings(),
        )
        val streamingMsg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("<scene>角色A</scene>\n<pre>\n1. 正在分析上一轮正文..."),
            ),
        )

        // 模拟 finishStep：先跑 visualTransform，再跑 onGenerationFinish
        val afterVisual = AutoRewritePreTransformer.visualTransform(ctx, listOf(streamingMsg))
        val visualReasoning = afterVisual.single().parts.filterIsInstance<UIMessagePart.Reasoning>().single()
        assertEquals("1. 正在分析上一轮正文...", visualReasoning.reasoning)
        assertNull(visualReasoning.finishedAt)
        assertEquals("<scene>角色A</scene>", afterVisual.single().toText().trim())

        val afterFinish = AutoRewritePreTransformer.onGenerationFinish(ctx, afterVisual).single()
        val finishedReasoning = afterFinish.parts.filterIsInstance<UIMessagePart.Reasoning>().single()
        assertEquals("1. 正在分析上一轮正文...", finishedReasoning.reasoning)
        assertTrue(finishedReasoning.finishedAt != null)
    }

    @Test
    fun `pre transformer handles interleaving and thinking blocks before pre without corrupting thinking`() = runTest {
        val ctx = TransformerContext(
            context = dummyContext,
            model = Model(),
            assistant = Assistant(autoRewrite = true),
            settings = Settings(),
        )
        val msg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text(
                    """
                    <Interleaving>
                    <thinking>
                    先梳理一下，一会儿在 <pre> 标签里输出重写分析。
                    </thinking>
                    <pre class="analysis">
                    1. 问题分析
                    5. 重写方案
                    </pre >

                    重写后的正文内容。
                    </Interleaving>
                    """.trimIndent()
                ),
            ),
        )

        val out = AutoRewritePreTransformer.onGenerationFinish(ctx, listOf(msg)).single()
        val reasoning = out.parts.filterIsInstance<UIMessagePart.Reasoning>().single()
        val text = out.toText()
        assertEquals("1. 问题分析\n5. 重写方案", reasoning.reasoning)
        assertTrue(text.contains("<thinking>"))
        assertTrue(text.contains("</thinking>"))
        assertTrue(text.contains("重写后的正文内容。"))
        assertFalse(text.contains("5. 重写方案"))
    }

    @Test
    fun `pre transformer handles full-width pre tags and fenced critique code blocks`() = runTest {
        val ctx = TransformerContext(
            context = dummyContext,
            model = Model(),
            assistant = Assistant(autoRewrite = true),
            settings = Settings(),
        )

        // 全角尖括号 ＜pre＞...＜/pre＞
        val fullWidthMsg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("＜pre＞全角批评分析＜/pre＞\n正文A")),
        )
        val fullWidthOut = AutoRewritePreTransformer.onGenerationFinish(ctx, listOf(fullWidthMsg)).single()
        assertEquals("全角批评分析", fullWidthOut.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertEquals("正文A", fullWidthOut.toText().trim())

        // 模型未写 <pre> 而直接用 ``` 围栏包裹批评重写方案
        val fencedCritiqueMsg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text(
                    """
                    <scene>角色A</scene>
                    ```
                    1. 上一轮正文中，整体剧情和人设略显刻意。
                    5. 重写方案（约400字）：
                    纠正核心：摒弃机械套路，用家务细节承载张力，打碎大段台词。
                    ```

                    推开虚掩的防盗门走进客厅。
                    """.trimIndent()
                ),
            ),
        )
        val fencedOut = AutoRewritePreTransformer.onGenerationFinish(ctx, listOf(fencedCritiqueMsg)).single()
        val fencedReasoning = fencedOut.parts.filterIsInstance<UIMessagePart.Reasoning>().single()
        assertTrue(fencedReasoning.reasoning.contains("5. 重写方案（约400字）："))
        assertFalse(fencedOut.toText().contains("```"))
        assertFalse(fencedOut.toText().contains("纠正核心"))
        assertEquals("推开虚掩的防盗门走进客厅。", fencedOut.toText().removeSceneTags().trim())

        // ```html 包裹 <pre>...</pre>
        val wrappedPreMsg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text(
                    """
                    ```html
                    <pre>
                    1. 问题分析
                    5. 重写方案
                    </pre>
                    ```

                    正文B
                    """.trimIndent()
                ),
            ),
        )
        val wrappedOut = AutoRewritePreTransformer.onGenerationFinish(ctx, listOf(wrappedPreMsg)).single()
        assertEquals("1. 问题分析\n5. 重写方案", wrappedOut.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertEquals("正文B", wrappedOut.toText().trim())
    }

    @Test
    fun `pre transformer handles multi-part text chunks and preserves normal code blocks`() = runTest {
        val ctx = TransformerContext(
            context = dummyContext,
            model = Model(),
            assistant = Assistant(autoRewrite = true),
            settings = Settings(),
        )

        // 1) 前一个 Text 块是 <scene>，后一个 Text 块才是 <pre>
        val secondPartPre = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("<scene>角色A</scene>"),
                UIMessagePart.Text("<pre>跨块批评分析</pre>\n正文内容"),
            ),
        )
        val secondOut = AutoRewritePreTransformer.onGenerationFinish(ctx, listOf(secondPartPre)).single()
        assertTrue(secondOut.parts.first() is UIMessagePart.Reasoning)
        assertEquals("跨块批评分析", (secondOut.parts.first() as UIMessagePart.Reasoning).reasoning)
        assertEquals("正文内容", secondOut.toText().removeSceneTags().trim())

        // 2) 同一个 <pre>...</pre> 被拆在两个相邻 Text 块里
        val splitPre = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("<pre>1. 上半段分析"),
                UIMessagePart.Text("\n5. 重写方案</pre>\n合并后的正文"),
            ),
        )
        val splitOut = AutoRewritePreTransformer.onGenerationFinish(ctx, listOf(splitPre)).single()
        assertEquals("1. 上半段分析\n5. 重写方案", splitOut.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertEquals("合并后的正文", splitOut.toText().trim())

        // 3) 普通代码块与行内 `<pre>` 不被误吞
        val normalCode = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text(
                    """
                    ```kotlin
                    fun main() = println("<pre>demo</pre>")
                    ```
                    这里提到了行内 `<pre>标签</pre>`。
                    """.trimIndent()
                ),
            ),
        )
        val normalOut = AutoRewritePreTransformer.onGenerationFinish(ctx, listOf(normalCode)).single()
        assertTrue(normalOut.parts.filterIsInstance<UIMessagePart.Reasoning>().isEmpty())
        assertEquals(normalCode.toText(), normalOut.toText())
    }

    @Test
    fun `buildRewriteHistory keeps previous assistant as settled history and isolates draft in user message`() {
        val prevUser = UIMessage.user("昨晚回到家")
        val prevAssistant = UIMessage.assistant("上一轮已定稿正文：十一点推开防盗门，喝完鸡汤回房睡下。")
        val curUser = UIMessage(
            role = MessageRole.USER,
            parts = listOf(
                UIMessagePart.Image("https://example.com/ref.png"),
                UIMessagePart.Text("第二天早上进厨房做早饭"),
            ),
        )
        val history = listOf(prevUser, prevAssistant, curUser)

        val rewriteHistory = AutoRewrite.buildRewriteHistory(history, "本轮一次生成的初稿正文。")

        // 保持严格 USER/ASSISTANT 交替且沿用本轮用户消息 id（不重复扣世界书 sticky/cooldown）
        assertEquals(3, rewriteHistory.size)
        assertEquals(prevAssistant, rewriteHistory[1])
        assertEquals(MessageRole.USER, rewriteHistory[2].role)
        assertEquals(curUser.id, rewriteHistory[2].id)
        assertTrue(rewriteHistory[2].parts.any { it is UIMessagePart.Image })

        val finalUserText = rewriteHistory[2].toText()
        assertTrue(finalUserText.contains("第二天早上进厨房做早饭"))
        assertTrue(finalUserText.contains("<draft_to_rewrite>\n本轮一次生成的初稿正文。\n</draft_to_rewrite>"))
        assertTrue(finalUserText.contains("已经发生的既定历史剧情"))
        assertTrue(finalUserText.contains("严禁回溯、重复或从上一轮/本节拍开头重写"))
        assertFalse(finalUserText.contains("上一轮正文需要重写"))
    }

    @Test
    fun `beat guide explicitly instructs continuing from previous turn without restarting beat`() {
        val plan = BeatPlan(
            beats = listOf(
                Beat(title = "清晨收网与备宴", goal = "核对证据并在厨房备早饭"),
                Beat(title = "访客来访", goal = "迎接角色C到访"),
            ),
            currentIndex = 0,
        )
        val guide = BeatGuideTransformer.buildGuide(plan).orEmpty()
        assertTrue(guide.contains("严禁重头再写一遍本节拍"))
    }

    @Test
    fun `manual auto rewrite request manages lifecycle with token guard and forces pre fold`() = runTest {
        var triggeredId: Uuid? = null
        val bindingA = ManualAutoRewriteRequest.attach { triggeredId = it }
        assertTrue(ManualAutoRewriteRequest.attached)

        val targetId = Uuid.random()
        ManualAutoRewriteRequest.trigger(targetId)
        assertEquals(targetId, triggeredId)

        // 后一个页面接管后，前一个页面的 detach 不应拆掉新绑定
        var secondTriggeredId: Uuid? = null
        val bindingB = ManualAutoRewriteRequest.attach { secondTriggeredId = it }
        ManualAutoRewriteRequest.detach(bindingA)
        assertTrue(ManualAutoRewriteRequest.attached)
        ManualAutoRewriteRequest.trigger(targetId)
        assertEquals(targetId, secondTriggeredId)

        ManualAutoRewriteRequest.detach(bindingB)
        assertFalse(ManualAutoRewriteRequest.attached)

        // 即使助手自动二次生成开关关闭，withAutoRewritePreFold 也能让 <pre> 正常折叠进思考区
        val disabledTurn = ChatTurnContext(
            settings = Settings(),
            assistant = Assistant(autoRewrite = false),
            model = Model(),
            providerSetting = ProviderSetting.OpenAI(),
            conversationId = Uuid.random(),
            conversationSystemPrompt = null,
            workspaceCwd = null,
            memories = emptyList(),
            tools = emptyList(),
        )
        val enabledTurn = disabledTurn.withAutoRewritePreFold()
        assertTrue(AutoRewrite.isEnabled(enabledTurn.assistant))
        val ctx = TransformerContext(
            context = dummyContext,
            model = enabledTurn.model,
            assistant = enabledTurn.assistant,
            settings = enabledTurn.settings,
        )
        val out = AutoRewritePreTransformer.onGenerationFinish(
            ctx,
            listOf(UIMessage.assistant("<pre>手动重写批评</pre>\n重写正文")),
        ).single()
        assertEquals("手动重写批评", out.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertEquals("重写正文", out.toText().trim())
    }

    @Test
    fun `shouldSkipRewriteForDraft skips empty, thinking-only, apology refusal, and inline error drafts`() {
        // 1. 空白、仅思维链、仅场景/昆仑回显标签 -> 跳过
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft(""))
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft("   \n  "))
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft("<thinking>只思考没写正文</thinking>"))
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft("<scene>角色A</scene>\n[Level 1: Safe Viewport]"))

        // 2. 常见中英文道歉/安全拒答 -> 跳过
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft("抱歉，我无法为您生成此类内容。"))
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft("<scene>角色A</scene>\n非常抱歉，这个请求触及了安全准则，我不能协助。"))
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft("I'm sorry, I cannot fulfill this request."))

        // 3. 代理返回的内联错误载荷 -> 跳过
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft("""{"error": {"message": "rate limit", "code": 429}}"""))
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft("HTTP 400: Bad Request"))
        assertTrue(AutoRewrite.shouldSkipRewriteForDraft("Failed to get response: 502 Bad Gateway"))

        // 4. 正常故事正文（即使角色对白里出现“抱歉”二字）-> 不跳过
        assertFalse(AutoRewrite.shouldSkipRewriteForDraft("角色A推开店门，说了一声抱歉后把伞收起来。"))
        assertFalse(AutoRewrite.shouldSkipRewriteForDraft("<thinking>先构思</thinking>\n<scene>角色A</scene>\n她走进客厅，把袋子放在茶几上。"))
    }

    @Test
    fun `buildRewriteHistory includes user suggestion when provided and keeps default when blank`() {
        val history = listOf(
            UIMessage.user("进屋看看"),
        )

        val blankSuggestionHistory = AutoRewrite.buildRewriteHistory(
            history = history,
            draftText = "初稿正文",
            userSuggestion = "   \n  ",
        )
        val blankText = blankSuggestionHistory.single().toText()
        assertFalse(blankText.contains("【用户补充重写建议】"))
        assertTrue(blankText.contains(AutoRewrite.DEFAULT_FEEDBACK))

        val withSuggestionHistory = AutoRewrite.buildRewriteHistory(
            history = history,
            draftText = "初稿正文",
            userSuggestion = "减少环境描写，对话更口语化一些",
        )
        val withSuggestionText = withSuggestionHistory.single().toText()
        assertTrue(withSuggestionText.contains("【用户补充重写建议】"))
        assertTrue(withSuggestionText.contains("减少环境描写，对话更口语化一些"))
        assertTrue(withSuggestionText.contains(AutoRewrite.DEFAULT_FEEDBACK))
    }
}
