package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDataTransferVertical
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.TransactionHistory
import me.rerere.rikkahub.data.ai.context.MAX_SUMMARY_TOKENS
import me.rerere.rikkahub.data.ai.context.ManualCompressionOutcome
import me.rerere.rikkahub.data.ai.context.ManualCompressionResult
import me.rerere.rikkahub.data.ai.context.ManualContextCompressor
import me.rerere.rikkahub.data.ai.context.manualCompressionMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

/**
 * 抽屉里的「上下文调试」入口（本项目自定义功能）。
 *
 * 位置对齐源仓库（扩展规范）`ui/pages/chat/ChatDrawer.kt`：不再单独摆一块文字行，
 * 而是放进抽屉底部那排动作里「菜单」（[HugeIcons.Sparkles]）的下拉菜单，
 * 与「图像生成」并列——这是源仓库里「立即压缩上下文」所在的位置。
 * 「查看发送的提示词」不在这里：源仓库把它直接写在 ChatDrawer 的菜单里，本仓库照办，
 * 点击走 WebView 全屏页（见 ChatDrawer 的 PromptDebugCache 入口）。
 *
 * 菜单项本身只置位；真正的弹层放在 [ChatDebugDialogs]，由抽屉持有状态渲染。
 * 原因：DropdownMenu 关闭时会把内容一起丢弃，弹层状态必须挂在抽屉上才留得住。
 */
@Stable
class ChatDebugMenuState internal constructor(
    compressing: Boolean,
) {
    /** 压缩进行中：入口置灰，避免重复点出第二次压缩 */
    var compressing by mutableStateOf(compressing)

    var showSummaryDialog by mutableStateOf(false)

    var showCompressConfirm by mutableStateOf(false)
}

/**
 * 记住抽屉级的状态。
 *
 * 压缩状态的初值从 [ManualContextCompressor] 来：抽屉关掉再打开，正在跑的压缩照样显示出来。
 */
@Composable
fun rememberChatDebugMenuState(conversation: Conversation): ChatDebugMenuState {
    val compressor = koinInject<ManualContextCompressor>()
    return remember(conversation.id) {
        ChatDebugMenuState(compressing = compressor.isCompressing(conversation.id))
    }
}

/**
 * 抽屉「菜单」下拉里的上下文调试项（顺序、图标、文案照抄源仓库）。
 *
 * @param onDismissMenu 点完要自己关掉下拉（DropdownMenuItem 不会自动关）
 */
@Composable
fun ColumnScope.ChatDebugMenuItems(
    state: ChatDebugMenuState,
    onDismissMenu: () -> Unit,
) {
    // 压缩摘要：没有查看入口时摘要是黑盒，出错无法修；
    // 有摘要才弹出编辑框，没有则弹一个说明（重建需等下次超过阈值）
    DropdownMenuItem(
        text = { Text("压缩摘要管理") },
        leadingIcon = { Icon(HugeIcons.TransactionHistory, null) },
        onClick = {
            onDismissMenu()
            state.showSummaryDialog = true
        },
    )

    // 手动压缩上下文：自动压缩只在超过阈值后触发，这里让用户在到阈值前
    // 也能提前压一次（与自动压缩同一条代码路径，只是把时机交给用户）
    DropdownMenuItem(
        text = { Text(if (state.compressing) "正在压缩上下文…" else "立即压缩上下文") },
        leadingIcon = { Icon(HugeIcons.ArrowDataTransferVertical, null) },
        enabled = !state.compressing,
        onClick = {
            onDismissMenu()
            state.showCompressConfirm = true
        },
    )
}

/** 上下文调试的弹层：挂在抽屉上渲染，不随下拉菜单关闭一起消失 */
@Composable
fun ChatDebugDialogs(
    conversation: Conversation,
    state: ChatDebugMenuState,
) {
    if (state.showSummaryDialog) {
        ChatRollingSummaryDialog(
            conversationId = conversation.id,
            onDismiss = { state.showSummaryDialog = false },
        )
    }

    if (state.showCompressConfirm) {
        ChatCompressConfirmDialog(
            conversationId = conversation.id,
            state = state,
            onDismiss = { state.showCompressConfirm = false },
        )
    }
}

/** 「立即压缩上下文」的确认框：一次压缩要整段历史发给压缩模型，先确认再跑 */
@Composable
private fun ChatCompressConfirmDialog(
    conversationId: Uuid,
    state: ChatDebugMenuState,
    onDismiss: () -> Unit,
) {
    val compressor = koinInject<ManualContextCompressor>()
    val toaster = LocalToaster.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("立即压缩上下文？") },
        text = {
            Text(
                "不用等聊到那个长度，现在就压一次。长对话可能要几十秒，" +
                    "原文都保留，不会删掉任何消息。"
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    compressor.compressRollingContextNow(
                        conversationId = conversationId,
                        onStarted = { state.compressing = true },
                        onFinished = { outcome ->
                            state.compressing = false
                            toaster.show(manualCompressionMessage(outcome), type = outcome.toToastType())
                        },
                    )
                }
            ) {
                Text("开始压缩")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

private fun ManualCompressionOutcome.toToastType(): ToastType = when (result) {
    ManualCompressionResult.COMPRESSED ->
        if (summaryTokens > MAX_SUMMARY_TOKENS) ToastType.Warning else ToastType.Success
    ManualCompressionResult.NOTHING_TO_COMPRESS -> ToastType.Info
    ManualCompressionResult.DISABLED -> ToastType.Warning
    ManualCompressionResult.BUSY -> ToastType.Warning
    ManualCompressionResult.FAILED -> ToastType.Error
}
