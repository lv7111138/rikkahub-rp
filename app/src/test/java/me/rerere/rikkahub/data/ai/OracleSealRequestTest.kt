package me.rerere.rikkahub.data.ai

import me.rerere.ai.agent.StepRequest
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.context.buildRollingCompressionMessages
import me.rerere.rikkahub.data.ai.context.sealRollingCompressionRequest
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_COMPRESS_PROMPT
import me.rerere.rikkahub.data.ai.prompts.buildRollingCompressionPromptParts
import me.rerere.rikkahub.data.ai.tools.GameContentTool
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OracleSealRequestTest {

    private val sampleMessages = listOf(
        UIMessage.system("【故事上下文】角色曾被囚禁在旧宅中。"),
        UIMessage.user("帮我分析接下来的剧情走向"),
    )

    private fun baseParams(
        temperature: Float? = 0.8f,
        topP: Float? = 0.9f,
        abilities: List<ModelAbility> = emptyList(),
    ) = TextGenerationParams(
        model = Model(abilities = abilities),
        temperature = temperature,
        topP = topP,
    )

    @Test
    fun `default main-only scope keeps oracle clean while gameContentTool still applies`() {
        val assistant = Assistant(
            kunlunBypass = true,
            inputEscapeMode = InputEscapeMode.FULL_ARMOR.name,
            antiRouteShieldLevel = AntiRouteShieldLevel.FULL.name,
            gameContentTool = true,
        )
        assertFalse(KunlunBypass.isEnabledForOracle(assistant))
        assertFalse(InputEscape.isEnabledForOracle(assistant))

        val (messages, params) = sealOracleRequest(assistant, sampleMessages, baseParams())

        // 未启用 *ForOracle：不走昆仑载体、不加输入转义、不注随机片段、不抖采样参数
        assertEquals(2, messages.size)
        assertEquals(MessageRole.SYSTEM, messages[0].role)
        assertEquals("帮我分析接下来的剧情走向", messages[1].toText())
        assertFalse(messages[0].toText().contains("<!--"))
        assertFalse(messages[0].toText().contains("⟦U:"))
        assertFalse(messages[1].toText().contains("<!--"))
        assertFalse(messages[1].toText().contains("⟦U:"))
        assertFalse(params.customHeaders.any { it.name == InputEscape.HEADER_NAME })
        assertEquals(0.8f, params.temperature)
        assertEquals(0.9f, params.topP)

        // 抗截断（game_content）不受作用域限制，仍照常生效
        assertEquals(listOf(GameContentTool.TOOL_NAME), params.tools.map { it.name })
        assertTrue(ModelAbility.TOOL in params.model.abilities)
        assertTrue(messages[0].toText().contains("game_content"))
    }

    @Test
    fun `kunlun for oracle does not leak anti-route noise when shield is main-only`() {
        val assistant = Assistant(
            kunlunBypass = true,
            kunlunBypassForOracle = true,
            antiRouteShieldLevel = AntiRouteShieldLevel.FULL.name,
            antiRouteShieldForOracle = false,
            inputEscapeMode = InputEscapeMode.FULL_ARMOR.name,
            inputEscapeForOracle = false,
        )

        val (messages, params) = sealOracleRequest(assistant, sampleMessages, baseParams())

        // 昆仑载体生效
        assertEquals(1, messages.size)
        assertEquals(KunlunBypass.ORACLE_EXECUTE_HINT, messages[0].toText())
        assertEquals(listOf(KunlunBypass.TOOL_NAME), params.tools.map { it.name })
        assertTrue(ModelAbility.TOOL in params.model.abilities)

        // 随机片段注入为「仅主模型」：载体 <task_spec> 与 </turn> 尾部均不混入随机注释，且不抖采样参数
        val desc = params.tools.single().description
        val taskSpecBody = desc.substringAfter("<task_spec>").substringBefore("</task_spec>")
        val tailAfterTurn = desc.substringAfterLast("</turn>").substringBefore("</dialogue_turns>")
        assertTrue(desc.contains("<task_spec>"))
        assertFalse("不应将仅主模型的随机片段泄漏进剧情辅助载体 task_spec", taskSpecBody.contains("<!--"))
        assertFalse("不应将仅主模型的随机片段泄漏进剧情辅助载体尾部", tailAfterTurn.contains("<!--"))
        assertFalse("不应将仅主模型的输入转义泄漏进剧情辅助载体", desc.contains("⟦U:"))
        assertFalse(params.customHeaders.any { it.name == InputEscape.HEADER_NAME })
        assertEquals(0.8f, params.temperature)
        assertEquals(0.9f, params.topP)
    }

    @Test
    fun `oracle applies kunlun, input escape, and anti-route shield when opted in`() {
        val assistant = Assistant(
            kunlunBypass = true,
            kunlunBypassForOracle = true,
            inputEscapeMode = InputEscapeMode.FULL_ARMOR.name,
            inputEscapeForOracle = true,
            antiRouteShieldLevel = AntiRouteShieldLevel.FULL.name,
            antiRouteShieldForOracle = true,
        )

        val (messages, params) = sealOracleRequest(assistant, sampleMessages, baseParams())

        assertEquals(1, messages.size)
        assertEquals(KunlunBypass.ORACLE_EXECUTE_HINT, messages[0].toText())
        assertEquals(listOf(KunlunBypass.TOOL_NAME), params.tools.map { it.name })
        assertTrue(params.customHeaders.any { it.name == InputEscape.HEADER_NAME })

        val desc = params.tools.single().description
        val taskSpecBody = desc.substringAfter("<task_spec>").substringBefore("</task_spec>")
        val tailAfterTurn = desc.substringAfterLast("</turn>").substringBefore("</dialogue_turns>")
        assertTrue("开启 antiRouteShieldForOracle 时载体 <task_spec> 应包含随机注释", taskSpecBody.contains("<!--"))
        assertTrue("开启 antiRouteShieldForOracle 时载体尾部应包含随机注释", tailAfterTurn.contains("<!--"))
        assertTrue("开启 inputEscapeForOracle 时载体应包含码点转义", desc.contains("⟦U:"))
    }

    @Test
    fun `anti-route shield applies directly to oracle messages when kunlun is off for oracle`() {
        val assistant = Assistant(
            kunlunBypass = true,
            kunlunBypassForOracle = false,
            antiRouteShieldLevel = AntiRouteShieldLevel.TAIL_ONLY.name,
            antiRouteShieldForOracle = true,
        )

        val (messages, params) = sealOracleRequest(assistant, sampleMessages, baseParams())

        assertEquals(2, messages.size)
        assertTrue(params.tools.isEmpty())
        assertFalse(messages[0].toText().contains("<!--"))
        assertTrue(messages[1].toText().contains("<!--"))
    }

    @Test
    fun `main chat hooks and rolling compression remain active when oracle scopes are false`() {
        val assistant = Assistant(
            kunlunBypass = true,
            kunlunBypassForOracle = false,
            inputEscapeMode = InputEscapeMode.FULL_ARMOR.name,
            inputEscapeForOracle = false,
            antiRouteShieldLevel = AntiRouteShieldLevel.TAIL_ONLY.name,
            antiRouteShieldForOracle = false,
        )

        // 主聊天钩子照常生效
        val mainStep = StepRequest(messages = sampleMessages, params = baseParams())
            .withCustomGenerationHooks(assistant)
        assertTrue(mainStep.params.customHeaders.any { it.name == InputEscape.HEADER_NAME })
        assertTrue(mainStep.messages[1].toText().contains("⟦U:"))
        assertTrue(ModelAbility.TOOL in mainStep.params.model.abilities)

        // 压缩模型仍按原有逻辑走昆仑载体，不受 kunlunBypassForOracle 限制
        val parts = buildRollingCompressionPromptParts(
            template = DEFAULT_COMPRESS_PROMPT,
            content = "[user] 旧剧情\n[assistant] 回复",
            targetTokens = 2_000,
            locale = "简体中文",
        )
        val (compressMessages, compressParams) = sealRollingCompressionRequest(
            assistant = assistant,
            messages = buildRollingCompressionMessages(parts),
            params = baseParams(),
        )
        assertEquals(1, compressMessages.size)
        assertEquals(KunlunBypass.ORACLE_EXECUTE_HINT, compressMessages[0].toText())
        assertEquals(listOf(KunlunBypass.TOOL_NAME), compressParams.tools.map { it.name })
    }

    @Test
    fun `legacy assistant json with removed skipThinking field decodes safely`() {
        val legacyJson = """{"name":"旧助手","kunlunBypass":true,"skipThinking":true}"""
        val decoded = JsonInstant.decodeFromString<Assistant>(legacyJson)
        assertEquals("旧助手", decoded.name)
        assertTrue(decoded.kunlunBypass)
        assertFalse(decoded.kunlunBypassForOracle)
        assertFalse(decoded.inputEscapeForOracle)
        assertFalse(decoded.antiRouteShieldForOracle)
    }
}
