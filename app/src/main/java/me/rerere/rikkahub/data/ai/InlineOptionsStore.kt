package me.rerere.rikkahub.data.ai

import java.util.concurrent.ConcurrentHashMap

/**
 * 内联选项的中转站（本项目移植件）。
 *
 * 输出 transformer 拿不到仓库，不能直接写库；先放这里，
 * ChatService 在这一轮结束后取走并写进 conversation.chatSuggestions。
 */
object InlineOptionsStore {
    private val pending = ConcurrentHashMap<String, List<String>>()

    fun put(conversationId: String, options: List<String>) {
        if (options.isEmpty()) pending.remove(conversationId) else pending[conversationId] = options
    }

    fun take(conversationId: String): List<String>? = pending.remove(conversationId)
}
