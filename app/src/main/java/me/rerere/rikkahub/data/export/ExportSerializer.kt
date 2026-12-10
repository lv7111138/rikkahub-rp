package me.rerere.rikkahub.data.export

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import me.rerere.rikkahub.data.model.DelayUntilRecursionSerializer
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.SelectiveLogicSerializer
import me.rerere.rikkahub.utils.toLocalString
import java.time.LocalDateTime
import kotlin.uuid.Uuid

@Serializable
data class ExportData(
    val version: Int = 1,
    val type: String,
    val data: JsonElement
)

interface ExportSerializer<T> {
    val type: String

    fun export(data: T): ExportData
    fun import(context: Context, uri: Uri): Result<T>

    // 获取导出文件名
    fun getExportFileName(data: T): String = "${type}.json"

    // 便捷方法：直接导出为 JSON 字符串
    fun exportToJson(data: T, json: Json = DefaultJson): String {
        return json.encodeToString(ExportData.serializer(), export(data))
    }

    // 读取 URI 内容的便捷方法
    fun readUri(context: Context, uri: Uri): String {
        return context.contentResolver.openInputStream(uri)
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("Failed to read file")
    }

    fun getUriFileName(context: Context, uri: Uri): String? {
        return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex != -1) cursor.getString(nameIndex) else null
            } else null
        }
    }

    companion object {
        val DefaultJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = false
        }
    }
}

object ModeInjectionSerializer : ExportSerializer<PromptInjection.ModeInjection> {
    override val type = "mode_injection"

    override fun getExportFileName(data: PromptInjection.ModeInjection): String {
        return "${data.name.ifEmpty { type }}.json"
    }

    override fun export(data: PromptInjection.ModeInjection): ExportData {
        return ExportData(
            type = type,
            data = ExportSerializer.DefaultJson.encodeToJsonElement(data)
        )
    }

    override fun import(context: Context, uri: Uri): Result<PromptInjection.ModeInjection> {
        return runCatching {
            val json = readUri(context, uri)
            // 首先尝试解析为自己的格式
            tryImportNative(json)
                ?: throw IllegalArgumentException("Unsupported format")
        }
    }

    private fun tryImportNative(json: String): PromptInjection.ModeInjection? {
        return runCatching {
            val exportData = ExportSerializer.DefaultJson.decodeFromString(
                ExportData.serializer(),
                json
            )
            if (exportData.type != type) return null
            ExportSerializer.DefaultJson
                .decodeFromJsonElement<PromptInjection.ModeInjection>(exportData.data)
                .copy(id = Uuid.random())
        }.getOrNull()
    }
}

object LorebookSerializer : ExportSerializer<Lorebook> {
    override val type = "lorebook"

    override fun getExportFileName(data: Lorebook): String {
        return "${data.name.ifEmpty { type }}.json"
    }

    override fun export(data: Lorebook): ExportData {
        return ExportData(
            type = type,
            data = ExportSerializer.DefaultJson.encodeToJsonElement(data)
        )
    }

    override fun import(context: Context, uri: Uri): Result<Lorebook> {
        return runCatching {
            importFromJson(
                json = readUri(context, uri),
                fileName = getUriFileName(context, uri)?.removeSuffix(".json"),
            )
        }
    }

    /**
     * 纯 JSON 入口（不碰 Context/Uri），给单测和"已经拿到文本"的调用方用。
     *
     * 三条分支与 [import] 完全一致：本项目格式 → 酒馆世界书 → 酒馆 Chat Completion 预设。
     */
    fun importFromJson(json: String, fileName: String? = null): Lorebook {
        // 首先尝试解析为自己的格式
        return tryImportNative(json)
        // 然后尝试解析为 SillyTavern 格式
            ?: tryImportSillyTavern(json, fileName)
            // custom: 酒馆 Chat Completion 预设（prompts[] / main_prompt）→ 常驻条目世界书；
            // 解析与落点说明见 TavernPresetImporter.kt（目标仓库此前缺这一支，预设会报 Unsupported format）
            ?: TavernPresetImporter.parseText(
                json,
                fileName.orEmpty(),
            )?.toLorebook()
            ?: throw IllegalArgumentException("Unsupported format")
    }

