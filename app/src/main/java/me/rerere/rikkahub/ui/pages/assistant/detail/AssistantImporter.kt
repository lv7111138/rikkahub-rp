package me.rerere.rikkahub.ui.pages.assistant.detail

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import me.rerere.ui.toast.ToastType
import me.rerere.ui.toast.ToasterState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.components.ui.AutoAIIcon
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.utils.jsonPrimitiveOrNull
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.card.ExtendedTavernCardImporter
import me.rerere.rikkahub.data.card.importAssistantWithCharacterBook
import me.rerere.rikkahub.data.card.TavernCardDataParser
import me.rerere.rikkahub.data.card.TavernJsonDetector
import me.rerere.rikkahub.data.card.TavernJsonKind
import me.rerere.rikkahub.data.export.TavernPresetImporter
import me.rerere.rikkahub.data.card.importPresetAsAssistant
import me.rerere.rikkahub.data.card.importStandaloneWorldbookIfAny
import me.rerere.rikkahub.data.card.importTavernAssistant
import me.rerere.rikkahub.data.card.rethrowIfCancellation
import me.rerere.rikkahub.data.export.LorebookSerializer
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.data.card.TavernCardAvatar
import me.rerere.rikkahub.data.card.TavernCardPngReader
import me.rerere.rikkahub.data.card.asObjectOrNull
import org.koin.compose.koinInject

@Composable
fun AssistantImporter(
    modifier: Modifier = Modifier,
    onUpdate: (Assistant) -> Unit,
) {
    // custom: 导入正则后 toast 上的「去查看」跳到这个助手的「提示词」页（消息正则在那里）
    val navController = LocalNavController.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier,
    ) {
        SillyTavernImporter(
            onImport = onUpdate,
            onOpenRegex = { assistant -> navController.navigate(Screen.AssistantPrompt(id = assistant.id.toString())) },
        )
    }
}

@Composable
private fun SillyTavernImporter(
    onImport: (Assistant) -> Unit,
    onOpenRegex: ((Assistant) -> Unit)? = null,
) {
    val context = LocalContext.current
    val filesManager: FilesManager = koinInject()
    // custom: 用 AppScope 而不是 rememberCoroutineScope —— 导入最后会回调 onImport 关掉
    // 「新建助手」面板，面板一离开组合，remember 出来的 scope 就会被 Compose 取消
    // （`The coroutine scope left the composition`），落库/提示全部中断并弹成导入失败
    val scope: AppScope = koinInject()
    val toaster = LocalToaster.current
    var isLoading by remember { mutableStateOf(false) }

    val jsonPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            isLoading = true
            scope.launch {
                try {
                    runCatching {
                        importAssistantFromUri(
                            context = context,
                            uri = uri,
                            onImport = onImport,
                            toaster = toaster,
                            filesManager = filesManager,
                            onOpenRegex = onOpenRegex,
                        )
                    }.onFailure { exception ->
                        // 取消（离开组合 / 退出 App）不是导入失败，别把它 toast 出来
                        exception.rethrowIfCancellation()
                        exception.printStackTrace()
                        toaster.show(exception.message ?: context.getString(R.string.assistant_importer_import_failed))
                    }
                } finally {
                    isLoading = false
                }
            }
        }
    }

    val pngPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            isLoading = true
            scope.launch {
                try {
                    runCatching {
                        importAssistantFromUri(
                            context = context,
                            uri = uri,
                            onImport = onImport,
                            toaster = toaster,
                            filesManager = filesManager,
                            onOpenRegex = onOpenRegex,
                        )
                    }.onFailure { exception ->
                        // 取消（离开组合 / 退出 App）不是导入失败，别把它 toast 出来
                        exception.rethrowIfCancellation()
                        exception.printStackTrace()
                        toaster.show(exception.message ?: context.getString(R.string.assistant_importer_import_failed))
                    }
                } finally {
                    isLoading = false
                }
            }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = {
                pngPickerLauncher.launch(arrayOf("image/png"))
            },
            enabled = !isLoading
        ) {
            AutoAIIcon(name = "tavern", modifier = Modifier.padding(end = 8.dp))
            Text(text = if (isLoading) stringResource(R.string.assistant_importer_importing) else stringResource(R.string.assistant_importer_import_tavern_png))
        }

        OutlinedButton(
            onClick = {
                jsonPickerLauncher.launch(arrayOf("application/json"))
            },
            enabled = !isLoading
        ) {
            AutoAIIcon(name = "tavern", modifier = Modifier.padding(end = 8.dp))
            Text(text = if (isLoading) stringResource(R.string.assistant_importer_importing) else stringResource(R.string.assistant_importer_import_tavern_json))
        }
    }
}

// region Parsing Strategy

private interface TavernCardParser {
    val specName: String
    fun parse(context: Context, json: JsonObject, background: String?): Assistant
}

