package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import me.rerere.rikkahub.data.db.entity.MessageEmbeddingEntity

/** 向量召回的分块表（Migration_33_34）。都是按会话的小批量读写。 */
@Dao
interface MessageEmbeddingDAO {
    @Query("SELECT * FROM message_embedding WHERE conversation_id = :conversationId AND embedding_model = :embeddingModel")
    suspend fun getOfModel(conversationId: String, embeddingModel: String): List<MessageEmbeddingEntity>

    @Query("SELECT message_id FROM message_embedding WHERE conversation_id = :conversationId")
    suspend fun getIndexedMessageIds(conversationId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rows: List<MessageEmbeddingEntity>)

    @Query("DELETE FROM message_embedding WHERE conversation_id = :conversationId")
    suspend fun deleteOfConversation(conversationId: String)

    @Query("SELECT COUNT(*) FROM message_embedding WHERE conversation_id = :conversationId")
    suspend fun countOfConversation(conversationId: String): Int
}
