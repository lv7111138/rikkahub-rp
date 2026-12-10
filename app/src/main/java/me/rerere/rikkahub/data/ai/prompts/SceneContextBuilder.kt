package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.isTriggered

/**
 * 「设定上下文」：给剧情辅助系功能（小剧场、问剧情、参谋、工坊、拍列表起草）喂人设与世界书。
 *
 * 只喂 [SuggestionContext]（场景抬头 + 摘要 + 最近对话）时，模型知道发生了什么，
 * 却不知道某个角色是谁、她腰上有旧伤、烘焙坊店长怎么说话，于是写出来的东西只是
 * "泛泛的旁观议论"，一看就出戏。这里补两块：
 *
 * 1. **设定摘要优先**：助手级 `advanceContextSnippet`（AI 压过、已删掉写作技巧与输出格式），
 *    助手没填就回退全局 `Settings.advanceContextSnippet`（老数据把摘要留在全局字段里），
 *    两者都没有才退回 systemPrompt（助手级 + 对话级，6000 字上限）；
 * 2. **玩家设定**：目标仓库没有独立的 persona 实体，玩家身份在「显示设置 · 用户昵称」里；
 * 3. **命中的世界书条目**：用与主聊天相同的 [isTriggered] 判定扫最近对话文本，
 *    概率型条目不参与（旁支内容不该掷骰子决定设定出不出现）。
 *
 * 预算控制的思路：每段都有硬上限，先放角色设定，再按条目顺序塞世界书，塞满即停——
 * 宁可少给几条，也不要让一次小剧场吃掉半本世界书。
 */
object SceneContextBuilder {

    // 用户的设定基本都在系统提示词里，截太狠等于没喂。这里给足，只在极端长文时才削
    private const val MAX_CHARACTER = 6000
    private const val MAX_PERSONA = 300
    private const val MAX_LOREBOOK = 4000

    /** 用于关键词扫描的最近对话文本长度上限。 */
    private const val MAX_SCAN = 4000

    /** 扫描多少条最近消息找世界书关键词。 */
    private const val SCAN_MESSAGES = 12

    fun build(
        settings: Settings,
        conversation: Conversation,
        assistant: Assistant,
    ): String = listOf(
        buildStaticSetting(settings, conversation, assistant),
        buildMatchedLorebook(settings, conversation, assistant),
    ).filter { it.isNotBlank() }.joinToString("\n\n")

    /** 静态设定段（【角色设定】+【玩家设定】），供剧情辅助系放在对话历史之前以保持前缀稳定。 */
    fun buildStaticSetting(
        settings: Settings,
        conversation: Conversation,
        assistant: Assistant,
    ): String {
        val sb = StringBuilder()

        // 摘要优先：用户/AI 手写的这份只讲"设定"，不含写作技巧/输出格式，
        // 不会和我们的 JSON 契约打架，也省掉几万字的开销。
        // 摘要跟着助手走：助手级优先；老数据留在全局字段里的那份当作兜底。
        val snippet = assistant.advanceContextSnippet.trim()
            .ifBlank { settings.advanceContextSnippet.trim() }
        val character = if (snippet.isNotBlank()) {
            snippet
        } else {
            // 没填摘要才退回系统提示词（助手级 + 对话级）。
            // 注意它通常包含大量写作技巧与输出格式要求——那些我们管不了，
            // 所以它只当背景进 SYSTEM，任务与格式要求仍在任务提示词里。
            listOf(
                assistant.systemPrompt.trim(),
                conversation.customSystemPrompt.orEmpty().trim(),
            ).filter { it.isNotBlank() }
                .joinToString("\n\n")
                .take(MAX_CHARACTER)
        }
        if (character.isNotBlank()) {
            sb.appendLine("【角色设定】")
            sb.appendLine(character)
            sb.appendLine()
        }

        // 上游没有独立的 persona 实体，玩家身份在「显示设置 · 用户昵称」里
        val persona = settings.displaySetting.userNickname
            .trim()
            .take(MAX_PERSONA)
        if (persona.isNotBlank()) {
            sb.appendLine("【玩家设定】")
            sb.appendLine("玩家：$persona")
        }
        return sb.toString().trim()
    }

    /** 动态世界书段（【世界书 · 与当前剧情相关的设定】），供剧情辅助系后置到对话历史之后以保护前缀缓存。 */
    fun buildMatchedLorebook(
        settings: Settings,
        conversation: Conversation,
        assistant: Assistant,
    ): String {
        val lorebook = matchedLorebook(settings, conversation, assistant)
        if (lorebook.isBlank()) return ""
        return buildString {
            appendLine("【世界书 · 与当前剧情相关的设定】")
            append(lorebook)
        }.trim()
    }

    /** 命中关键词的世界书条目（含 constantActive 常驻条目），按预算拼接。 */
    private fun matchedLorebook(
        settings: Settings,
        conversation: Conversation,
        assistant: Assistant,
    ): String {
        val bookIds = (assistant.lorebookIds + conversation.lorebookIds).toSet()
        if (bookIds.isEmpty()) return ""

        val scanText = conversation.currentMessages
            .takeLast(SCAN_MESSAGES)
            .joinToString("\n") { it.toText() }
            .takeLast(MAX_SCAN)
        if (scanText.isBlank()) return ""

        val books = settings.lorebooks.filter { it.enabled && it.id in bookIds }
        if (books.isEmpty()) return ""

        val sb = StringBuilder()
        for (book in books) {
            for (entry in book.entries) {
                if (sb.length > MAX_LOREBOOK) break
                // 概率型条目不参与：剧情助手是旁支内容，不该掷骰子决定设定是否出现
                val triggered = runCatching {
                    entry.isTriggered(scanText, rollProbability = false)
                }.getOrDefault(false)
                if (!triggered) continue
                val content = entry.content.trim()
                if (content.isBlank()) continue
                sb.appendLine("· $content")
            }
        }
        return sb.toString().trim().take(MAX_LOREBOOK)
    }
}