    private fun tryImportNative(json: String): Lorebook? {
        return runCatching {
            val exportData = ExportSerializer.DefaultJson.decodeFromString(
                ExportData.serializer(),
                json
            )
            if (exportData.type != type) return null
            ExportSerializer.DefaultJson
                .decodeFromJsonElement<Lorebook>(exportData.data)
                .copy(
                    id = Uuid.random(),
                    entries = ExportSerializer.DefaultJson
                        .decodeFromJsonElement<Lorebook>(exportData.data)
                        .entries.map { it.copy(id = Uuid.random()) }
                )
        }.getOrNull()
    }

    private fun tryImportSillyTavern(json: String, fileName: String?): Lorebook? {
        return runCatching {
            val stLorebook = ExportSerializer.DefaultJson.decodeFromString(
                SillyTavernLorebook.serializer(),
                json
            )
            // custom: entries 有默认值，非世界书的 JSON（角色卡 / 预设 / 正则脚本）也会"成功"解码成
            // 零条目的空世界书，导进去就是一本空书。判空让上层格式识别接管（源仓库同样有这一步）
            if (stLorebook.entries.isEmpty()) return null
            Lorebook(
                id = Uuid.random(),
                name = fileName ?: LocalDateTime.now().toLocalString(),
                description = "",
                enabled = true,
                entries = stLorebook.entries.values.map { entry ->
                    val secondaryKeys = entry.keysecondary.filter { it.isNotBlank() }
                    val probability = (entry.probability ?: 100).coerceIn(0, 100)
                    PromptInjection.RegexInjection(
                        id = Uuid.random(),
                        name = entry.comment.orEmpty().ifEmpty { entry.key.firstOrNull().orEmpty() },
                        enabled = !entry.disable,
                        priority = entry.order,
                        position = mapSillyTavernPosition(entry.position),
                        injectDepth = entry.depth,
                        content = entry.content,
                        keywords = entry.key,
                        // custom: 上一轮因为模型没有这些字段而整段丢弃的酒馆字段，现在全部落地
                        secondaryKeys = secondaryKeys,
                        selective = entry.selective ?: secondaryKeys.isNotEmpty(),
                        selectiveLogic = SelectiveLogicSerializer.fromTavernLogic(entry.selectiveLogic),
                        useRegex = entry.useRegex ?: false,
                        caseSensitive = entry.caseSensitive ?: false,
                        matchWholeWords = entry.matchWholeWords ?: false,
                        scanDepth = entry.scanDepth?.takeIf { it > 0 } ?: 4,
                        constantActive = entry.constant,
                        probability = probability,
                        useProbability = entry.useProbability
                            ?: (entry.probability != null && probability != 100),
                        group = entry.group.orEmpty(),
                        groupWeight = entry.groupWeight ?: 100,
                        groupOverride = entry.groupOverride ?: false,
                        inclusionGroup = entry.inclusionGroup.orEmpty(),
                        useGroupScoring = entry.useGroupScoring ?: false,
                        sticky = entry.sticky.intOrZero(),
                        cooldown = entry.cooldown.intOrZero(),
                        delay = entry.delay.intOrZero(),
                        excludeRecursion = entry.excludeRecursion ?: false,
                        preventRecursion = entry.preventRecursion ?: false,
                        delayUntilRecursion = entry.delayUntilRecursion,
                        triggers = entry.triggers.jsonStringList(),
                        displayIndex = entry.displayIndex ?: 0,
                        displayPosition = entry.displayPosition ?: 0,
                        automationId = entry.automationId.orEmpty(),
                        vectorized = entry.vectorized ?: false,
                        matchPersonaDescription = entry.matchPersonaDescription ?: false,
                        matchCharacterDescription = entry.matchCharacterDescription ?: false,
                        matchCharacterPersonality = entry.matchCharacterPersonality ?: false,
                        matchCharacterDepthPrompt = entry.matchCharacterDepthPrompt ?: false,
                        matchScenario = entry.matchScenario ?: false,
                        matchCreatorNotes = entry.matchCreatorNotes ?: false,
                        ignoreBudget = entry.ignoreBudget ?: false,
                    )
                }
            )
        }.getOrNull()
    }

