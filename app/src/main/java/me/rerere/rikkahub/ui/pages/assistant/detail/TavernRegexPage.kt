package me.rerere.rikkahub.ui.pages.assistant.detail

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.FileExport
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.export.parseTavernRegexScriptsJson
import me.rerere.rikkahub.data.export.serializeTavernRegexScripts
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.assistant.detail.tavernregex.TavernRegexScriptCard
import me.rerere.rikkahub.ui.pages.setting.SettingVM
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.toast.ToastType
import org.koin.androidx.compose.koinViewModel
import kotlin.uuid.Uuid

/**
 * 「消息正则」集中管理页（路由 `Screen.TavernRegex(id)`）。
 *
 * 从扩展规范 `ui/pages/setting/TavernRegexPage.kt:349-428`（按助手分组那一段）搬过来：
 * 每个助手一张卡 → 展开后是该助手的正则列表（折叠条目卡 / 全开开关 / 新增 / 导入 / 导出）。
 *
 * 与源的三处差异，都是有意的：
 * 1. **没有「全局正则分组」**：源里 `Settings.regexGroups` + `RegexGroup` + `RegexGroupSource`
 *    那一套（自定义/预设文件夹）目标仓库没有模型，本轮不引入（属独立评审的新功能）。
 *    源 :99-120 / :212-339 / :432-480 的文件夹段整段跳过。
 * 2. **签名带 id**：目标的占位页是 `TavernRegexPage(id: String)`，`id` 是助手 id，
 *    只用来**默认展开**那张助手卡（空串 = 全收起），页面本身仍然是「全部助手」视图。
 * 3. **多了导入/导出**：源页只有「导入」（追加到某个助手/分组）；这里补了「导出」，
 *    写出的 JSON 是官方 `regex_scripts` 数组，能被酒馆「导入脚本」直接读回
 *    （映射见 `data/export/TavernRegexJson.kt`）。
 *
 * 条目卡是**本仓库自有实现**（`tavernregex/TavernRegexScriptCard.kt`），不动
 * `AssistantPromptPage.kt` 里那张 `private` 卡，避免和上游 rebase 冲突。
 */
