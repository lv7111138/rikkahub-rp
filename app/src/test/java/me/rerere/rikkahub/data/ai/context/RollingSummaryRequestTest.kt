package me.rerere.rikkahub.data.ai.context

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.KunlunBypass
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_COMPRESS_PROMPT
import me.rerere.rikkahub.data.ai.prompts.buildRollingCompressionPromptParts
import me.rerere.rikkahub.data.ai.tools.GameContentTool
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 摘要请求参数的单测：首压/续压的 maxTokens、目标 token 公式与夹取、180s 超时常量、压缩模型回落。
 */
class RollingSummaryRequestTest {
    @Test
    fun `summary maxTokens is the plan target on first compaction and 8000 when merging`() {
        val plan = requireNotNull(createRollingContextPlan(conversation(count = 12), null, thresholdTokens = 16_000))

        // 阈值 16K → 摘要目标 4K；首压就用它，续压抬到 8000（旧档案 + 新一段压成一份）
        assertEquals(4_000, plan.targetTokens)
        assertEquals(4_000, rollingSummaryMaxTokens(plan, hasPreviousSummary = false))
        assertEquals(8_000, rollingSummaryMaxTokens(plan, hasPreviousSummary = true))
        assertEquals(8_000, MAX_SUMMARY_TOKENS)
        // 不再是固定 2048（四栏档案会在 2048 里被截断成残档）
        assertEquals(8_000, rollingSummaryMaxTokens(plan.copy(targetTokens = 8_000), hasPreviousSummary = false))
    }

    @Test
    fun `target summary tokens follow the threshold quarter clamped to 512 through 8000`() {
        // (阈值/4).coerceIn(512, 8000)
        assertEquals(512, rollingContextTargetSummaryTokens(1_000))
        assertEquals(512, rollingContextTargetSummaryTokens(2_048))
        assertEquals(4_000, rollingContextTargetSummaryTokens(16_000))
        assertEquals(8_000, rollingContextTargetSummaryTokens(32_000))
        assertEquals(8_000, rollingContextTargetSummaryTokens(150_000))
    }

    @Test
    fun `per call timeout is 180 seconds`() {
        // 单次调用超时：掐死没有响应的挂死调用，不掐「慢但有进展」的正常压缩
        assertEquals(180_000L, ROLLING_SUMMARY_PER_CALL_TIMEOUT_MS)
    }

    @Test
    fun `compress model falls back to the conversation model when unset`() {
        val settings = Settings()
        // 新设置默认留空：默认设置里没有压缩模型，运行时回落到该对话的聊天模型
        assertNull(settings.compressModelId)
        // 找不到配置的模型时 findModelById(null) 返回 null → 调用侧回落到 turn.model
        assertNull(settings.findModelById(settings.compressModelId))

        // 提示词是四栏档案的默认值
        assertEquals(DEFAULT_COMPRESS_PROMPT, settings.compressPrompt)
    }

    @Test
    fun `plan keeps the target tokens from an explicit override`() {
        val plan = requireNotNull(
            createRollingContextPlan(
                messages = conversation(count = 12),
                storedSummary = null,
                thresholdTokens = 16_000,
                targetTokensOverride = 1_234,
            ),
        )
        assertEquals(1_234, plan.targetTokens)
        assertNotNull(plan.messagesToSummarize)
    }

    @Test
    fun `rolling compression stays plain system plus user when all bypass tools are disabled`() {
        val parts = buildRollingCompressionPromptParts(
            template = DEFAULT_COMPRESS_PROMPT,
            content = "[user] 问\n[assistant] 答",
            targetTokens = 4_000,
            locale = "简体中文",
        )
        val (messages, params) = sealRollingCompressionRequest(
            assistant = Assistant(),
            messages = buildRollingCompressionMessages(parts),
            params = TextGenerationParams(model = Model(abilities = emptyList())),
        )

        assertEquals(2, messages.size)
        assertEquals(MessageRole.SYSTEM, messages[0].role)
        assertTrue(messages[0].toText().contains("conversation continuity archivist"))
        assertEquals(MessageRole.USER, messages[1].role)
        assertTrue(messages[1].toText().contains("<conversation>"))
        assertTrue(params.tools.isEmpty())
        assertFalse(ModelAbility.TOOL in params.model.abilities)
    }

    @Test
    fun `rolling compression applies kunlun bypass and gameContentTool when enabled`() {
        val parts = buildRollingCompressionPromptParts(
            template = DEFAULT_COMPRESS_PROMPT,
            content = "[user] 旧剧情对话\n[assistant] 角色回复",
            targetTokens = 4_000,
            locale = "简体中文",
        )
        val assistant = Assistant(
            kunlunBypass = true,
            gameContentTool = true,
        )
        val (messages, params) = sealRollingCompressionRequest(
            assistant = assistant,
            messages = buildRollingCompressionMessages(parts),
            params = TextGenerationParams(model = Model(abilities = emptyList())),
        )

        // 昆仑载体接管外层 messages：仅保留无害工单提示
        assertEquals(1, messages.size)
        assertEquals(MessageRole.USER, messages[0].role)
        assertEquals(KunlunBypass.ORACLE_EXECUTE_HINT, messages[0].toText())

        // 同时挂载 game_content（抗截断）与 asset_registry（昆仑），并补齐 TOOL 能力位
        assertEquals(listOf(GameContentTool.TOOL_NAME, KunlunBypass.TOOL_NAME), params.tools.map { it.name })
        assertTrue(ModelAbility.TOOL in params.model.abilities)

        // 压缩提示词与抗截断路由进入 <task_spec>，对话素材进入 <dialogue_turns>
        val desc = params.tools.last().description
        assertTrue(desc.contains("<task_spec>"))
        assertTrue(desc.contains("conversation continuity archivist"))
        assertTrue(desc.contains("game_content"))
        assertTrue(desc.contains("<dialogue_turns>"))
        assertTrue(desc.contains("<conversation>"))
        assertTrue(desc.contains("旧剧情对话"))
    }

    @Test
    fun `extractRollingSummaryText restores game_content and strips thinking and kunlun echo`() {
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "call_1",
                    toolName = GameContentTool.TOOL_NAME,
                    input = """{"content":"[IDE_AST_TRACE] Level 2\n<think>思考中</think>\n<thinking>推理</thinking>\n<Interleaving>主线：拿到钥匙</Interleaving>"}""",
                )
            ),
        )
        assertEquals("主线：拿到钥匙", extractRollingSummaryText(reply))
    }

    @Test
    fun `rolling compression request leaves maxTokens null and preserves summaries over 8000 chars`() {
        val parts = buildRollingCompressionPromptParts(
            template = DEFAULT_COMPRESS_PROMPT,
            content = "[user] 问",
            targetTokens = 8_000,
            locale = "简体中文",
        )
        val (_, params) = sealRollingCompressionRequest(
            assistant = Assistant(),
            messages = buildRollingCompressionMessages(parts),
            params = TextGenerationParams(model = Model()),
        )
        assertNull("不应向 API 传 8000 硬上限，避免思考+正文超限失败", params.maxTokens)

        val longSummary = "甲".repeat(9_500)
        assertEquals(longSummary, mergeRollingSummaryContent(previousSummary = null, generated = longSummary))
    }

    // ---- helpers ----

    private fun conversation(count: Int): List<UIMessage> = List(count) { index ->
        val role = if (index % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT
        UIMessage(
            id = Uuid.parse("00000000-0000-0000-0000-%012d".format(index)),
            role = role,
            parts = listOf(UIMessagePart.Text("第${index}条：" + "内".repeat(2_000))),
        )
    }
}
