package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

/**
 * 文本块合并（本项目新增）。
 *
 * ## 为什么需要
 * 一条助手消息的正文经常被拆成好几个 `Text` part：供应商按 part 流式返回、`<options>` 块
 * 从中间被摘掉、思考标签把正文切成两半……每一块在气泡里都会变成一张卡片，
 * 于是就出现「正文断了」+「单独一个句号」+「</thinking>」这种碎片。
 *
 * 更要紧的是**正则**：`replaceRegexes` 是逐块跑的。标签对一旦跨块，
 * `<thinking>…</thinking>` 这类规则匹配不到；而写成「删掉 `</thinking>` 之后所有内容」的规则，
 * 就会把正文一起删掉——用户看到的就是正文被打断。
 *
 * 所以：进正则之前先把相邻文本块并成一块，正则在完整正文上跑。
 */
internal fun List<UIMessage>.mergeAdjacentTextParts(): List<UIMessage> = map { message ->
    if (message.parts.count { it is UIMessagePart.Text } <= 1) return@map message
    message.copy(parts = message.parts.mergeAdjacentText())
}

internal fun List<UIMessagePart>.mergeAdjacentText(): List<UIMessagePart> {
    val merged = mutableListOf<UIMessagePart>()
    for (part in this) {
        val lastIndex = merged.lastIndex
        val previous = merged.getOrNull(lastIndex)
        if (part is UIMessagePart.Text && previous is UIMessagePart.Text) {
            val joined = buildString {
                append(previous.text)
                if (previous.text.isNotBlank() && part.text.isNotBlank()) append('\n')
                append(part.text)
            }
            merged[lastIndex] = previous.copy(text = joined)
        } else {
            merged.add(part)
        }
    }
    return merged
}
