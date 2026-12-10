package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import kotlin.uuid.Uuid

/**
 * 解析向量召回要用的嵌入模型（本项目自定义功能，对应设置页「向量检索模型」）。
 *
 * 解析顺序：
 * 1. 设置里显式选的 [Settings.vectorStorageModelId]（只认 `EMBEDDING` 类型、且提供商是启用的）；
 * 2. 选过但已失效（模型被删、提供商被禁用、类型被改），自动回退：优先快速模型所在提供商的第一个
 *    嵌入模型，其次任意提供商的第一个嵌入模型。
 *
 * 注意：快速模型是对话模型，本身生成不了向量（嵌入接口不认），所以这里的回退是「跟随快速模型
 * 所在提供商的嵌入模型」而不是「跟随快速模型」。全库没有任何嵌入模型时返回 null，
 * 调用方**直接不召回**（用户要求：不允许退到本地哈希向量凑数）。
 *
 * 移植来源：扩展规范 `data/ai/EmbeddingModelResolver.kt`（解析顺序逐条一致）。
 */
fun Settings.resolveEmbeddingModel(): Pair<ProviderSetting, Model>? =
    resolveModelOfType(ModelType.EMBEDDING, preferredModelId = vectorStorageModelId)

/**
 * 解析精排 / 重排模型（对应设置页「精排模型」）。
 *
 * 精排路径在 `HistoryFragmentService.rerankIfConfigured`：融合排序取前 N 交给
 * `generateRerank`，未配置 / provider 不支持 / 请求失败一律降级为融合排序。
 */
fun Settings.resolveRerankModel(): Pair<ProviderSetting, Model>? =
    resolveModelOfType(ModelType.RERANK, preferredModelId = rerankModelId)

private fun Settings.resolveModelOfType(
    type: ModelType,
    preferredModelId: Uuid?,
): Pair<ProviderSetting, Model>? {
    // 禁用的提供商发不出请求，必须过滤，否则索引/检索会静默失败
    val enabledProviders = providers.filter { it.enabled }
    if (enabledProviders.isEmpty()) return null
    preferredModelId?.let { id ->
        enabledProviders
            .firstOrNull { provider -> provider.models.any { it.id == id && it.type == type } }
            ?.let { provider -> return provider to provider.models.first { it.id == id } }
    }
    val fastProvider = enabledProviders.firstOrNull { provider -> provider.models.any { it.id == fastModelId } }
    val orderedProviders = if (fastProvider == null) {
        enabledProviders
    } else {
        listOf(fastProvider) + enabledProviders.filter { it.id != fastProvider.id }
    }
    orderedProviders.forEach { provider ->
        provider.models.firstOrNull { it.type == type }?.let { return provider to it }
    }
    return null
}
