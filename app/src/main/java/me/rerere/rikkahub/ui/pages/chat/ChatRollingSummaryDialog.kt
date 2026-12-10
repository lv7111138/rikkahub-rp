package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.ai.context.RollingContextSummary
import me.rerere.rikkahub.data.ai.context.rollback
import me.rerere.rikkahub.data.repository.RollingContextRepository
import me.rerere.rikkahub.data.repository.RollingSummaryAdminRepository
import me.rerere.rikkahub.ui.components.ui.TextArea
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.ProvideTextFieldFocusScrollFix
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * 抽屉「菜单」里的「压缩摘要」（本项目自定义功能，来自源仓库 `ChatDrawer.kt` 的同名对话框）。
 *
 * 源仓库的摘要挂在会话快照上（`current.rollingContextSummary`，带 `previous` 快照所以能撤销）；
 * 本项目的摘要单独存在 `conversationentity.rolling_summary` 一列里，只能通过
 * [RollingContextRepository] 读写、[RollingSummaryAdminRepository] 清除，因此这里：
 * - 打开时用 [RollingContextRepository.load] 现读（不读会话快照，会话快照里没有这一列）；
 * - 保存走 [RollingContextRepository.save]：只改 content，`sourceMessageIds` 原样保留，
 *   覆盖校验 / 请求组装照旧，下一次请求就用新内容；
 * - 清除走 [RollingSummaryAdminRepository.clear]：清空该列并丢掉内存缓存。
 *
 * 摘要模型带 `previous` 单级快照（每次压缩时挂上被替换的那一版），所以这里能提供
 * 源仓库的「撤销本次压缩」：一次点击把上一版提回当前，按钮随即消失（没有重做）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatRollingSummaryDialog(
    conversationId: Uuid,
    onDismiss: () -> Unit,
) {
    val conversationKey = conversationId.toString()
    val rollingContextRepository = koinInject<RollingContextRepository>()
    val summaryAdminRepository = koinInject<RollingSummaryAdminRepository>()
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()

    var loading by remember(conversationKey) { mutableStateOf(true) }
    var summary by remember(conversationKey) { mutableStateOf<RollingContextSummary?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(conversationKey) {
        summary = rollingContextRepository.load(conversationKey)
        loading = false
    }

    when {
        loading -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("压缩摘要管理") },
            text = { Text("正在读取这个对话的摘要…") },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("取消") }
            },
        )

        summary == null -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("压缩摘要管理") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("当前对话没有压缩摘要")
                    Text(
                        text = "开了「滚动压缩上下文」的对话，聊得够长或手动压缩一次之后才会有摘要。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("关闭") }
            },
        )

        else -> {
            val currentSummary = summary!!
            // 键 = 内容：摘要被清除/重新压缩后，编辑框随之重置成新内容
            val editorState = remember(conversationKey, currentSummary.content) {
                TextFieldState(currentSummary.content)
            }
            val editedText = editorState.text.toString()

            BasicAlertDialog(
                onDismissRequest = onDismiss,
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                ProvideTextFieldFocusScrollFix {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .widthIn(max = 560.dp)
                            .imePadding(),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = AlertDialogDefaults.containerColor,
                        tonalElevation = AlertDialogDefaults.TonalElevation,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextArea(
                                    state = editorState,
                                    label = "压缩摘要管理",
                                    minLines = 6,
                                    maxLines = 12,
                                )
                                Text(
                                    text = "已收进摘要：最早的 ${currentSummary.sourceMessageIds.size} 条消息 · 压缩了 ${currentSummary.compressionCount} 次",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (currentSummary.previous != null) {
                                    Text(
                                        text = "这次压得不满意，可点「撤销压缩」换回上一版",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }

                            // 管理操作与主确认栏分层排布：无论是否有「撤销压缩」都不挤压、不换行错位
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (currentSummary.previous != null) {
                                    OutlinedButton(
                                        onClick = {
                                            val restored = currentSummary.rollback()
                                            scope.launch {
                                                if (restored != null) {
                                                    rollingContextRepository.save(
                                                        conversationId = conversationKey,
                                                        summary = restored,
                                                    )
                                                    summary = restored
                                                    toaster.show("已恢复上一次的摘要", type = ToastType.Success)
                                                }
                                            }
                                        },
                                    ) {
                                        Text("撤销压缩", maxLines = 1, softWrap = false)
                                    }
                                }
                                TextButton(
                                    onClick = { confirmClear = true },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                ) {
                                    Text("清除摘要", maxLines = 1, softWrap = false)
                                }
                            }

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = onDismiss) {
                                    Text("取消", maxLines = 1, softWrap = false)
                                }
                                Button(
                                    onClick = {
                                        val content = editorState.text.toString().trim()
                                        scope.launch {
                                            rollingContextRepository.save(
                                                conversationId = conversationKey,
                                                summary = currentSummary.copy(
                                                    content = content,
                                                    updatedAtMillis = Clock.System.now().toEpochMilliseconds(),
                                                ),
                                            )
                                            toaster.show("已保存摘要", type = ToastType.Success)
                                            onDismiss()
                                        }
                                    },
                                    enabled = editedText.isNotBlank(),
                                ) {
                                    Text("保存", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }

            RikkaConfirmDialog(
                show = confirmClear,
                title = "清除摘要？",
                confirmText = "清除",
                dismissText = "取消",
                onConfirm = {
                    confirmClear = false
                    scope.launch {
                        summaryAdminRepository.clear(conversationKey)
                        toaster.show("已清除摘要", type = ToastType.Success)
                        onDismiss()
                    }
                },
                onDismiss = { confirmClear = false },
            ) {
                Text("删掉这份摘要，AI 会重新看到完整对话原文；聊得够长时会再自动生成一份。")
            }
        }
    }
}
