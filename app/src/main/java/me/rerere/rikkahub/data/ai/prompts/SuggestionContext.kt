package me.rerere.rikkahub.data.ai.prompts

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

/**
 * 给「聊天建议」准备上下文。
 *
 * 原先只塞最近 8 条消息的原文，角色扮演里这几乎必然缺前情：模型看不到之前发生了什么，
 * 只能顺着最后一句接话，建议自然没意义。这里改成：
 *
 * 1. 先给场景抬头（角色名 / 玩家名），让模型知道谁是谁；
 * 2. 再给**滚动压缩摘要**（如果这个对话压缩过），补上早于窗口的剧情；
 * 3. 最后按字符预算从新到旧铺满最近对话，最新一条永远保留。
 *
 * 只读，不写回会话。
 */
internal object SuggestionContext {

    /** 默认预算：够放下十几轮典型 RP 对话，又不至于让快速模型读太久。 */
    const val DEFAULT_BUDGET_CHARS = 12_000

    /** 单条消息最多带多少字符：超长楼层只留开头与结尾，避免一条吃掉整个预算。 */
    private const val PER_MESSAGE_CHARS = 2_400

    fun build(
        messages: List<UIMessage>,
        summary: String? = null,
        assistantName: String? = null,
        userName: String? = null,
        budgetChars: Int = DEFAULT_BUDGET_CHARS,
    ): String {
        val usable = messages.filter { message ->
            (message.role == MessageRole.USER || message.role == MessageRole.ASSISTANT) &&
                message.parts.any { it is UIMessagePart.Text && it.text.isNotBlank() }
        }
        if (usable.isEmpty()) return summary.orEmpty().trim()

        val header = buildString {
            val char = assistantName?.trim().orEmpty()
            val user = userName?.trim().orEmpty()
            if (char.isNotEmpty() || user.isNotEmpty()) {
                append("【场景】")
                if (char.isNotEmpty()) append("角色：").append(char)
                if (char.isNotEmpty() && user.isNotEmpty()) append("　")
                if (user.isNotEmpty()) append("玩家：").append(user)
                append('\n')
            }
        }

        val summaryBlock = summary?.trim().orEmpty().let { text ->
            if (text.isEmpty()) "" else "【前情摘要】\n$text\n\n【最近对话】\n"
        }

        val headerBlock = if (header.isEmpty()) "" else "$header\n"
        val overhead = headerBlock.length + summaryBlock.length

        // 从最新一条往前铺，整条装不下就截断这一条并停止
        val lines = ArrayDeque<String>()
        var used = overhead

        for (message in usable.asReversed()) {
            val speaker = when (message.role) {
                MessageRole.USER -> userName?.trim().takeUnless { it.isNullOrEmpty() } ?: "玩家"
                MessageRole.ASSISTANT -> assistantName?.trim().takeUnless { it.isNullOrEmpty() } ?: "角色"
                else -> continue
            }
            val text = message.parts
                .filterIsInstance<UIMessagePart.Text>()
                .joinToString("\n") { it.text }
                .trim()
            if (text.isEmpty()) continue

            val clipped = if (text.length > PER_MESSAGE_CHARS) {
                text.take(PER_MESSAGE_CHARS / 2) + "\n…\n" + text.takeLast(PER_MESSAGE_CHARS / 2)
            } else {
                text
            }
            val line = "$speaker：$clipped"
            val cost = line.length + 1
            if (used + cost > budgetChars) {
                // 最新一条无论如何都要留下：模型没有最后一句就无从接话
                if (lines.isEmpty()) {
                    lines.addFirst(line.take(budgetChars.coerceAtLeast(cost)))
                    used += budgetChars.coerceAtLeast(cost)
                }
                break
            }
            lines.addFirst(line)
            used += cost
        }

        return buildString {
            append(headerBlock)
            append(summaryBlock)
            append(lines.joinToString("\n"))
        }.trim()
    }
}
