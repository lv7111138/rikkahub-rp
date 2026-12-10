package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import me.rerere.rikkahub.data.db.entity.HistoryFragmentEntity

/**
 * 滚动压缩原文碎片表（见 [HistoryFragmentEntity]）。
 *
 * 移植来源：扩展规范 `data/db/dao/HistoryFragmentDAO.kt`，方法名/查询语句逐字一致：
 * [indexedMessageIds] 给增量索引用（哪些消息已经碎片化过），[getFragments] 给召回用，
 * [deleteByConversation] 留一个手动清理入口（外键 CASCADE 是兜底）。
 */
@Dao
interface HistoryFragmentDAO {
    // 增量索引用：哪些消息已经碎片化过
    @Query("SELECT DISTINCT message_id FROM history_fragment WHERE conversation_id = :conversationId")
    suspend fun indexedMessageIds(conversationId: String): List<String>

    @Query("SELECT * FROM history_fragment WHERE conversation_id = :conversationId")
    suspend fun getFragments(conversationId: String): List<HistoryFragmentEntity>

    @Insert
    suspend fun insertAll(fragments: List<HistoryFragmentEntity>)

    @Query("DELETE FROM history_fragment WHERE conversation_id = :conversationId AND message_id IN (:messageIds)")
    suspend fun deleteByMessageIds(conversationId: String, messageIds: List<String>)

    // 对话级清理（外键 CASCADE 兜底，这里给手动清理留入口）
    @Query("DELETE FROM history_fragment WHERE conversation_id = :conversationId")
    suspend fun deleteByConversation(conversationId: String)
}
