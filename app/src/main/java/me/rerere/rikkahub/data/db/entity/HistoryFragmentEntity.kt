package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 被滚动压缩跳过的原文碎片（本项目自定义功能，Migration_37_38 新增表）。
 *
 * 摘要只保情节脉络，具体细节（说过的话/物品/数字）在压缩后对模型不可见——
 * 碎片按消息分块存向量，每轮用当前消息本地召回 top-k 注入
 * （`<history_context_recall>`），让"被压缩的原文"变成可检索而非蒸发。
 *
 * 移植来源：扩展规范 `data/db/entity/HistoryFragmentEntity.kt`。与源仓库的差别：
 * 只是注释与实际表名/列名逐字一致，没有改字段（列名/类型/默认值/索引/外键全同）。
 * conversation_id 外键 CASCADE：删除对话连带删碎片，不留孤儿。
 */
@Entity(
    tableName = "history_fragment",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("conversation_id"),
        Index(value = ["conversation_id", "message_id"]),
    ],
)
data class HistoryFragmentEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo("conversation_id")
    val conversationId: String,
    @ColumnInfo("message_id")
    val messageId: String,
    // 同一消息内分块的顺序（拼回原文用）
    @ColumnInfo("seq")
    val seq: Int = 0,
    // 分块文本，前缀带角色标记："[user] ..." / "[assistant] ..."
    @ColumnInfo("content")
    val content: String,
    // little-endian float 向量；null = 嵌入不可用（词法检索兜底）
    @ColumnInfo("embedding")
    val embedding: ByteArray? = null,
    @ColumnInfo("embedding_model_id")
    val embeddingModelId: String? = null,
    @ColumnInfo("embedding_dimension")
    val embeddingDimension: Int? = null,
    @ColumnInfo(name = "created_at", defaultValue = "0")
    val createdAt: Long = 0L,
) {
    override fun equals(other: Any?): Boolean =
        other is HistoryFragmentEntity && other.id == id

    override fun hashCode(): Int = id.hashCode()
}
