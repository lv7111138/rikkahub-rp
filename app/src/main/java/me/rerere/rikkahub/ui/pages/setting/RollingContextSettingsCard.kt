package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_COMPRESS_PROMPT
import me.rerere.rikkahub.data.ai.prompts.editableCompressPrompt
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.ai.context.DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS
import me.rerere.rikkahub.data.ai.context.MIN_ROLLING_CONTEXT_THRESHOLD_TOKENS
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.switchItem
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

private const val THRESHOLD_STEP_TOKENS = 4_000
private const val MAX_THRESHOLD_TOKENS = 512_000
private const val MIN_RECALL_TOP_K = 1
private const val MAX_RECALL_TOP_K = 10

/**
 * 滚动压缩上下文的设置卡片（本项目自定义功能）。
 *
 * 阈值只按 token 估算，跟模型目录里的 contextLength 无关：
 * 那个值经常过时，按它折算会在错误的数字上提前压缩。
 *
 * 压缩用的模型与提示词（[compressModelId] / [compressPrompt]）是扩展规范口径的两项独立旋钮：
 * 模型留空 = 回落到该对话的聊天模型；提示词是四栏档案，支持 `{target_tokens}` 等占位符。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RollingContextSettingsCard(
    displaySetting: DisplaySetting,
    onUpdate: (DisplaySetting) -> Unit,
    vectorStorageEnabled: Boolean = false,
    vectorStorageThreshold: Float = 0.25f,
    vectorStorageScanDepth: Int = 2,
    onVectorStorageEnabledChange: (Boolean) -> Unit = {},
    onVectorStorageThresholdChange: (Float) -> Unit = {},
    onVectorStorageScanDepthChange: (Int) -> Unit = {},
    providers: List<ProviderSetting> = emptyList(),
    embeddingModelId: Uuid? = null,
    rerankModelId: Uuid? = null,
    onEmbeddingModelChange: (Uuid?) -> Unit = {},
    onRerankModelChange: (Uuid?) -> Unit = {},
    compressModelId: Uuid? = null,
    onCompressModelChange: (Uuid?) -> Unit = {},
    compressPrompt: String = DEFAULT_COMPRESS_PROMPT,
    onCompressPromptChange: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var editingPrompt by remember { mutableStateOf(false) }
    CardGroup(modifier = modifier) {
        switchItem(
            checked = displaySetting.enableRollingContextSummary,
            onCheckedChange = { onUpdate(displaySetting.copy(enableRollingContextSummary = it)) },
            supportingContent = {
                Text(
                    "对话变长时，自动将早期记录浓缩为摘要发送给 AI，把省下的上下文空间留给新对话。" +
                        "聊天窗口中仍会完整保留所有原文，摘要也会随对话推进自动更新。"
                )
            },
            headlineContent = { Text("滚动压缩上下文") },
        )
        if (displaySetting.enableRollingContextSummary) {
            formItem(
                headlineContent = { Text("触发阈值") },
                supportingContent = {
                    Text(
                        "当上下文长度接近此数值时自动触发压缩；" +
                            "以 4K 为步进，最高 512K。"
                    )
                },
                trailingContent = {
                    CardGroupValue(formatTokenBudget(displaySetting.rollingContextThresholdTokens))
                },
            ) {
                Slider(
                    value = displaySetting.rollingContextThresholdTokens.toFloat(),
                    onValueChange = { value ->
                        onUpdate(
                            displaySetting.copy(
                                rollingContextThresholdTokens = normalizeThreshold(value),
                            )
                        )
                    },
                    valueRange = MIN_ROLLING_CONTEXT_THRESHOLD_TOKENS.toFloat()..MAX_THRESHOLD_TOKENS.toFloat(),
                    steps = (MAX_THRESHOLD_TOKENS - MIN_ROLLING_CONTEXT_THRESHOLD_TOKENS) / THRESHOLD_STEP_TOKENS - 1,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            modelSettingRow(
                headline = "压缩模型",
                supporting = "负责提炼前情摘要与设定摘要的模型。留空则默认使用当前对话的聊天模型，建议选择上下文窗口大且费用较低的模型。",
                modelId = compressModelId,
                providers = providers,
                type = ModelType.CHAT,
                onSelect = onCompressModelChange,
            )
            item(
                onClick = { editingPrompt = true },
                headlineContent = { Text("压缩提示词") },
                supportingContent = {
                    Text("自定义摘要的提炼规则、格式与篇幅要求。")
                },
                trailingContent = { CardGroupValue("编辑") },
            )
        }
        // ---- 向量召回（压缩后被摘要覆盖的原文，按相似度取回） ----
        switchItem(
            checked = vectorStorageEnabled,
            onCheckedChange = onVectorStorageEnabledChange,
            supportingContent = {
                Text("开启滚动压缩后，根据当前对话自动检索被摘要替代的早期原文片段，将最相关的细节一并附带给 AI，防止遗忘关键设定。")
            },
            headlineContent = { Text("向量召回") },
        )
        if (vectorStorageEnabled) {
            formItem(
                headlineContent = { Text("相似度阈值") },
                supportingContent = {
                    Text("只有语义相关度达到此阈值的历史片段才会被召回。调低可扩大检索范围，调高则只保留最精准的细节。")
                },
                trailingContent = { CardGroupValue("${(vectorStorageThreshold * 100).roundToInt()}%") },
            ) {
                Slider(
                    value = vectorStorageThreshold,
                    onValueChange = { v -> onVectorStorageThresholdChange((v * 100).roundToInt() / 100f) },
                    valueRange = 0.05f..0.95f,
                    steps = 17,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            formItem(
                headlineContent = { Text("检索用的最近消息数") },
                supportingContent = { Text("取最近几条对话内容作为检索依据，条数越多越能结合近期语境进行匹配。") },
                trailingContent = { CardGroupValue("${vectorStorageScanDepth} 条") },
            ) {
                Slider(
                    value = vectorStorageScanDepth.toFloat(),
                    onValueChange = { v -> onVectorStorageScanDepthChange(v.roundToInt().coerceIn(1, 20)) },
                    valueRange = 1f..20f,
                    steps = 18,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (vectorStorageEnabled) {
            modelSettingRow(
                headline = "嵌入模型（召回用）",
                supporting = "用于将早期原文切块并转换为向量索引。留空则自动使用当前服务商下标注为「嵌入」的模型。",
                modelId = embeddingModelId,
                providers = providers,
                type = ModelType.EMBEDDING,
                onSelect = onEmbeddingModelChange,
            )
            modelSettingRow(
                headline = "精排模型",
                supporting = "对初步召回的历史片段进行二次重排，进一步筛选出最贴合的内容。留空则跳过精排，直接按向量相似度取用。",
                modelId = rerankModelId,
                providers = providers,
                type = ModelType.RERANK,
                onSelect = onRerankModelChange,
            )
        }
    }

    if (editingPrompt) {
        var draft by remember(compressPrompt) { mutableStateOf(editableCompressPrompt(compressPrompt)) }
        ModalBottomSheet(
            onDismissRequest = { editingPrompt = false },
            modifier = Modifier.imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("压缩提示词", style = MaterialTheme.typography.titleMedium)
                Text(
                    "可用的替换标记：{target_tokens} 目标长度、{locale} 语言。待压缩的对话记录会自动附带，无需手动填写；" +
                        "保存后从下一次压缩开始生效，已经存下来的摘要不会被改写。",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 200.dp, max = 420.dp),
                    textStyle = MaterialTheme.typography.bodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = { draft = editableCompressPrompt(DEFAULT_COMPRESS_PROMPT) }) { Text("恢复默认") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { editingPrompt = false }) { Text("取消") }
                    TextButton(
                        onClick = {
                            val cleaned = editableCompressPrompt(draft)
                                .ifBlank { editableCompressPrompt(DEFAULT_COMPRESS_PROMPT) }
                            onCompressPromptChange(cleaned)
                            editingPrompt = false
                        },
                    ) { Text("保存") }
                }
            }
        }
    }
}

/** 按 4K 取整，0/负数回退默认值（和 `effectiveRollingContextThreshold` 的容错口径一致） */
internal fun normalizeThreshold(value: Float): Int {
    val rounded = (value / THRESHOLD_STEP_TOKENS).roundToInt() * THRESHOLD_STEP_TOKENS
    return when {
        rounded < MIN_ROLLING_CONTEXT_THRESHOLD_TOKENS -> DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS
        rounded > MAX_THRESHOLD_TOKENS -> MAX_THRESHOLD_TOKENS
        else -> rounded
    }
}

internal fun normalizeTopK(value: Float): Int =
    value.roundToInt().coerceIn(MIN_RECALL_TOP_K, MAX_RECALL_TOP_K)

/**
 * token 预算统一按 K 后缀显示。
 *
 * 滑块取值是 4K 的整数倍，`tokens / 1000` 就够；这里再兜一下非 4K 倍数的历史数据：
 * 512_000 → "512K"、32_000 → "32K"、14_500 → "14.5K"，不会把一长串数字原样甩给用户。
 */
internal fun formatTokenBudget(tokens: Int): String {
    if (tokens < 1_000) return tokens.toString()
    val k = tokens / 1_000.0
    return if (k == k.toLong().toDouble()) "${k.toLong()}K" else String.format(Locale.ROOT, "%.1fK", k)
}
