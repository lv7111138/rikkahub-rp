package me.rerere.rikkahub.ui.pages.assistant.detail.taverncard

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.File01
import me.rerere.hugeicons.stroke.ImageAdd01
import me.rerere.hugeicons.stroke.Refresh
import me.rerere.hugeicons.stroke.Upload01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.card.TavernCardDataParser
import me.rerere.rikkahub.data.card.TavernCardExporter
import me.rerere.rikkahub.data.card.TavernCardJson
import me.rerere.rikkahub.data.model.TavernCharacterData
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType

/**
 * 角色卡导出 / 重新导入区块。
 *
 * 源仓库的角色卡面板只放了一个「导出」按钮（`TavernCharacterCard.kt:192-205`，
 * `onExport` 回调），真正的导出实现在 `utils/CardExporter.kt` + 宿主的 `ExportDialog`。
 * 本仓库没有那个宿主对话框，所以把导出做成这一页里的常驻区块：
 *
 * - **导出 V3 JSON**：官方最新 spec（`assets` / `group_only_greetings` 都在）；
 * - **导出 V2 JSON**：老工具兼容；
 * - **导出 PNG（内嵌）**：先选一张图，当前卡写进它的 tEXt 块；
 * - **写回已有 PNG**：选一张已经内嵌卡的 PNG，把当前字段替换进去（真替换旧块）；
 * - **重新导入覆盖当前卡**：选 JSON 或 PNG，解析成结构化字段后整卡替换。
 *
 * 所有写文件都走 SAF（`CreateDocument`），不依赖存储权限。
 */
@Composable
fun CardExportSection(
    data: TavernCharacterData,
    helperName: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()

    var pendingJson by remember { mutableStateOf<String?>(null) }
    var pendingFileName by remember { mutableStateOf("") }
    var pendingPngBytes by remember { mutableStateOf<ByteArray?>(null) }

    // 导出 JSON：先建文件，回调里写文本
    val createJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val json = pendingJson
        pendingJson = null
        if (uri == null || json == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = TavernCardExporter.writeText(context, uri, json)
            toaster.show(
                message = if (ok) {
                    context.getString(R.string.tavern_export_success)
                } else {
                    context.getString(R.string.tavern_export_failed, "write")
                },
                type = if (ok) ToastType.Success else ToastType.Error,
            )
        }
    }

    // 导出 PNG：先建文件，回调里写字节
    val createPngLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val bytes = pendingPngBytes
        pendingPngBytes = null
        if (uri == null || bytes == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = TavernCardExporter.writeBytes(context, uri, bytes)
            toaster.show(
                message = if (ok) {
                    context.getString(R.string.tavern_export_success)
                } else {
                    context.getString(R.string.tavern_export_failed, "write")
                },
                type = if (ok) ToastType.Success else ToastType.Error,
            )
        }
    }

    // 选一张图 → 立刻转成「内嵌卡数据的 PNG 字节」→ 再让用户选保存位置
    val pickImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = TavernCardExporter.buildCardPng(context, uri, data)
            if (bytes == null) {
                toaster.show(
                    message = context.getString(R.string.tavern_export_failed, "image"),
                    type = ToastType.Error,
                )
                return@launch
            }
            pendingPngBytes = bytes
            createPngLauncher.launch(pendingFileName)
        }
    }

    // 选一张已内嵌卡的 PNG → 把当前字段写回去
    val pickExistingPngLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = TavernCardExporter.exportIntoExistingPng(context, uri, data)
            if (bytes == null) {
                toaster.show(
                    message = context.getString(R.string.tavern_export_failed, "png"),
                    type = ToastType.Error,
                )
                return@launch
            }
            pendingPngBytes = bytes
            createPngLauncher.launch(pendingFileName)
        }
    }

    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.tavern_export_title)) }) {
        item(
            onClick = {
                pendingJson = TavernCardJson.pretty(TavernCardJson.buildV3(data))
                pendingFileName = "${data.safeFileName(helperName)}_v3.json"
                createJsonLauncher.launch(pendingFileName)
            },
            leadingContent = { IconSlot(HugeIcons.File01) },
            headlineContent = { Text(stringResource(R.string.tavern_export_json_v3)) },
            supportingContent = { Text(stringResource(R.string.tavern_export_json_v3_desc)) },
        )
        item(
            onClick = {
                pendingJson = TavernCardJson.pretty(TavernCardJson.buildV2(data))
                pendingFileName = "${data.safeFileName(helperName)}_v2.json"
                createJsonLauncher.launch(pendingFileName)
            },
            leadingContent = { IconSlot(HugeIcons.File01) },
            headlineContent = { Text(stringResource(R.string.tavern_export_json_v2)) },
            supportingContent = { Text(stringResource(R.string.tavern_export_json_v2_desc)) },
        )
        item(
            onClick = {
                pendingFileName = "${data.safeFileName(helperName)}.png"
                pickImageLauncher.launch("image/*")
            },
            leadingContent = { IconSlot(HugeIcons.ImageAdd01) },
            headlineContent = { Text(stringResource(R.string.tavern_export_png)) },
            supportingContent = { Text(stringResource(R.string.tavern_export_png_desc)) },
        )
        item(
            onClick = {
                pendingFileName = "${data.safeFileName(helperName)}.png"
                pickExistingPngLauncher.launch(arrayOf("image/png"))
            },
            leadingContent = { IconSlot(HugeIcons.Upload01) },
            headlineContent = { Text(stringResource(R.string.tavern_export_png_replace)) },
            supportingContent = { Text(stringResource(R.string.tavern_export_png_replace_desc)) },
        )
    }
}

