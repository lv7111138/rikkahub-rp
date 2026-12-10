package me.rerere.rikkahub.data.repository

import android.util.Log
import me.rerere.rikkahub.data.ai.context.RollingContextSummary
import me.rerere.rikkahub.data.db.dao.ConversationDAO
import me.rerere.rikkahub.utils.JsonInstant
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "RollingContextRepo"

/**
 * 滚动摘要的读写（本项目自定义功能）。
 *
 * 上游的会话保存是整行 `@Update`，所以摘要单独走一列、只由这里写：
 * `ConversationRepository.updateConversation` 保存前会把库里已有的摘要原样带回，
 * 不会被会话快照（内存里不认识这一列）覆盖掉。
 *
 * 读取失败（旧数据空串、JSON 坏掉、列不存在）一律当成「没有摘要」，
 * 保证组装请求和启动路径都不会因为这一列崩掉。
 */
class RollingContextRepository(
    private val conversationDAO: ConversationDAO,
) {
    private class Entry(val summary: RollingContextSummary?)

    private val cache = ConcurrentHashMap<String, Entry>()

    suspend fun load(conversationId: String): RollingContextSummary? {
        cache[conversationId]?.let { return it.summary }
        val raw = runCatching { conversationDAO.getRollingSummary(conversationId) }
            .onFailure { Log.w(TAG, "Failed to read rolling summary of $conversationId", it) }
            .getOrNull()
        val summary = decode(raw)
        cache[conversationId] = Entry(summary)
        return summary
    }

    suspend fun save(conversationId: String, summary: RollingContextSummary) {
        conversationDAO.updateRollingSummary(conversationId, JsonInstant.encodeToString(summary))
        cache[conversationId] = Entry(summary)
    }

    /** 清掉摘要（目前没有入口，测试和以后的「清除前情」按钮用） */
    suspend fun clear(conversationId: String) {
        conversationDAO.updateRollingSummary(conversationId, "")
        cache[conversationId] = Entry(null)
    }

    fun invalidate(conversationId: String) {
        cache.remove(conversationId)
    }

    companion object {
        /** 旧数据是空串/坏 JSON 时按没有摘要处理 */
        fun decode(raw: String?): RollingContextSummary? {
            if (raw.isNullOrBlank()) return null
            return runCatching { JsonInstant.decodeFromString<RollingContextSummary>(raw) }
                .getOrNull()
                ?.takeIf { it.content.isNotBlank() }
        }
    }
}
