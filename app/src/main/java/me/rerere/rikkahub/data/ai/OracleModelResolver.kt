package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.DramaType
import me.rerere.rikkahub.data.model.getChatModelOf

/**
 * 解析剧情助手系功能（含小剧场全部形态）使用的模型。
 *
 * 优先级：辅助模型（[Settings.advanceModelId]）→ 快速模型（[Settings.fastModelId]）。
 * 快速模型也未设置或找不到有效模型时直接报错，不再降级到对话/聊天模型。
 */
internal fun resolveOracleModel(
    settings: Settings,
    @Suppress("UNUSED_PARAMETER") dramaType: DramaType? = null,
): Model {
    return settings.advanceModelId?.let { settings.findModelById(it) }
        ?: settings.findModelById(settings.fastModelId)
        ?: error("未设置辅助模型或快速模型，请先在模型设置中配置")
}

/**
 * 解析「设定摘要」使用的模型。
 *
 * 优先级：压缩模型（[Settings.compressModelId]）→ 当前对话/助手/默认聊天模型
 * （与滚动压缩「压缩模型留空则默认使用当前对话的聊天模型」口径一致）。
 */
internal fun resolveDigestModel(
    settings: Settings,
    assistant: Assistant? = null,
    conversation: Conversation? = null,
): Model {
    return settings.findModelById(settings.compressModelId)
        ?: conversation?.let { settings.getChatModelOf(it) }
        ?: assistant?.chatModelId?.let { settings.findModelById(it) }
        ?: settings.findModelById(settings.chatModelId)
        ?: error("未设置压缩模型或聊天模型，请先在设置中配置")
}