@Composable
fun TavernRegexPage(id: String) {
    val vm: SettingVM = koinViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val importedMsg = stringResource(R.string.assistant_page_regex_imported)
    val importFailedMsg = stringResource(R.string.assistant_page_regex_import_failed)
    val importErrorMsg = stringResource(R.string.tavern_regex_import_error)
    val importDuplicateMsg = stringResource(R.string.tavern_regex_import_duplicate)
    val exportDoneMsg = stringResource(R.string.tavern_regex_export_done)
    val exportFailedMsg = stringResource(R.string.tavern_regex_export_failed)

    // id 是助手 id：默认展开那张卡，空串/解析失败就全收起
    var expandedCards by remember(id) {
        mutableStateOf(runCatching { setOf(Uuid.parse(id)) }.getOrDefault(emptySet()))
    }
    var expandedRegexes by remember { mutableStateOf(emptySet<Uuid>()) }
    var importTargetId by remember { mutableStateOf<Uuid?>(null) }
    var exportTargetId by remember { mutableStateOf<Uuid?>(null) }

    // 只回写 regexes：助手其它字段以 settings 里的最新值为准，避免整卡覆盖
    fun applyRegexes(targetId: Uuid, regexes: List<AssistantRegex>) {
        vm.updateSettings { current ->
            current.copy(
                assistants = current.assistants.map { assistant ->
                    if (assistant.id == targetId) assistant.copy(regexes = regexes) else assistant
                },
            )
        }
    }

    fun importInto(targetId: Uuid, text: String) {
        val parsed = parseTavernRegexScriptsJson(text)
        if (parsed.isEmpty()) {
            toaster.show(importFailedMsg, ToastType.Warning)
            return
        }
        val assistant = settings.assistants.find { it.id == targetId } ?: return
        // 按内容去重：同一份文件导入两次不会翻倍
        val existing = assistant.regexes.map { "${it.name}\u0000${it.findRegex}\u0000${it.replaceString}" }.toSet()
        val fresh = parsed.filter { "${it.name}\u0000${it.findRegex}\u0000${it.replaceString}" !in existing }
        if (fresh.isEmpty()) {
            toaster.show(importDuplicateMsg, ToastType.Info)
            return
        }
        applyRegexes(targetId, assistant.regexes + fresh)
        toaster.show(importedMsg.format(fresh.size), ToastType.Success)
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val targetId = importTargetId
        importTargetId = null
        if (uri == null || targetId == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { context.readText(uri) }
            }
            result.onSuccess { importInto(targetId, it) }
                .onFailure { toaster.show(importErrorMsg.format(it.message), ToastType.Error) }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val targetId = exportTargetId
        exportTargetId = null
        if (uri == null || targetId == null) return@rememberLauncherForActivityResult
        val assistant = settings.assistants.find { it.id == targetId } ?: return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = serializeTavernRegexScripts(assistant.regexes)
                    context.writeText(uri, text)
                }
            }
            result.onSuccess {
                toaster.show(exportDoneMsg.format(assistant.regexes.size), ToastType.Success)
            }.onFailure {
                toaster.show(exportFailedMsg.format(it.message), ToastType.Error)
            }
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.setting_page_tavern_regex)) },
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
            contentPadding = innerPadding + PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("regexIntro") {
                CardGroup(modifier = Modifier.padding(horizontal = 8.dp)) {
                    formItem {
                        Text(
                            text = stringResource(R.string.tavern_regex_intro),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (settings.assistants.isEmpty()) {
                item("regexEmpty") {
                    CardGroup(modifier = Modifier.padding(horizontal = 8.dp)) {
                        formItem { Text(stringResource(R.string.tavern_regex_empty)) }
                    }
                }
            }

            items(settings.assistants, key = { it.id }) { assistant ->
                val expanded = assistant.id in expandedCards
                CardGroup(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    title = {
                        Text(assistant.name.ifBlank { stringResource(R.string.extension_content_unnamed) })
                    },
                ) {
                    item(
                        onClick = {
                            expandedCards = if (expanded) {
                                expandedCards - assistant.id
                            } else {
                                expandedCards + assistant.id
                            }
                        },
                        headlineContent = { Text(stringResource(R.string.assistant_page_regex_title)) },
                        supportingContent = {
                            Text(stringResource(R.string.tavern_regex_card_count, assistant.regexes.size))
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (assistant.regexes.isNotEmpty()) {
                                    // 半开状态照抄源仓库：不是「全开」就显示关
                                    Switch(
                                        checked = assistant.regexes.all { it.enabled },
                                        onCheckedChange = { enabled ->
                                            applyRegexes(
                                                assistant.id,
                                                assistant.regexes.map { it.copy(enabled = enabled) },
                                            )
                                        },
                                    )
                                }
                                ItemActionMenu(
                                    actions = listOf(
                                        ItemAction(
                                            text = stringResource(R.string.assistant_page_regex_export),
                                            icon = HugeIcons.FileExport,
                                            enabled = assistant.regexes.isNotEmpty(),
                                        ) {
                                            exportTargetId = assistant.id
                                            exportLauncher.launch(assistant.exportFileName())
                                        },
                                    ),
                                )
                                val arrowRotation by animateFloatAsState(
                                    targetValue = if (expanded) 180f else 0f,
                                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                                )
                                Icon(
                                    imageVector = HugeIcons.ArrowDown01,
                                    contentDescription = null,
                                    modifier = Modifier.rotate(arrowRotation),
                                )
                            }
                        },
                    )

                    if (expanded) {
                        assistant.regexes.forEachIndexed { index, regex ->
                            formItem {
                                TavernRegexScriptCard(
                                    regex = regex,
                                    regexes = assistant.regexes,
                                    index = index,
                                    count = assistant.regexes.size,
                                    expanded = regex.id in expandedRegexes,
                                    onExpandedChange = { open ->
                                        expandedRegexes = if (open) {
                                            expandedRegexes + regex.id
                                        } else {
                                            expandedRegexes - regex.id
                                        }
                                    },
                                    onUpdate = { applyRegexes(assistant.id, it) },
                                    onDuplicate = {
                                        val copy = regex.copy(id = Uuid.random())
                                        val next = assistant.regexes.toMutableList()
                                            .apply { add(index + 1, copy) }
                                        applyRegexes(assistant.id, next)
                                        expandedRegexes = expandedRegexes + copy.id
                                    },
                                    onMoveUp = if (index > 0) {
                                        {
                                            applyRegexes(
                                                assistant.id,
                                                assistant.regexes.moved(from = index, to = index - 1),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onMoveDown = if (index < assistant.regexes.lastIndex) {
                                        {
                                            applyRegexes(
                                                assistant.id,
                                                assistant.regexes.moved(from = index, to = index + 1),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }

                        formItem {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SectionAddButton(
                                    onClick = {
                                        val newRegex = AssistantRegex(id = Uuid.random())
                                        applyRegexes(assistant.id, assistant.regexes + newRegex)
                                        expandedRegexes = expandedRegexes + newRegex.id
                                    },
                                )
                                IconButton(
                                    onClick = {
                                        importTargetId = assistant.id
                                        importLauncher.launch(arrayOf("*/*"))
                                    },
                                ) {
                                    Icon(
                                        imageVector = HugeIcons.FileImport,
                                        contentDescription = stringResource(R.string.assistant_page_regex_import),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 列表内移动一项（上移/下移按钮用；拖拽排序没有移植，源页也没有）。 */private fun List<AssistantRegex>.moved(from: Int, to: Int): List<AssistantRegex> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/** 导出文件的建议名：助手名 + -regex-scripts.json（非法文件名字符替换成下划线）。 */
private fun Assistant.exportFileName(): String {
    val base = name.ifBlank { id.toString() }
        .replace(Regex("""[\\/:*?"<>|]"""), "_")
    return "$base-regex-scripts.json"
}

private fun Context.readText(uri: android.net.Uri): String =
    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        ?: error("empty file")

private fun Context.writeText(uri: android.net.Uri, text: String) {
    val stream = contentResolver.openOutputStream(uri) ?: error("cannot open output")
    stream.bufferedWriter().use { it.write(text) }
}