private class CharaCardV2Parser : TavernCardParser {
    override val specName: String = "chara_card_v2"

    override fun parse(context: Context, json: JsonObject, background: String?): Assistant {
        // custom: `?.jsonObject` 挡不住「字段存在但值是 JSON null」（会抛 JsonNull is not a JsonObject），改用安全版
        val data = json["data"].asObjectOrNull() ?: error(context.getString(R.string.assistant_importer_missing_data_field))
        val name = data["name"]?.jsonPrimitiveOrNull?.contentOrNull
            ?: error(context.getString(R.string.assistant_importer_missing_name_field))
        val firstMessage = data["first_mes"]?.jsonPrimitiveOrNull?.contentOrNull
        val system = data["system_prompt"]?.jsonPrimitiveOrNull?.contentOrNull
        val description = data["description"]?.jsonPrimitiveOrNull?.contentOrNull
        val personality = data["personality"]?.jsonPrimitiveOrNull?.contentOrNull
        val scenario = data["scenario"]?.jsonPrimitiveOrNull?.contentOrNull

        val prompt = buildString {
            appendLine("You are roleplaying as $name.")
            appendLine()
            if (!system.isNullOrBlank()) {
                appendLine(system)
                appendLine()
            }
            appendLine("## Description of the character")
            appendLine(description ?: "Empty")
            appendLine()
            appendLine("## Personality of the character")
            appendLine(personality ?: "Empty")
            appendLine()
            appendLine("## Scenario")
            append(scenario ?: "Empty")
        }

        return Assistant(
            name = name,
            presetMessages = if (firstMessage != null) listOf(UIMessage.assistant(firstMessage)) else emptyList(),
            systemPrompt = prompt,
            background = background,
            // custom: 本地 PNG 优先，其次平台给的远程头像（chub 的 data.avatar 是 CDN URL），都不行才退回默认头像
            avatar = TavernCardAvatar.resolve(background, data["avatar"]?.jsonPrimitiveOrNull?.contentOrNull),
        )
    }
}

private class CharaCardV3Parser : TavernCardParser {
    override val specName: String = "chara_card_v3"

    override fun parse(context: Context, json: JsonObject, background: String?): Assistant {
        // custom: `?.jsonObject` 挡不住「字段存在但值是 JSON null」（会抛 JsonNull is not a JsonObject），改用安全版
        val data = json["data"].asObjectOrNull() ?: error(context.getString(R.string.assistant_importer_missing_data_field))
        val name = data["name"]?.jsonPrimitiveOrNull?.contentOrNull ?: error(context.getString(R.string.assistant_importer_missing_name_field))
        val description = data["description"]?.jsonPrimitiveOrNull?.contentOrNull
        val firstMessage = data["first_mes"]?.jsonPrimitiveOrNull?.contentOrNull
        val system = data["system_prompt"]?.jsonPrimitiveOrNull?.contentOrNull
        val personality = data["personality"]?.jsonPrimitiveOrNull?.contentOrNull
        val scenario = data["scenario"]?.jsonPrimitiveOrNull?.contentOrNull

        val prompt = buildString {
            appendLine("You are roleplaying as $name.")
            appendLine()
            if (!system.isNullOrBlank()) {
                appendLine(system)
                appendLine()
            }
            appendLine("## Description of the character")
            appendLine(description ?: "Empty")
            appendLine()
            appendLine("## Personality of the character")
            appendLine(personality ?: "Empty")
            appendLine()
            appendLine("## Scenario")
            append(scenario ?: "Empty")
        }

        return Assistant(
            name = name,
            presetMessages = if (firstMessage != null) listOf(UIMessage.assistant(firstMessage)) else emptyList(),
            systemPrompt = prompt,
            background = background,
            // custom: 本地 PNG 优先，其次平台给的远程头像（chub 的 data.avatar 是 CDN URL），都不行才退回默认头像
            avatar = TavernCardAvatar.resolve(background, data["avatar"]?.jsonPrimitiveOrNull?.contentOrNull),
        )
    }
}

private val TAVERN_PARSERS: Map<String, TavernCardParser> = listOf(
    CharaCardV2Parser(),
    CharaCardV3Parser()
).associateBy { it.specName }

private fun parseAssistantFromJson(
    context: Context,
    json: JsonObject,
    background: String?,
): Assistant {
    // custom: 上游不认的格式（V1 平铺卡 / 缺 spec 的 v2 变体 / 风月卡 / 对话导出）在这里兜住；
    // 标准 v2/v3 返回 null，继续走下面的上游解析器（实现见 data/card/ExtendedTavernCardImporter.kt）
    ExtendedTavernCardImporter.parseUnsupported(json, background)?.let { return it }

    val spec = json["spec"]?.jsonPrimitive?.contentOrNull
        ?: error(context.getString(R.string.assistant_importer_missing_spec_field))
    val parser = TAVERN_PARSERS[spec] ?: error(context.getString(R.string.assistant_importer_unsupported_spec, spec))
    return parser.parse(context = context, json = json, background = background)
}

