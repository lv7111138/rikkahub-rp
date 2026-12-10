package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.ThreeStageThinking

/**
 * 三段式思考输出清理转换器（本项目）。
 *
 * 开启 [ThreeStageThinking.isEnabled] 后，在流式展示（[visualTransform]）、
 * 步骤落库（[transform]）与生成收尾（[onGenerationFinish]）剥离 `<thinking>...</thinking>`
 * 思考过程及 `<Interleaving>` / `</Interleaving>` 外层标签，只保留干净的三段正文。
 *
 * 位置要求：排在 [AutoRewritePreTransformer] 之后，保证二次生成批评块先利用外层标签跳过前置思考后再由本转换器清理。
 */
object ThreeStageThinkingOutputTransformer : OutputMessageTransformer {

    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = stripIfEnabled(ctx, messages)

    override suspend fun visualTransform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = stripIfEnabled(ctx, messages)

    override suspend fun onGenerationFinish(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = stripIfEnabled(ctx, messages)

    private fun stripIfEnabled(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        if (!ThreeStageThinking.isEnabled(ctx.assistant)) return messages
        return messages.map(::stripMessage)
    }

    internal fun stripMessage(message: UIMessage): UIMessage {
        if (message.role != MessageRole.ASSISTANT) return message
        if (message.parts.none { it is UIMessagePart.Text }) return message

        val mergedParts = if (message.parts.count { it is UIMessagePart.Text } > 1) {
            message.parts.mergeAdjacentText()
        } else {
            message.parts
        }
        var changed = mergedParts !== message.parts && mergedParts.size != message.parts.size
        val rebuilt = ArrayList<UIMessagePart>(mergedParts.size)
        for (part in mergedParts) {
            if (part !is UIMessagePart.Text) {
                rebuilt.add(part)
                continue
            }
            val cleaned = ThreeStageThinking.stripOutput(part.text)
            if (cleaned != part.text) {
                changed = true
            }
            if (cleaned.isNotEmpty()) {
                rebuilt.add(if (cleaned == part.text) part else part.copy(text = cleaned))
            } else if (part.text.isNotEmpty()) {
                changed = true
            }
        }
        return if (changed) message.copy(parts = rebuilt) else message
    }
}
