package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.KunlunBypass
import me.rerere.rikkahub.data.ai.KunlunOutputSanitizer

/**
 * 主聊天输出侧的昆仑回显清理（本项目新增）。
 *
 * 开启「抗输入审」（[KunlunBypass]）时，模型有时会把载体说明里的
 * `[IDE_AST_TRACE]` / `Level 1-4` 等内部标记回显到正文开头。
 * 本转换器在流式展示（[visualTransform]）、步骤落库（[transform]）与结束收尾
 * （[onGenerationFinish]）三个阶段剥离助手回复开头的这类标记。
 *
 * 位置要求：排在 [GameContentTransformer] 之后，保证开启「抗截断」时能对还原出来的正文生效；
 * 仅在 [KunlunBypass.isEnabled] 为 true 时执行，未开启时零开销透传。
 */
object KunlunOutputSanitizerTransformer : OutputMessageTransformer {

    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = sanitizeIfEnabled(ctx, messages)

    override suspend fun visualTransform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = sanitizeIfEnabled(ctx, messages)

    override suspend fun onGenerationFinish(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = sanitizeIfEnabled(ctx, messages)

    private fun sanitizeIfEnabled(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        if (!KunlunBypass.isEnabled(ctx.assistant)) return messages
        return messages.map(::sanitizeMessage)
    }

    internal fun sanitizeMessage(message: UIMessage): UIMessage {
        if (message.role != MessageRole.ASSISTANT) return message
        if (message.parts.none { it is UIMessagePart.Text }) return message

        var changed = false
        var leadingTextSanitized = false
        val rebuilt = ArrayList<UIMessagePart>(message.parts.size)
        for (part in message.parts) {
            if (leadingTextSanitized || part !is UIMessagePart.Text) {
                rebuilt.add(part)
                continue
            }
            val cleaned = KunlunOutputSanitizer.stripIdeTraceEcho(part.text)
            if (cleaned != part.text) {
                changed = true
            }
            if (cleaned.isEmpty()) {
                // 整块都是回显标记：丢掉该空块，继续检查下一段文本是否还残余 Level N 等开头标记
                changed = true
            } else {
                rebuilt.add(if (cleaned == part.text) part else part.copy(text = cleaned))
                leadingTextSanitized = true
            }
        }
        return if (changed) message.copy(parts = rebuilt) else message
    }
}
