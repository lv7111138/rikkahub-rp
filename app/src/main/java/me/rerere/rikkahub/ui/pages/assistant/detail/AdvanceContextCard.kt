package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.rikkahub.data.ai.OracleService
import me.rerere.rikkahub.data.ai.prompts.AdvanceContextDigest
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel

/**
 * 助手提示词页里的「设定摘要」卡片（本项目移植件）。
 *
 * 摘要跟着助手走（存进 `Assistant.advanceContextSnippet`，上游 Assistant 是 JSON，
 * 加字段带默认值即可，老数据读出来是空串 = 没摘要），所以入口放在这一页。
 *
 * 两档粒度用 FilterChip：精简（800~1500 字）/ 忠于原文（只删写作格式与技巧）。
 * 两档都**删掉写作技巧与输出格式**，因为那些会盖掉剧情辅助系功能的 JSON 契约。
 */
@Composable
fun AdvanceContextCard(
    assistant: Assistant,
    onUpdate: (Assistant) -> Unit,
    oracleService: OracleService,
) {
    var showDialog by remember { mutableStateOf(false) }

    CardGroup {
        formItem(
            leadingContent = { CardGroupIcon(icon = HugeIcons.Sparkles) },
            headlineContent = { Text("设定摘要") },
            supportingContent = {
                Text(
                    if (assistant.advanceContextSnippet.isBlank()) {
                        "还没有摘要。小剧场、小助手、参谋都要用它：" +
                            "不先生成，这些功能多半会生成失败。"
                    } else {
                        "${assistant.advanceContextSnippet.length} 字 · 点开可改或重新生成"
                    }
                )
            },
            trailingContent = {
                FilledTonalButton(onClick = { showDialog = true }) {
                    Text(if (assistant.advanceContextSnippet.isBlank()) "生成" else "查看")
                }
            },
        ) {
            Text(
                "内容是把这个角色卡的设定和它启用的世界书浓缩成一段。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showDialog) {
        AdvanceDigestDialog(
            assistant = assistant,
            oracleService = oracleService,
            onDismiss = { showDialog = false },
            onSave = {
                onUpdate(assistant.copy(advanceContextSnippet = it))
                showDialog = false
            },
        )
    }
}

@Composable
private fun AdvanceDigestDialog(
    assistant: Assistant,
    oracleService: OracleService,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var draft by remember(assistant.advanceContextSnippet) {
        mutableStateOf(assistant.advanceContextSnippet)
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(AdvanceContextDigest.Mode.COMPACT) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("设定摘要") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "把这个助手的设定和它启用的世界书浓缩成一段，给小剧场这些功能用。" +
                        "写作技巧和格式要求不会带进去，带了容易生成失败。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ConnectedChoiceButtons(
                    options = AdvanceContextDigest.Mode.entries,
                    selected = mode,
                    onSelect = { if (!busy) mode = it },
                    minHeight = 38.dp,
                ) { option, selected ->
                    ConnectedChoiceLabel(
                        text = when (option) {
                            AdvanceContextDigest.Mode.COMPACT -> "精简 800~1500 字"
                            AdvanceContextDigest.Mode.FIDELITY -> "忠于原文 · 只删格式"
                        },
                        selected = selected,
                    )
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 300.dp),
                    label = { Text("摘要内容") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    error = null
                    busy = true
                    scope.launch {
                        oracleService.generateAdvanceContextDigest(assistant.id, mode)
                            .onSuccess { draft = it }
                            .onFailure { error = it.message ?: "生成失败" }
                        busy = false
                    }
                },
            ) { Text(if (busy) "生成中…" else "AI 生成") }
            TextButton(enabled = !busy, onClick = { onSave(draft) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
        },
    )
}
