package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 小剧场留档（本项目自定义表，Migration_36_37 新增）。
 *
 * 一行 = 某个对话里某个形态的一屏内容。`payload` 存 `DramaScene` 的 JSON：
 * 四种形态（朋友圈 / 论坛 / 日记 / 弹幕）字段差别大，拆表要四张表加一堆空列；
 * 内容只读展示、不参与查询，整块存更省事（与源实现一致）。
 */
@Entity(
    tableName = "drama_scene",
    indices = [Index("conversation_id"), Index("created_at")],
)
data class DramaSceneEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("conversation_id")
    val conversationId: String,
    /** DramaType 的名字（MOMENTS / FORUM / DIARY / DANMAKU）。 */
    @ColumnInfo("type")
    val type: String,
    /** 卡片标题（取自 DramaScene.title）。 */
    @ColumnInfo("title")
    val title: String,
    @ColumnInfo("payload")
    val payload: String,
    @ColumnInfo("created_at")
    val createdAt: Long,
)