// endregion

private suspend fun importAssistantFromUri(
    context: Context,
    uri: Uri,
    onImport: (Assistant) -> Unit,
    toaster: ToasterState,
    filesManager: FilesManager,
    onOpenRegex: ((Assistant) -> Unit)? = null,
) {
    try {
        val mime = withContext(Dispatchers.IO) { filesManager.getFileMimeType(uri) }
        val (jsonString, backgroundStr) = withContext(Dispatchers.IO) {
            when (mime) {
                "image/png" -> {
                    // custom: 先走扩展解析（ccv3 / iTXt / 无括号 chara），认不出再退回上游实现
                    val result = TavernCardPngReader.readCardBase64(context, uri)
                    result.map { base64Data ->
                        val json = String(Base64.decode(base64Data, Base64.DEFAULT))
                        val bg = filesManager.createChatFilesByContents(listOf(uri)).first().toString()
                        json to bg
                    }.getOrElse { throw it }
                }

                "application/json" -> {
                    val json = context.contentResolver.openInputStream(uri)?.bufferedReader()
                        .use { it?.readText() }
                        ?: error(context.getString(R.string.assistant_importer_read_json_failed))
                    json to null
                }

                else -> error(context.getString(R.string.assistant_importer_unsupported_file_type, mime ?: "unknown"))
            }
        }
        val json = Json.parseToJsonElement(jsonString).jsonObject
        val fileName = LorebookSerializer.getUriFileName(context, uri)?.removeSuffix(".json").orEmpty()
        // custom: 判型收敛在一处（data/card/TavernJsonKind.kt）。世界书 / 预设 / 角色卡
        // 三个落点都从这里分叉，别再各写一套规则
        when (TavernJsonDetector.detect(json)) {
            // 世界书（酒馆 entries / 风月 world_book）直接导成全局世界书并提示条数，
            // 不再按角色卡解析出一个只有名字的空助手（字段映射见 StandaloneWorldbookImporter.kt）
            TavernJsonKind.TAVERN_WORLDBOOK, TavernJsonKind.FENGYUE_WORLDBOOK -> {
                importStandaloneWorldbookIfAny(json = json, bookName = fileName, toaster = toaster)
                return
            }

            // 酒馆预设（prompts[] / 旧版 main_prompt）：提示词 → 系统提示词、正则 → 消息正则。
            // 旧代码在这里按 V1 平铺卡处理（顶层有 name），或落到 LorebookSerializer 被判成空书
            TavernJsonKind.PRESET -> {
                val preset = TavernPresetImporter.parse(json, fallbackName = fileName)
                if (preset != null) {
                    importPresetAsAssistant(preset = preset, onImport = onImport, toaster = toaster)
                    return
                }
            }

            TavernJsonKind.CHARACTER_CARD, TavernJsonKind.OTHER -> Unit
        }
        // 本项目增量：结构化角色卡字段（V1/V2/V3 全字段 + 内嵌 character_book + extensions 原文）
        // 一并存进 Assistant.tavernData。systemPrompt / presetMessages 的摊平结果一个字都不动，
        // 老卡（解析不出结构时）原样返回（解析与字段映射见 data/card/TavernCardDataParser.kt）
        val assistant = TavernCardDataParser.applyTo(
            assistant = parseAssistantFromJson(context = context, json = json, background = backgroundStr),
            json = json,
        )
        // 顺序固定为「合并正则 → 卡里的 character_book 落库 → 提示 → 最后 onImport（关面板）」，
        // 见 data/card/TavernAssistantImport.kt：调换顺序会撞上 rememberCoroutineScope 的取消
        importTavernAssistant(
            assistant = assistant,
            json = json,
            persist = { merged ->
                // custom: 卡里的 character_book 一并导成世界书并挂到这个助手
                // （实现与字段映射见 data/card/CardCharacterBookImporter.kt）
                importAssistantWithCharacterBook(assistant = merged, json = json, toaster = toaster)
            },
            notify = { merged, regexCount ->
                notifyRegexImported(
                    assistant = merged,
                    regexCount = regexCount,
                    toaster = toaster,
                    onOpenRegex = onOpenRegex,
                )
            },
            onImport = onImport,
        )
    } catch (exception: CancellationException) {
        // 组合离开 / 退出 App 时的取消不是导入失败（旧代码把它当 Exception 弹 toast，
        // 用户看到的就是 `rememberCoroutineScope left the composition`）
        throw exception
    } catch (exception: Exception) {
        exception.printStackTrace()
        toaster.show(
            message = exception.message ?: context.getString(R.string.assistant_importer_import_failed),
            type = ToastType.Error
        )
    }
}
