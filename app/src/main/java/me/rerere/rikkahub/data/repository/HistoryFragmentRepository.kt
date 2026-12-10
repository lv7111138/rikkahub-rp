package me.rerere.rikkahub.data.repository

import android.util.Log
import me.rerere.rikkahub.data.db.dao.HistoryFragmentDAO
import me.rerere.rikkahub.data.db.entity.HistoryFragmentEntity
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val TAG = "HistoryFragmentRepo"

/**
 * 滚动压缩原文碎片的存取（本项目自定义功能，表 `history_fragment`，Migration_37_38）。
 *
 * 只做一层薄封装（移植来源：扩展规范 `HistoryFragmentService` 里直接调 DAO 的那几处，源
 * `HistoryFragmentService.kt:123/190/207`）；向量在库里是 little-endian float 的 BLOB
 * （源 `HistoryFragmentService.kt:285-294` 的私有 companion），编解码放在这里给服务和测试共用。
 *
 * 坏行（向量的字节数不是 4 的倍数）按"没有向量"处理：让召回少一条向量而不是整轮失败。
 */
class HistoryFragmentRepository(
    private val dao: HistoryFragmentDAO,
) {
    /** 已经碎片化过的消息 id（增量索引的闸门）。读失败当空集：下一轮会重试索引。 */
    suspend fun indexedMessageIds(conversationId: String): Set<String> =
        runCatching { dao.indexedMessageIds(conversationId).toSet() }
            .onFailure { Log.w(TAG, "Failed to read indexed message ids", it) }
            .getOrDefault(emptySet())

    /** 本对话的全部碎片；读失败当空列表（这一轮不召回） */
    suspend fun fragments(conversationId: String): List<HistoryFragmentEntity> =
        runCatching { dao.getFragments(conversationId) }
            .onFailure { Log.w(TAG, "Failed to read fragments of $conversationId", it) }
            .getOrDefault(emptyList())

    suspend fun insertAll(fragments: List<HistoryFragmentEntity>) {
        if (fragments.isEmpty()) return
        dao.insertAll(fragments)
    }

    suspend fun deleteByMessageIds(conversationId: String, messageIds: List<String>) {
        if (messageIds.isEmpty()) return
        messageIds.chunked(500).forEach { batch ->
            dao.deleteByMessageIds(conversationId, batch)
        }
    }

    suspend fun deleteByConversation(conversationId: String) {
        dao.deleteByConversation(conversationId)
    }
}

/** 存库格式：little-endian float 的 BLOB（与源仓库 `HistoryFragmentService` 私有实现逐字一致） */
fun FloatArray.toEmbeddingBlob(): ByteArray {
    val buffer = ByteBuffer.allocate(size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    forEach(buffer::putFloat)
    return buffer.array()
}

/** 解库格式；长度对不上时返回 null（当没有向量处理） */
fun ByteArray.toEmbeddingVector(): FloatArray? {
    if (isEmpty() || size % Float.SIZE_BYTES != 0) return null
    val buffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    return FloatArray(size / Float.SIZE_BYTES) { buffer.getFloat() }
}
