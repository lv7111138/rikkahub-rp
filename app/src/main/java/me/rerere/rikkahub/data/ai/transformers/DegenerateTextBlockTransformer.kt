package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

/**
 * 丢掉「只剩标点/空白」的文本块（本项目新增）。
 *
 * 现象：一条回复下面多出一张只有 `。` 或只有一个空行的卡片。
 * 这是模型把正文拆成多个文本块时留下的尾巴，没有任何信息量。
 *
 * **不动任何标签。** `<thinking>` / `<Interleaving>` 这类标签是用户自己往提示词里加的，
 * 由用户自己的正则去处理；这里擅自清掉会直接破坏「剥离被标签包裹的内容」这类正则
 * （标签没了，正则只能剥到一对标签、内容反而留在正文里）。
 *
 * 位置：输出链里排在用户正则**之后**，只做收尾。
 */
object DegenerateTextBlockTransformer : OutputMessageTransformer {

    /**
     * 一个字母/数字都没有的文本块：`。`、`…`、`...` 这类，单独成块没有意义。
     *
     * 判据是「没有字」，不是「只有标点」——`</thinking>` 这种只有符号和字母的块**不算**空块：
     * 标签本身是用户往提示词里加的东西，是否保留由用户的正则决定，这里不能替他删。
     */
    private val hasLetterOrDigit = Regex("""[\p{L}\p{N}]""")

    internal fun isDegenerate(text: String): Boolean =
        text.isBlank() || !hasLetterOrDigit.containsMatchIn(text)

    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = messages.map { message ->
        if (message.parts.none { it is UIMessagePart.Text }) return@map message
        message.copy(parts = mergeAdjacentText(message.parts).filterNot { part ->
            part is UIMessagePart.Text && isDegenerate(part.text)
        })
    }

    /**
     * 把相邻的文本块合成一块。
     *
     * 正文被拆成多块的原因不止一种：供应商按 part 流式返回、`<options>` 块从中间被摘掉、
     * 思考标签把正文切成两半……每一块在气泡里都会变成一张卡片，于是就看到
     * 「正文断了」+「单独一个句号」+「</thinking>」这种碎片。合成一块之后，
     * 用户只看到一段连续正文，标签是否保留仍由他自己的正则决定。
     */
    internal fun mergeAdjacentText(parts: List<UIMessagePart>): List<UIMessagePart> {
        val merged = mutableListOf<UIMessagePart>()
        for (part in parts) {
            val lastIndex = merged.lastIndex
            val previous = merged.getOrNull(lastIndex)
            if (part is UIMessagePart.Text && previous is UIMessagePart.Text) {
                val joined = buildString {
                    append(previous.text)
                    if (previous.text.isNotBlank() && part.text.isNotBlank()) append("\n")
                    append(part.text)
                }
                merged[lastIndex] = previous.copy(text = joined)
            } else {
                merged.add(part)
            }
        }
        return merged
    }
}
