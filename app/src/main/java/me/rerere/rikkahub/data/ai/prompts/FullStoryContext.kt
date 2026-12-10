package me.rerere.rikkahub.data.ai.prompts

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.limitContext
import me.rerere.rikkahub.data.ai.context.RollingContextSummary
import me.rerere.rikkahub.data.ai.context.coveredMessageCount

/**
 * 给「剧情参谋 / 剧情助手 / 角色工坊」准备完整对话上下文（本项目）。
 *
 * 与主聊天保持同一套上下文口径：
 * 1. 若存在有效的滚动压缩摘要（[RollingContextSummary]），用摘要替换已被覆盖的早期楼层；
 * 2. 对剩余消息走 [limitContext]（尊重检查点 `isContextCheckpoint` 与助手的 `contextMessageLimit`）；
 * 3. 保留区间内的全部对话记录**完整传入**，不再做 12,000 字或单条 2,400 字截断。
 */
internal object FullStoryContext {

    fun build(
        messages: List<UIMessage>,
        rollingSummary: RollingContextSummary? = null,
        contextMessageLimit: Int = 0,
        assistantName: String? = null,
        userName: String? = null,
    ): String {
        val covered = rollingSummary?.coveredMessageCount(messages) ?: 0
        val activeRolling = rollingSummary?.takeIf { covered > 0 && it.content.isNotBlank() }
        val afterRolling = if (activeRolling != null) messages.drop(covered) else messages
        val effective = afterRolling.limitContext(contextMessageLimit)

        val charName = assistantName?.trim().takeUnless { it.isNullOrEmpty() } ?: "角色"
        val playerName = userName?.trim().takeUnless { it.isNullOrEmpty() } ?: "玩家"

        val header = buildString {
            val char = assistantName?.trim().orEmpty()
            val user = userName?.trim().orEmpty()
            if (char.isNotEmpty() || user.isNotEmpty()) {
                append("【场景】")
                if (char.isNotEmpty()) append("角色：").append(char)
                if (char.isNotEmpty() && user.isNotEmpty()) append("　")
                if (user.isNotEmpty()) append("玩家：").append(user)
            }
        }

        val summaries = mutableListOf<String>()
        if (activeRolling != null) {
            summaries += activeRolling.content.trim()
        }

        val dialogueLines = mutableListOf<String>()
        for (message in effective) {
            val text = message.parts
                .filterIsInstance<UIMessagePart.Text>()
                .joinToString("\n") { it.text }
                .trim()
            if (text.isEmpty()) continue

            if (message.isContextCheckpoint) {
                summaries += text
                continue
            }

            val speaker = when (message.role) {
                MessageRole.USER -> playerName
                MessageRole.ASSISTANT -> charName
                else -> continue
            }
            dialogueLines += "$speaker：$text"
        }

        if (summaries.isEmpty() && dialogueLines.isEmpty()) return ""

        return buildString {
            if (header.isNotEmpty()) {
                appendLine(header)
                appendLine()
            }
            if (summaries.isNotEmpty()) {
                appendLine("【前情摘要】")
                appendLine(summaries.joinToString("\n\n"))
                if (dialogueLines.isNotEmpty()) {
                    appendLine()
                }
            }
            if (dialogueLines.isNotEmpty()) {
                appendLine("【对话记录】")
                append(dialogueLines.joinToString("\n"))
            }
        }.trim()
    }
}
