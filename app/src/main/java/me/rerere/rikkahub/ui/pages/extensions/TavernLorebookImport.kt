package me.rerere.rikkahub.ui.pages.extensions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.card.TavernFileImporter
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.ui.toast.ToasterState
import org.koin.compose.koinInject

/**
 * 世界书分页的导入按钮（世界书 / 预设 / 本项目导出，判型见 `TavernJsonDetector`）。
 *
 * 和上游的 `rememberImporter` 分开的原因：那个只认 [me.rerere.rikkahub.data.export.LorebookSerializer]，
 * 拿不到「这份 JSON 其实是预设 / 角色卡」的信息，也就给不出「落到了哪里」的提示。
 *
 * 预设里带正则脚本时会弹一次选择框问「加到哪个助手」——不再自动新建一张角色卡：
 * 玩家往往已经有角色卡，只想把这个预设的正则挂上去。
 */
@Stable
class TavernLorebookImportState internal constructor(private val launchPicker: () -> Unit) {
    fun importFromFile() = launchPicker()
}

@Composable
fun rememberTavernLorebookImporter(toaster: ToasterState): TavernLorebookImportState {
    val context = LocalContext.current
    // 导入要写 DataStore：用 AppScope 而不是 rememberCoroutineScope，
    // 用户导完立刻离开设置页也不会把落库协程取消掉（同一坑见 data/card/TavernAssistantImport.kt）
    val scope: AppScope = koinInject()
    val settingsStore: SettingsStore = koinInject()
    val settingsState by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<TavernFileImporter.PendingPreset?>(null) }
    var decision by remember { mutableStateOf<CompletableDeferred<TavernFileImporter.RegexTarget?>?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            TavernFileImporter.importLorebookFile(
                context = context,
                uri = uri,
                toaster = toaster,
                askRegexTarget = { preset ->
                    if (preset.regexCount == 0) {
                        TavernFileImporter.RegexTarget.Skip
                    } else {
                        val deferred = CompletableDeferred<TavernFileImporter.RegexTarget?>()
                        pending = preset
                        decision = deferred
                        deferred.await() ?: TavernFileImporter.RegexTarget.Skip
                    }
                },
            )
        }
    }

    val current = pending
    if (current != null) {
        RegexTargetDialog(
            preset = current,
            assistants = settingsState.assistants,
            onPick = { target ->
                pending = null
                decision?.complete(target)
                decision = null
            },
        )
    }

    return remember(launcher) {
        TavernLorebookImportState { launcher.launch(arrayOf("*/*")) }
    }
}

/**
 * 「这些正则加到哪个助手」：列出现有助手，另给「新建一个」与「不导入正则」两个出口。
 * 世界书本身无论选哪个都会导入。
 */
@Composable
private fun RegexTargetDialog(
    preset: TavernFileImporter.PendingPreset,
    assistants: List<Assistant>,
    onPick: (TavernFileImporter.RegexTarget?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onPick(null) },
        title = { Text("这个预设自带 ${preset.regexCount} 条正则") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "世界书「${preset.name}」会照常导入。正则要挂到哪张角色卡上？",
                    style = MaterialTheme.typography.bodyMedium,
                )
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(assistants, key = { it.id.toString() }) { assistant ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onPick(
                                        TavernFileImporter.RegexTarget.Existing(
                                            assistantId = assistant.id,
                                            name = assistant.name,
                                        )
                                    )
                                }
                                .padding(vertical = 10.dp),
                        ) {
                            Text(assistant.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = if (assistant.regexes.isEmpty()) {
                                    "还没有正则"
                                } else {
                                    "已有 ${assistant.regexes.size} 条正则"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(TavernFileImporter.RegexTarget.NewAssistant) }) {
                Text("新建角色卡")
            }
        },
        dismissButton = {
            TextButton(onClick = { onPick(null) }) { Text("只导世界书") }
        },
    )
}