/**
 * 重新导入：把另一张卡的结构化字段整张覆盖到当前助手。
 *
 * 只替换 `tavernData`；助手名 / 模型 / 提示词摊平结果一律不动
 * （摊平那是导入时的事，重导入不该悄悄改助手设置）。
 */
@Composable
fun CardReimportSection(
    onReplace: (TavernCharacterData) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<TavernCharacterData?>(null) }

    val pickLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val json = TavernCardExporter.readCardJson(context, uri)
            val parsed = json?.let { TavernCardDataParser.parseText(it) }
            if (parsed == null) {
                toaster.show(
                    message = context.getString(R.string.tavern_import_unsupported),
                    type = ToastType.Error,
                )
                return@launch
            }
            pending = parsed
        }
    }

    CardGroup(modifier = modifier) {
        item(
            onClick = { pickLauncher.launch(arrayOf("application/json", "image/png")) },
            leadingContent = { IconSlot(HugeIcons.Refresh) },
            headlineContent = { Text(stringResource(R.string.tavern_import_action)) },
            supportingContent = { Text(stringResource(R.string.tavern_import_action_desc)) },
        )
    }

    pending?.let { card ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.tavern_import_confirm)) },
            text = {
                Column {
                    Text(stringResource(R.string.tavern_import_confirm_desc))
                    Text(
                        text = "${card.name} · ${card.spec.removePrefix("chara_card_").uppercase()}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onReplace(card)
                        toaster.show(
                            message = context.getString(R.string.tavern_import_success, card.name),
                            type = ToastType.Success,
                        )
                        pending = null
                    },
                ) { Text(stringResource(R.string.tavern_import_confirm_action)) }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/** 列表项前的图标（`CardGroup` 的 leadingContent 统一外观）。 */
@Composable
private fun IconSlot(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
        tint = MaterialTheme.colorScheme.primary,
    )
}

/** 文件名：卡名优先，去掉路径分隔符等非法字符，空则用助手名。 */
private fun TavernCharacterData.safeFileName(fallback: String): String {
    val base = name.ifBlank { fallback }.ifBlank { "character" }
    return base.replace(Regex("""[\\/:*?"<>|]"""), "_").take(60)
}

