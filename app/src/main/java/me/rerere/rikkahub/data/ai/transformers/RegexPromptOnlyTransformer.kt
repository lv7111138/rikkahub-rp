package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.ui.UIMessage

/**
 * 「只改发送给模型的文本」这一层（酒馆 `promptOnly` 语义）。
 *
 * 只在**请求组装**时对消息副本做替换，不写回会话：显示与存档都是原文。
 * 与 [RegexOutputTransformer] 的分工见 `RegexOutputTransformer.kt` 顶部那张三态表。
 *
 * 为什么放在输入链而不是落库链：请求是每次生成临时拼的，改坏了下一轮自然还原；
 * 存档是一次性的，一旦把 `promptOnly` 的脚本写进正文，关掉开关也回滚不了。
 *
 * 只作用于助手消息（`AssistantAffectScope.ASSISTANT`）。用户消息上的 `promptOnly` 规则
 * 在写入会话之前就已经按提示词层应用过（`ChatService` 的 `replaceUserRegexes`），
 * 这里再跑一遍会重复替换。
 */
object RegexPromptOnlyTransformer : InputMessageTransformer {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = messages.replaceRegexesForLayer(
        assistant = ctx.assistant,
        regexes = ctx.assistant.regexes.promptLayerRegexes(),
        conversationId = ctx.conversationId,
    )
}
