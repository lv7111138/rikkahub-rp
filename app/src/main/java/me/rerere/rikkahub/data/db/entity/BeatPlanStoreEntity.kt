package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 拍列表与几份「戏外对话」历史（本项目自定义表，Migration_38_39 新增）。
 *
 * 这些数据原先挂在 `conversationentity` 的列上，靠 `UPDATE ... WHERE id = ?` 写。
 * 问题是会话行还没插入（新建对话、刚切换助手）时那条 UPDATE 影响 0 行，
 * 数据只留在内存里——重启应用或切走再切回就全没了。
 *
 * 这里改成独立表 + upsert：不依赖会话行是否存在，写就是写进去。
 * 一行 = 一个对话；每份数据各存自己的 JSON。
 *
 * v40（Migration_39_40）加了 `story_history` / `forge_history`：
 * 剧情助手与工坊也是多轮对话，中途跑去干别的再回来，记录不该没。
 */
@Entity(tableName = "beat_plan_store")
data class BeatPlanStoreEntity(
    @PrimaryKey
    @ColumnInfo("conversation_id")
    val conversationId: String,
    /** `BeatPlan` 的 JSON；空串表示没有计划。 */
    @ColumnInfo("plan")
    val plan: String = "",
    /** 参谋会话历史的 JSON 数组；空串表示没有记录。 */
    @ColumnInfo("advisor_history")
    val advisorHistory: String = "",
    /** 剧情助手（问剧情）会话历史的 JSON 数组。 */
    @ColumnInfo("story_history")
    val storyHistory: String = "",
    /** 工坊（角色访谈）会话历史的 JSON 数组。 */
    @ColumnInfo("forge_history")
    val forgeHistory: String = "",
    /** 故事大纲（`StoryOutline`）的 JSON；空串表示没有大纲（v42 / Migration_41_42）。 */
    @ColumnInfo("outline")
    val outline: String = "",
    /** 大纲参谋会话历史的 JSON 数组；空串表示没有记录（v42 / Migration_41_42）。 */
    @ColumnInfo("outline_history")
    val outlineHistory: String = "",
    @ColumnInfo("updated_at")
    val updatedAt: Long = 0L,
)
