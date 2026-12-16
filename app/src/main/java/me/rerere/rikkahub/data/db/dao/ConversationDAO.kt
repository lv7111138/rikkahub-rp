package me.rerere.rikkahub.data.db.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.repository.LightConversationEntity
import me.rerere.rikkahub.data.repository.RollingSummaryRow

@Dao
interface ConversationDAO {
    @Query("SELECT * FROM conversationentity ORDER BY is_pinned DESC, update_at DESC")
    fun getAll(): Flow<List<ConversationEntity>>

    @Query(
        "SELECT id, assistant_id as assistantId, title, is_pinned as isPinned, create_at as createAt, update_at as updateAt, folder_id as folderId, preview FROM conversationentity ORDER BY is_pinned DESC, CASE WHEN :sortByCreateTime THEN create_at ELSE update_at END DESC"
    )
    fun getAllPaging(sortByCreateTime: Boolean): PagingSource<Int, LightConversationEntity>

    @Query("SELECT * FROM conversationentity WHERE assistant_id = :assistantId ORDER BY is_pinned DESC, update_at DESC")
    fun getConversationsOfAssistant(assistantId: String): Flow<List<ConversationEntity>>

    @Query("SELECT title FROM conversationentity WHERE assistant_id = :assistantId")
    suspend fun getTitlesOfAssistant(assistantId: String): List<String>

    @Query(
        "SELECT id, assistant_id as assistantId, title, is_pinned as isPinned, create_at as createAt, update_at as updateAt, folder_id as folderId, preview FROM conversationentity WHERE assistant_id = :assistantId ORDER BY is_pinned DESC, update_at DESC"
    )
    fun getConversationsOfAssistantPaging(assistantId: String): PagingSource<Int, LightConversationEntity>

    @Query(
        "SELECT id, assistant_id as assistantId, title, is_pinned as isPinned, create_at as createAt, update_at as updateAt, folder_id as folderId, preview FROM conversationentity WHERE assistant_id = :assistantId AND folder_id = '' ORDER BY is_pinned DESC, CASE WHEN :sortByCreateTime THEN create_at ELSE update_at END DESC"
    )
    fun getUnfiledConversationsOfAssistantPaging(
        assistantId: String,
        sortByCreateTime: Boolean,
    ): PagingSource<Int, LightConversationEntity>

    @Query(
        "SELECT id, assistant_id as assistantId, title, is_pinned as isPinned, create_at as createAt, update_at as updateAt, folder_id as folderId, preview FROM conversationentity WHERE folder_id = :folderId ORDER BY is_pinned DESC, CASE WHEN :sortByCreateTime THEN create_at ELSE update_at END DESC"
    )
    fun getConversationsOfFolderPaging(
        folderId: String,
        sortByCreateTime: Boolean,
    ): PagingSource<Int, LightConversationEntity>

    @Query(
        "SELECT * FROM conversationentity WHERE assistant_id = :assistantId ORDER BY is_pinned DESC, update_at DESC LIMIT :limit"
    )
    suspend fun getRecentConversationsOfAssistant(assistantId: String, limit: Int): List<ConversationEntity>

    @Query(
        "SELECT * FROM conversationentity WHERE title LIKE '%' || :searchText || '%' ORDER BY is_pinned DESC, update_at DESC"
    )
    fun searchConversations(searchText: String): Flow<List<ConversationEntity>>

    @Query(
        "SELECT id, assistant_id as assistantId, title, is_pinned as isPinned, create_at as createAt, update_at as updateAt, folder_id as folderId, preview FROM conversationentity WHERE title LIKE '%' || :searchText || '%' ORDER BY is_pinned DESC, update_at DESC"
    )
    fun searchConversationsPaging(searchText: String): PagingSource<Int, LightConversationEntity>

    @Query(
        "SELECT * FROM conversationentity WHERE assistant_id = :assistantId AND title LIKE '%' || :searchText || '%' ORDER BY is_pinned DESC, update_at DESC"
    )
    fun searchConversationsOfAssistant(assistantId: String, searchText: String): Flow<List<ConversationEntity>>

    @Query(
        "SELECT id, assistant_id as assistantId, title, is_pinned as isPinned, create_at as createAt, update_at as updateAt, folder_id as folderId, preview FROM conversationentity WHERE assistant_id = :assistantId AND title LIKE '%' || :searchText || '%' ORDER BY is_pinned DESC, update_at DESC"
    )
    fun searchConversationsOfAssistantPaging(
        assistantId: String,
        searchText: String
    ): PagingSource<Int, LightConversationEntity>

    @Query("SELECT * FROM conversationentity WHERE id = :id")
    fun getConversationFlowById(id: String): Flow<ConversationEntity?>

    @Query("SELECT id FROM conversationentity")
    suspend fun getAllIds(): List<String>

