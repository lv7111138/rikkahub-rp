package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.DramaSceneDAO
import me.rerere.rikkahub.data.db.entity.DramaSceneEntity
import me.rerere.rikkahub.data.model.DramaScene
import me.rerere.rikkahub.data.model.DramaType
import me.rerere.rikkahub.data.model.SavedDramaScene
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

/**
 * 小剧场留档（本项目自定义表 `drama_scene`）。
 *
 * payload 存 JSON；读取时解析失败的那几行直接跳过——留档是"看过就行"的数据，
 * 一条坏掉不该让整个列表打不开。
 */
class DramaSceneRepository(
    private val database: AppDatabase,
    private val dao: DramaSceneDAO,
) {

    fun observe(conversationId: Uuid): Flow<List<SavedDramaScene>> =
        dao.observeOfConversation(conversationId.toString()).map { rows ->
            rows.mapNotNull { decode(it) }
        }

    suspend fun save(conversationId: Uuid, type: DramaType, scene: DramaScene): SavedDramaScene {
        val entity = DramaSceneEntity(
            id = Uuid.random().toString(),
            conversationId = conversationId.toString(),
            type = type.name,
            title = scene.title.take(120),
            payload = JsonInstant.encodeToString(scene),
            createdAt = System.currentTimeMillis(),
        )
        database.withTransaction { dao.insert(entity) }
        return decode(entity) ?: error("留档写入失败")
    }

    suspend fun delete(id: String) {
        dao.delete(id)
    }

    private fun decode(entity: DramaSceneEntity): SavedDramaScene? {
        val scene = runCatching { JsonInstant.decodeFromString<DramaScene>(entity.payload) }
            .getOrNull() ?: return null
        val type = runCatching { DramaType.valueOf(entity.type) }.getOrDefault(DramaType.MOMENTS)
        return SavedDramaScene(
            id = entity.id,
            type = type,
            scene = scene,
            createdAt = entity.createdAt,
        )
    }
}
