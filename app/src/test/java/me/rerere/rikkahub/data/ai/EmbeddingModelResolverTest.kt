package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.memory.resolveRecallEmbeddingModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 设置页「向量检索模型 / 精排模型」的解析顺序（口径照本地 fork 的 `EmbeddingModelResolver.kt`）：
 * 显式选择 → 快速模型所在提供商的同类模型 → 任意提供商的同类模型 → null。
 * 另补两项本项目自己的行为：精排解析只认 `RERANK` 类型、解析结果真的被拿去当远程嵌入模型名。
 */
class EmbeddingModelResolverTest {
    private fun embeddingModel(modelId: String = "text-embedding-3-small") =
        Model(modelId = modelId, displayName = modelId, type = ModelType.EMBEDDING)

    private fun rerankModel(modelId: String = "bge-reranker-v2-m3") =
        Model(modelId = modelId, displayName = modelId, type = ModelType.RERANK)

    private fun chatModel(modelId: String) = Model(modelId = modelId, displayName = modelId, type = ModelType.CHAT)

    @Test
    fun `explicit vectorStorageModelId wins when available`() {
        val embedding = embeddingModel()
        val provider = ProviderSetting.OpenAI(models = listOf(chatModel("gpt"), embedding))
        val settings = Settings(
            providers = listOf(provider),
            vectorStorageModelId = embedding.id,
        )

        val resolved = settings.resolveEmbeddingModel()

        assertEquals(provider.id, resolved?.first?.id)
        assertEquals(embedding.id, resolved?.second?.id)
    }

    @Test
    fun `falls back to embedding model of fast model provider`() {
        val fast = chatModel("fast-chat")
        val fastEmbedding = embeddingModel("fast-provider-embedding")
        val fastProvider = ProviderSetting.OpenAI(name = "Fast", models = listOf(fast, fastEmbedding))
        val otherEmbedding = embeddingModel("other-provider-embedding")
        val otherProvider = ProviderSetting.OpenAI(name = "Other", models = listOf(otherEmbedding))
        val settings = Settings(
            providers = listOf(otherProvider, fastProvider),
            fastModelId = fast.id,
        )

        val resolved = settings.resolveEmbeddingModel()

        assertEquals(fastProvider.id, resolved?.first?.id)
        assertEquals(fastEmbedding.id, resolved?.second?.id)
    }

    @Test
    fun `falls back to any provider with embedding model when fast provider has none`() {
        val fast = chatModel("fast-chat")
        val fastProvider = ProviderSetting.OpenAI(name = "Fast", models = listOf(fast))
        val otherEmbedding = embeddingModel("other-provider-embedding")
        val otherProvider = ProviderSetting.OpenAI(name = "Other", models = listOf(otherEmbedding))
        val settings = Settings(
            providers = listOf(fastProvider, otherProvider),
            fastModelId = fast.id,
        )

        val resolved = settings.resolveEmbeddingModel()

        assertEquals(otherProvider.id, resolved?.first?.id)
        assertEquals(otherEmbedding.id, resolved?.second?.id)
    }

    @Test
    fun `stale explicit model id falls back to auto selection`() {
        val embedding = embeddingModel()
        val provider = ProviderSetting.OpenAI(models = listOf(embedding))
        val settings = Settings(
            providers = listOf(provider),
            vectorStorageModelId = Uuid.random(),
        )

        val resolved = settings.resolveEmbeddingModel()

        assertEquals(embedding.id, resolved?.second?.id)
    }

    @Test
    fun `returns null when no embedding model exists anywhere`() {
        val settings = Settings(
            providers = listOf(ProviderSetting.OpenAI(models = listOf(chatModel("chat")))),
        )

        assertNull(settings.resolveEmbeddingModel())
    }

    @Test
    fun `rerank model only resolves models typed as rerank`() {
        val embedding = embeddingModel()
        val rerank = rerankModel()
        val provider = ProviderSetting.OpenAI(models = listOf(chatModel("gpt"), embedding, rerank))

        val settings = Settings(providers = listOf(provider), rerankModelId = rerank.id)
        assertEquals(rerank.id, settings.resolveRerankModel()?.second?.id)

        // 指到嵌入模型上不算数，回退到同提供商里第一个精排模型
        val pointingAtEmbedding = Settings(providers = listOf(provider), rerankModelId = embedding.id)
        assertEquals(rerank.id, pointingAtEmbedding.resolveRerankModel()?.second?.id)

        // 全库没有精排模型时是 null（= 关闭精排）
        assertNull(Settings(providers = listOf(ProviderSetting.OpenAI(models = listOf(embedding)))).resolveRerankModel())
    }

    @Test
    fun `recall embedding model resolves through the same entry and stays null without any embedding model`() {
        // 召回用的嵌入模型就是这一个解析入口（源 `resolveEmbeddingModel`）；没有模型时返回 null，
        // 调用方据此「直接不召回」——不允许退到本地哈希向量（用户要求）
        val embedding = embeddingModel()
        val provider = ProviderSetting.OpenAI(models = listOf(chatModel("gpt"), embedding))
        val settings = Settings(providers = listOf(provider), vectorStorageModelId = embedding.id)

        assertEquals(embedding.id, settings.resolveRecallEmbeddingModel()?.second?.id)
        assertNull(
            Settings(providers = listOf(ProviderSetting.OpenAI(models = listOf(chatModel("gpt")))))
                .resolveRecallEmbeddingModel()
        )
    }
}