    @Query("SELECT * FROM conversationentity WHERE id = :id")
    suspend fun getConversationById(id: String): ConversationEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM conversationentity WHERE id = :id)")
    suspend fun existsById(id: String): Boolean

    @Insert
    suspend fun insert(conversation: ConversationEntity)

    @Update
    suspend fun update(conversation: ConversationEntity)

    @Delete
    suspend fun delete(conversation: ConversationEntity)

    @Query("UPDATE conversationentity SET nodes = '[]' WHERE id = :id")
    suspend fun resetConversationNodes(id: String)

    @Query("DELETE FROM conversationentity WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM conversationentity")
    suspend fun deleteAll()

    @Query("SELECT * FROM conversationentity WHERE is_pinned = 1 ORDER BY update_at DESC")
    fun getPinnedConversations(): Flow<List<ConversationEntity>>

    @Query("UPDATE conversationentity SET is_pinned = :isPinned WHERE id = :id")
    suspend fun updatePinStatus(id: String, isPinned: Boolean)

    @Query("UPDATE conversationentity SET assistant_id = :assistantId, folder_id = '' WHERE id = :id")
    suspend fun updateAssistantId(id: String, assistantId: String)

    @Query("UPDATE conversationentity SET folder_id = :folderId WHERE id = :id")
    suspend fun updateFolderId(id: String, folderId: String)

    @Query("UPDATE conversationentity SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: String, title: String)

    @Query("UPDATE conversationentity SET custom_system_prompt = :customSystemPrompt WHERE id = :id")
    suspend fun updateCustomSystemPrompt(id: String, customSystemPrompt: String)

    @Query("UPDATE conversationentity SET suggestions = :chatSuggestions WHERE id = :id")
    suspend fun updateChatSuggestions(id: String, chatSuggestions: String)

    // 本项目：滚动压缩摘要（Migration_32_33 新增列），只读写这一列
    @Query("SELECT rolling_summary FROM conversationentity WHERE id = :id")
    suspend fun getRollingSummary(id: String): String?

    @Query("UPDATE conversationentity SET rolling_summary = :rollingSummary WHERE id = :id")
    suspend fun updateRollingSummary(id: String, rollingSummary: String)

    // 本项目：摘要管理页（只取列表要用的四列，不读整份会话）
    @Query(
        "SELECT id, title, rolling_summary AS rollingSummary, update_at AS updateAt " +
            "FROM conversationentity WHERE rolling_summary != '' ORDER BY update_at DESC"
    )
    fun observeRollingSummaries(): Flow<List<RollingSummaryRow>>

    @Query("UPDATE conversationentity SET rolling_summary = '' WHERE id = :id")
    suspend fun clearRollingSummary(id: String)

    // 本项目：拍列表（Migration_34_35 新增列），只读写这一列
    @Query("SELECT beat_plan FROM conversationentity WHERE id = :id")
    suspend fun getBeatPlan(id: String): String?

    @Query("UPDATE conversationentity SET beat_plan = :beatPlan WHERE id = :id")
    suspend fun updateBeatPlan(id: String, beatPlan: String)

    // 本项目：参谋会话历史（Migration_35_36 新增列）
    @Query("SELECT beat_advisor_history FROM conversationentity WHERE id = :id")
    suspend fun getBeatAdvisorHistory(id: String): String?

    @Query("UPDATE conversationentity SET beat_advisor_history = :history WHERE id = :id")
    suspend fun updateBeatAdvisorHistory(id: String, history: String)

    @Query(
        "UPDATE conversationentity SET config = :config, mode_injection_ids = :modeInjectionIds, lorebook_ids = :lorebookIds, workspace_cwd = :workspaceCwd WHERE id = :id"
    )
    suspend fun updateConfig(
        id: String,
        config: String,
        modeInjectionIds: String,
        lorebookIds: String,
        workspaceCwd: String,
    )

    @Query("UPDATE conversationentity SET folder_id = '' WHERE folder_id = :folderId")
    suspend fun clearFolder(folderId: String)

    @Query("SELECT COUNT(*) FROM conversationentity")
    suspend fun countAll(): Int

    @Query("SELECT assistant_id AS assistantId, COUNT(*) AS count FROM conversationentity GROUP BY assistant_id")
    suspend fun countByAssistant(): List<AssistantConversationCount>

    @Query(
        "SELECT strftime('%Y-%m-%d', create_at/1000, 'unixepoch', 'localtime') AS day, " +
            "COUNT(*) AS count " +
            "FROM conversationentity " +
            "WHERE create_at >= :startMillis " +
            "GROUP BY day"
    )
    suspend fun getConversationCountPerDay(startMillis: Long): List<ConversationDayCount>
}

data class ConversationDayCount(val day: String, val count: Int)

data class AssistantConversationCount(val assistantId: String, val count: Int)
