package me.rerere.rikkahub.data.event

import me.rerere.ai.ui.UIMessage
import kotlin.uuid.Uuid

sealed class AppEvent {
    data class Speak(val text: String) : AppEvent()
    data object OpenUsageAccessSettings : AppEvent()

    /** 聊天生成过程中的流式更新，由 ChatNotificationManager 消费用于 Live Update 通知。 */
    data class ChatGenerationUpdate(
        val conversationId: Uuid,
        val lastMessage: UIMessage,
        val senderName: String,
    ) : AppEvent()

    /**
     * 聊天生成结束（完成、失败或取消）。
     * [contentPreview] 为 null 时仅取消 Live Update 通知，不发送完成通知。
     */
    data class ChatGenerationEnded(
        val conversationId: Uuid,
        val senderName: String,
        val contentPreview: String?,
    ) : AppEvent()

    /**
     * 剧情助手系（小剧场 / 问剧情 / 参谋 / 工坊 / 拍列表起草）一次生成完成。
     *
     * 与聊天生成分开：那边有 Live Update 与"停止生成"语义，这边只是一次性请求，
     * 只需要在**后台**时给一条完成通知。
     */
    data class OracleGenerationEnded(
        val conversationId: Uuid,
        val title: String,
        val contentPreview: String,
    ) : AppEvent()

}
