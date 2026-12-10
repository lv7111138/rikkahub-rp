package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import me.rerere.rikkahub.data.db.entity.BeatPlanStoreEntity

/**
 * 拍列表 / 参谋、剧情助手、工坊历史的独立存储（表 `beat_plan_store`，Migration_38_39 / 39_40）。
 *
 * 用 [Upsert] 而不是 `UPDATE`：会话行还没写入时 UPDATE 会静默影响 0 行，
 * 那些数据就只活在内存里，重启即丢。
 */
@Dao
interface BeatPlanStoreDAO {

    @Query("SELECT * FROM beat_plan_store WHERE conversation_id = :conversationId")
    suspend fun get(conversationId: String): BeatPlanStoreEntity?

    @Upsert
    suspend fun upsert(entity: BeatPlanStoreEntity)

    @Query("SELECT plan FROM beat_plan_store WHERE conversation_id = :conversationId")
    suspend fun getPlan(conversationId: String): String?

    @Query("SELECT advisor_history FROM beat_plan_store WHERE conversation_id = :conversationId")
    suspend fun getAdvisorHistory(conversationId: String): String?

    @Query("SELECT story_history FROM beat_plan_store WHERE conversation_id = :conversationId")
    suspend fun getStoryHistory(conversationId: String): String?

    @Query("SELECT forge_history FROM beat_plan_store WHERE conversation_id = :conversationId")
    suspend fun getForgeHistory(conversationId: String): String?

    @Query("SELECT outline FROM beat_plan_store WHERE conversation_id = :conversationId")
    suspend fun getOutline(conversationId: String): String?

    @Query("SELECT outline_history FROM beat_plan_store WHERE conversation_id = :conversationId")
    suspend fun getOutlineHistory(conversationId: String): String?

    @Query("DELETE FROM beat_plan_store WHERE conversation_id = :conversationId")
    suspend fun delete(conversationId: String)
}
