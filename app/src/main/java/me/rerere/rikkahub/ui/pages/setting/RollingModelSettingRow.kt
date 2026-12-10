package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.ui.components.ai.ModelSelector
import me.rerere.rikkahub.ui.components.ui.CardGroupScope
import kotlin.uuid.Uuid

/**
 * 设置卡片里的「模型选择」行（本项目自定义功能）。
 *
 * 走上游现成的 [ModelSelector]：点开就是模型列表，按 [type] 过滤，只能选对应类型的模型。
 * 右侧的叉清空即「留空」——嵌入留空表示跟随当前对话提供商的嵌入模型，精排留空表示关闭精排。
 */
fun CardGroupScope.modelSettingRow(
    headline: String,
    supporting: String,
    modelId: Uuid?,
    providers: List<ProviderSetting>,
    type: ModelType,
    onSelect: (Uuid?) -> Unit,
) = formItem(
    headlineContent = { Text(headline) },
    supportingContent = { Text(supporting) },
) {
    ModelSelector(
        modelId = modelId,
        providers = providers,
        type = type,
        modifier = Modifier.fillMaxWidth(),
        allowClear = true,
        // 清空时上游回调的是 Model()（随机 id，必然不在提供商里），按「留空」处理
        onSelect = { model ->
            onSelect(providers.firstNotNullOfOrNull { provider -> provider.models.find { it.id == model.id } }?.id)
        },
    )
}
