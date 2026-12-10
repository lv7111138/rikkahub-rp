package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * 向量召回的分块（本项目自定义功能，Migration_33_34 新增表）。
 *
 * 只存「已经被滚动摘要覆盖、不再随请求发送」的原文块：摘要保情节，这些块按相似度把
 * 具体原文（人名、数值、原话）找回来。`embedding` 是逗号分隔的 float 文本，
 * `embedding_model` 是向量来源签名（`local:256` / `openai:text-embedding-3-small`），
 * 换模型后旧向量不会被拿去和不同空间的查询向量比较。
 */
@Entity(
    tableName = "message_embedding",
    primaryKeys = ["conversation_id", "message_id", "chunk_index"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("conversation_id")],
)
data class MessageEmbeddingEntity(
    @ColumnInfo("conversation_id")
    val conversationId: String,
    @ColumnInfo("message_id")
    val messageId: String,
    @ColumnInfo("chunk_index")
    val chunkIndex: Int,
    @ColumnInfo("content")
    val content: String,
    @ColumnInfo("embedding")
    val embedding: String,
    @ColumnInfo("embedding_model")
    val embeddingModel: String,
    @ColumnInfo("created_at")
    val createdAt: Long,
)
