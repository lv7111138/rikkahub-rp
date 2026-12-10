package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.DramaSceneEntity

@Dao
interface DramaSceneDAO {

    @Query("SELECT * FROM drama_scene WHERE conversation_id = :conversationId ORDER BY created_at DESC")
    fun observeOfConversation(conversationId: String): Flow<List<DramaSceneEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DramaSceneEntity)

    @Query("DELETE FROM drama_scene WHERE id = :id")
    suspend fun delete(id: String)
}
