package me.rerere.rikkahub.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 向量缓存（源 `data/ai/VectorStoreCache.kt`）的纯逻辑部分：缓存文件格式的编解码 + 余弦相似度。
 * 文件读写要 Android Context，那部分不在 JVM 单测覆盖范围（与源仓库一致）。
 */
class VectorStoreCacheTest {

    @Test
    fun `cache file format round trips floats`() {
        val vector = floatArrayOf(0.5f, -0.25f, 1f, 0f)
        val decoded = decode(encode(vector))
        assertEquals(vector.size, decoded?.size)
        vector.indices.forEach { assertEquals(vector[it], decoded!![it], 1e-6f) }
        // 空串 / 脏数据按"没有缓存"处理
        assertNull(decode(""))
        assertNull(decode("1,x,3"))
    }

    @Test
    fun `cosine similarity is bounded and zero safe`() {
        val a = floatArrayOf(1f, 0f)
        assertEquals(1f, VectorStoreCache.cosineSimilarity(a, floatArrayOf(2f, 0f)), 1e-6f)
        assertEquals(0f, VectorStoreCache.cosineSimilarity(a, floatArrayOf(0f, 1f)), 1e-6f)
        assertEquals(0f, VectorStoreCache.cosineSimilarity(a, floatArrayOf(0f, 0f)), 1e-6f)
        assertEquals(0f, VectorStoreCache.cosineSimilarity(a, floatArrayOf(1f, 0f, 0f)), 1e-6f)
        assertTrue(VectorStoreCache.cosineSimilarity(floatArrayOf(0.6f, 0.8f), floatArrayOf(0.8f, 0.6f)) > 0.9f)
    }
}
