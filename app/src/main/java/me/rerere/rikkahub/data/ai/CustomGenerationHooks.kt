package me.rerere.rikkahub.data.ai

import android.content.Context
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.provider.ModelAbility
import me.rerere.rikkahub.data.ai.tools.GameContentTool
import me.rerere.rikkahub.data.ai.transformers.BeatGuideTransformer
import me.rerere.rikkahub.data.ai.transformers.InlineOptionsInstructionTransformer
import me.rerere.rikkahub.data.ai.transformers.TransformerContext
import me.rerere.rikkahub.data.model.Assistant
import kotlin.uuid.Uuid

/**
 * 本项目移植件（越狱/反审查类）的**单点接线**。
 *
 * 目标：上游文件每次只多"接一行"，具体逻辑全部住在各自的移植文件里。
 *
 * - [withCustomGenerationHooks]：`ChatRequestFactory.buildStep` 的返回值上挂一次，
 *   在滚动压缩、输入变换、召回追加之后，按顺序执行：
 *   输入转义消息改写 → 昆仑破限载体包装（保留 SYSTEM 与摘要，搬走其余对话）→
 *   昆仑外层行动选项指令 → 反路由护盾 → 输入转义线层标记头 → TOOL 能力位补丁。
 */

/** 兼容纯单元测试的轻量同步入口（不涉及载体包装与上下文依赖）。 */
internal fun StepRequest.withCustomGenerationHooks(
    assistant: Assistant,
    @Suppress("UNUSED_PARAMETER") context: Context? = null,
): StepRequest =
    withAntiRouteShield(assistant)
        .withInputEscapeMessages(assistant)
        .withInputEscapeWireHeader(assistant)
        .withCarrierToolAbility(assistant)

/** 完整步级钩子入口（供 `ChatRequestFactory.buildStep` 调用）。 */
internal suspend fun StepRequest.withCustomGenerationHooks(
    turn: ChatTurnContext,
    context: Context,
    applyToolCarrier: Boolean = true,
    baseSystemMessageId: Uuid? = null,
    preserveFirstSystemFallback: Boolean = true,
): StepRequest {
    val assistant = turn.assistant
    val kunlunEnabled = applyToolCarrier && KunlunBypass.isEnabled(assistant)
    var step = withInputEscapeMessages(assistant)
    if (kunlunEnabled) {
        val beatGuide = BeatPlanRegistry.get(turn.conversationId.toString())
            ?.takeUnless { it.isFinished }
            ?.let(BeatGuideTransformer::buildGuide)
        step = KunlunBypass.wrapStepIfEnabled(
            step = step,
            assistant = assistant,
            extraGuidance = beatGuide,
            baseSystemMessageId = baseSystemMessageId,
            preserveFirstSystemFallback = preserveFirstSystemFallback,
        )
        // 行动选项留在外层「继续。」消息末尾注入，避免被当成工作区原文封进载体
        val optionsCtx = TransformerContext(
            context = context,
            model = turn.model,
            assistant = assistant,
            settings = turn.settings,
            conversationId = turn.conversationId.toString(),
            kunlunCarrierApplied = true,
        )
        step = step.copy(
            messages = InlineOptionsInstructionTransformer.transform(optionsCtx, step.messages),
        )
    }
    return step
        .withAntiRouteShield(assistant)
        .withInputEscapeWireHeader(assistant)
        .withCarrierToolAbility(assistant)
}

/** 反路由护盾：按助手档位改写本步消息与采样参数；开启昆仑载体时消息噪声明落载荷内部，此处仅抖动采样参数。 */
private fun StepRequest.withAntiRouteShield(assistant: Assistant): StepRequest {
    // 空串 = 关；非空但认不出的档位回落 TAIL_ONLY（见 AntiRouteShieldLevel.parseEnabled）
    val level = AntiRouteShieldLevel.parseEnabled(assistant.antiRouteShieldLevel) ?: return this
    val jitterSampling = level == AntiRouteShieldLevel.FULL
    val nextMessages = if (KunlunBypass.isEnabled(assistant)) {
        messages
    } else {
        AntiRouteShield.apply(messages, level = level)
    }
    return copy(
        messages = nextMessages,
        params = if (jitterSampling) {
            params.copy(
                temperature = AntiRouteShield.jitterTemperature(params.temperature),
                topP = AntiRouteShield.jitterTopP(params.topP),
            )
        } else {
            params
        },
    )
}

/** 输入转义（消息级）：在载体包装前完成码点转义，确保载荷内部也受保护。 */
private fun StepRequest.withInputEscapeMessages(
    assistant: Assistant,
): StepRequest {
    if (!InputEscape.isEnabled(assistant)) return this
    return copy(
        messages = InputEscape.applyToMessages(messages, assistant, isOracle = false),
    )
}

/** 输入转义（HTTP 线层标记头）。 */
private fun StepRequest.withInputEscapeWireHeader(assistant: Assistant): StepRequest {
    if (!InputEscape.isEnabled(assistant)) return this
    return copy(
        params = InputEscape.applyWireHeader(params, assistant),
    )
}

/**
 * 模型没有声明 TOOL 能力时，上游会连 `tools` 一起丢掉，载体与抗截断都会失效
 * （表现就是"开了没效果"、继续流式输出纯文本）。开启昆仑载体或抗截断时，
 * 只在本次请求内补上 TOOL 能力位：`copy` 不动 id / provider，provider 分发照旧。
 */
private fun StepRequest.withCarrierToolAbility(assistant: Assistant): StepRequest {
    if (!KunlunBypass.isEnabled(assistant) && !GameContentTool.isEnabled(assistant)) return this
    if (ModelAbility.TOOL in params.model.abilities) return this
    return copy(
        params = params.copy(
            model = params.model.copy(abilities = params.model.abilities + ModelAbility.TOOL)
        )
    )
}
