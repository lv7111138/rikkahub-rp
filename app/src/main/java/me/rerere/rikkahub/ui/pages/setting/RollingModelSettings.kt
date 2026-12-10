package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupScope
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import kotlin.uuid.Uuid

/**
 * 向量召回 / 滚动压缩用的模型（本项目自定义功能）。
 *
 * 这两行原先埋在「显示 → 通用 → 滚动压缩上下文」卡片里，而且外面套着召回开关的门控：
 * 默认关着，所以**默认状态下这两行根本不存在**，用户找不到是必然的。
 * 现在两行无条件渲染（压缩/召回关着也能先选好模型），并抽成可复用的
 * [rollingModelPickerItems] 片段，设置页、独立页共用同一份实现。
 *
 * 开关语义：向量检索总开关是顶层的 `settings.vectorStorageEnabled`（源 Settings.kt:133），
 * 旧字段 `enableVectorRecall` / `vectorEmbeddingMode` 已随「本地哈希向量」路径一起删除。
 *
 * 类型过滤交给上游的 `ModelSelector`：嵌入只列 [ModelType.EMBEDDING]，
 * 精排只列 [ModelType.RERANK]；没有对应模型时给一行「先去提供商里标记类型」的说明。
 */
fun CardGroupScope.rollingModelPickerItems(
    providers: List<ProviderSetting>,
    vectorStorageModelId: Uuid?,
    rerankModelId: Uuid?,
    onVectorStorageModelChange: (Uuid?) -> Unit,
    onRerankModelChange: (Uuid?) -> Unit,
    /** 向量检索总开关是否打开：关着时只提示"选好等开关"，不提示"已生效" */
    embeddingActive: Boolean,
) {
    val models = providers.flatMap { it.models }
    val embeddingModels = models.filter { it.type == ModelType.EMBEDDING }
    val rerankModels = models.filter { it.type == ModelType.RERANK }

    modelSettingRow(
        headline = "嵌入模型（召回用）",
        supporting = if (embeddingActive) {
            "把压缩掉的早期原文按相似度取回时用它。留空＝自动用当前对话的提供商；" +
                "要能选到，得先在提供商里把模型标成「嵌入」"
        } else {
            "现在用「本地」查找，不需要模型；改成「提供商」后这里选中的模型才生效"
        },
        modelId = vectorStorageModelId,
        providers = providers,
        type = ModelType.EMBEDDING,
        onSelect = onVectorStorageModelChange,
    )
    if (embeddingModels.isEmpty()) {
        item(
            headlineContent = { Text("还没有「嵌入」模型") },
            supportingContent = { Text("先去提供商里把某个模型标成「嵌入」，这里才有得选") },
        )
    }

    modelSettingRow(
        headline = "二次挑选模型",
        supporting = "召回结果由它再排一次先后，最相关的几段优先送进去。" +
            "留空＝不排序，直接取最相关的几段",
        modelId = rerankModelId,
        providers = providers,
        type = ModelType.RERANK,
        onSelect = onRerankModelChange,
    )
    if (rerankModels.isEmpty()) {
        item(
            headlineContent = { Text("还没有「精排」模型") },
            supportingContent = { Text("先去提供商里把某个模型标成「精排」") },
        )
    }
}

/** 独立成卡片的版本（独立页用）：标题写明这两行是「向量召回 / 精排模型」 */
@Composable
fun RollingModelPickerCard(
    providers: List<ProviderSetting>,
    vectorStorageModelId: Uuid?,
    rerankModelId: Uuid?,
    onVectorStorageModelChange: (Uuid?) -> Unit,
    onRerankModelChange: (Uuid?) -> Unit,
    embeddingActive: Boolean,
    modifier: Modifier = Modifier,
) {
    CardGroup(
        modifier = modifier,
        title = { Text("向量召回 / 精排模型") },
    ) {
        rollingModelPickerItems(
            providers = providers,
            vectorStorageModelId = vectorStorageModelId,
            rerankModelId = rerankModelId,
            onVectorStorageModelChange = onVectorStorageModelChange,
            onRerankModelChange = onRerankModelChange,
            embeddingActive = embeddingActive,
        )
    }
}

/**
 * 「向量 / 精排模型」独立页：抽屉菜单与设置首页都能直达。
 *
 * 存在的理由只有一个——让「嵌入模型在哪选」这个问题有一个能一步点到的答案，
 * 不用先猜到「显示 → 通用」里去找。开关（滚动压缩 / 向量召回）仍在通用页。
 */
@Composable
fun RollingModelSettingsPage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("向量召回用的模型") },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    text = "压缩把早期对话收成摘要后，用这里的模型把相关原文召回回来。" +
                        "两个都可以先选好，开关打开就直接生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                RollingModelPickerCard(
                    providers = settings.providers,
                    vectorStorageModelId = settings.vectorStorageModelId,
                    rerankModelId = settings.rerankModelId,
                    onVectorStorageModelChange = { modelId ->
                        vm.updateSettings { latest -> latest.copy(vectorStorageModelId = modelId) }
                    },
                    onRerankModelChange = { modelId ->
                        vm.updateSettings { latest -> latest.copy(rerankModelId = modelId) }
                    },
                    // 向量检索总开关（源 vectorStorageEnabled）：没有"本地哈希向量"这条来源了，
                    // 嵌入模型一律走设置里选的/自动回退的 EMBEDDING 模型
                    embeddingActive = settings.vectorStorageEnabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Text(
                    text = "开关在「设置 → 偏好设置 → 通用」的「滚动压缩上下文 / 向量召回」里。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