    /**
     * 官方 `world_info_position`：0=before_char 1=after_char 2=ANTop 3=ANBottom 4=atDepth 5=EMTop 6=EMBottom。
     *
     * 与 `PromptInjectionTransformer.mapTavernPosition` 同一套映射：2/3（作者备注位置）本仓库没有
     * 对应锚点，落到 `AT_DEPTH`（用条目自带的 depth）；7（outlet）落到角色卡之后。
     */
    private fun mapSillyTavernPosition(position: Int): InjectionPosition {
        return when (position) {
            0 -> InjectionPosition.BEFORE_CHARACTER
            1 -> InjectionPosition.AFTER_CHARACTER
            2, 3 -> InjectionPosition.AT_DEPTH // ANTop / ANBottom
            4 -> InjectionPosition.AT_DEPTH    // @Depth 模式
            5 -> InjectionPosition.EM_TOP
            6 -> InjectionPosition.EM_BOTTOM
            else -> InjectionPosition.AFTER_CHARACTER // outlet 等
        }
    }

    /** 酒馆时序字段可能是数字/布尔/数字字符串：统一取 Int，认不出按 0。 */
    private fun JsonElement?.intOrZero(): Int {
        val content = (this as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull ?: return 0
        content.toBooleanStrictOrNull()?.let { return if (it) 1 else 0 }
        return content.toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    /** `triggers`：数组或逗号分隔字符串。 */
    private fun JsonElement?.jsonStringList(): List<String> = when (this) {
        is kotlinx.serialization.json.JsonArray -> mapNotNull {
            (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim()
        }.filter { it.isNotEmpty() }

        is kotlinx.serialization.json.JsonPrimitive ->
            contentOrNull?.split(',', '\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

        else -> emptyList()
    }
}

@Serializable
private data class SillyTavernLorebook(
    val entries: Map<String, SillyTavernEntry> = emptyMap(),
)

@Serializable
private data class SillyTavernEntry(
    val key: List<String> = emptyList(),
    val keysecondary: List<String> = emptyList(),
    val content: String = "",
    val comment: String? = null,
    val constant: Boolean = false,
    val selective: Boolean? = null,
    val selectiveLogic: Int = 0,
    val position: Int = 0,
    val order: Int = 100,
    val disable: Boolean = false,
    val depth: Int = 4,
    val scanDepth: Int? = null,
    val caseSensitive: Boolean? = null,
    // custom: 上一轮丢弃的酒馆字段，现在逐字段落地（见 tryImportSillyTavern）
    val matchWholeWords: Boolean? = null,
    val useRegex: Boolean? = null,
    val probability: Int? = null,
    val useProbability: Boolean? = null,
    val group: String? = null,
    val groupWeight: Int? = null,
    val groupOverride: Boolean? = null,
    val inclusionGroup: String? = null,
    val useGroupScoring: Boolean? = null,
    // 时序字段在酒馆里可能是数字/布尔/数字字符串，用 JsonElement 收再统一转 Int
    val sticky: JsonElement? = null,
    val cooldown: JsonElement? = null,
    val delay: JsonElement? = null,
    val excludeRecursion: Boolean? = null,
    val preventRecursion: Boolean? = null,
    // 官方 delay_until_recursion：true/数字层级/字符串都收（宽容序列化器）
    @Serializable(with = DelayUntilRecursionSerializer::class)
    val delayUntilRecursion: Int = 0,
    val triggers: JsonElement? = null,
    val displayIndex: Int? = null,
    val displayPosition: Int? = null,
    val automationId: String? = null,
    val vectorized: Boolean? = null,
    val matchPersonaDescription: Boolean? = null,
    val matchCharacterDescription: Boolean? = null,
    val matchCharacterPersonality: Boolean? = null,
    val matchCharacterDepthPrompt: Boolean? = null,
    val matchScenario: Boolean? = null,
    val matchCreatorNotes: Boolean? = null,
    val ignoreBudget: Boolean? = null,
)
