package me.rerere.rikkahub.data.card

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.export.LorebookSerializer
import me.rerere.rikkahub.data.export.TavernPresetImporter
import me.rerere.ui.toast.ToastType
import me.rerere.ui.toast.ToasterState
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import kotlin.uuid.Uuid

/**
 * 「导入文件」入口的统一落地器：世界书 / 预设 / 本项目自己的世界书导出。
 *
 * 世界书页（`PromptPage` 的世界书分页）与角色卡页各有一个导入按钮，两个按钮读同一份
 * JSON 时应该得到同一个结论 —— 判型统一走 [TavernJsonDetector]，本文件只负责**落库 + 提示**。
 *
 * ## 各判型的落点
 * - [TavernJsonKind.TAVERN_WORLDBOOK] / [TavernJsonKind.FENGYUE_WORLDBOOK]
 *   → [StandaloneWorldbookImporter]（全局世界书）；
 * - [TavernJsonKind.PRESET] → 提示词进全局世界书，正则进「按预设新建的助手」
 *   （本项目正则只有 `Assistant.regexes` 一个落点，没有全局正则分组）；
 * - [TavernJsonKind.CHARACTER_CARD] → 不在这里导，提示去助手页的角色卡入口；
 * - [TavernJsonKind.OTHER] → 退到 [LorebookSerializer]（本项目自己的 `{"type":"lorebook"}` 导出）。
 *
 * 纯解析在 [TavernPresetImporter] / [StandaloneWorldbookImporter]，可在 JVM 单测里直接跑；
 * 本文件因为要写 DataStore，只做编排。
 */
object TavernFileImporter : KoinComponent {

    /**
     * 导入用户选中的文件。
     *
     * @param fallbackName 文件里没写名字时用的书名（一般是文件名）
     */
    suspend fun importLorebookFile(
        context: Context,
        uri: Uri,
        toaster: ToasterState,
        fallbackName: String? = null,
        /**
         * 预设里带正则时，交给 UI 问「这些正则加到哪个助手」。
         * 返回 null 表示不导入正则（只导世界书）。
         */
        askRegexTarget: (suspend (PendingPreset) -> RegexTarget?)? = null,
    ) {
        try {
            val fileName = (fallbackName ?: LorebookSerializer.getUriFileName(context, uri))
                ?.removeSuffix(".json")
                ?.removeSuffix(".JSON")
                ?.trim()
                .orEmpty()
            val text = readText(context, uri)
                ?: run {
                    toaster.show("读不到文件内容", ToastType.Error)
                    return
                }
            val json = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            val kind = json?.let(TavernJsonDetector::detect)

            // 「世界书 + 正则」装在同一份 JSON 里（酒馆里很常见：书跟着预设一起导出）。
            // 判型会把它当成预设（有 regex_scripts 容器），于是书被丢掉——这里先拦下来，
            // 书照常导入，正则照旧让玩家选落点。
            if (json != null && hasWorldbookEntries(json) && hasRegexScripts(json)) {
                val book = StandaloneWorldbookImporter.parse(json, fileName)
                val preset = TavernPresetImporter.parse(json, fallbackName = fileName)
                if (book != null && book.entries.isNotEmpty()) {
                    val regexes = preset?.regexes.orEmpty()
                    // 只有真的解析出正则才问落点；解析不出（文件只是世界书）就照常只导书
                    val target = if (preset == null || regexes.isEmpty()) {
                        RegexTarget.Skip
                    } else {
                        askRegexTarget?.invoke(PendingPreset(preset, fileName)) ?: RegexTarget.Skip
                    }
                    importWorldbookWithRegex(book, regexes, target, toaster)
                    return
                }
            }

            when (kind) {
                TavernJsonKind.TAVERN_WORLDBOOK,
                TavernJsonKind.FENGYUE_WORLDBOOK -> {
                    // 复用独立世界书导入：它自己解析、落库并 toast 条数
                    importStandaloneWorldbookIfAny(
                        json = requireNotNull(json),
                        bookName = fileName,
                        toaster = toaster,
                    )
                }

                TavernJsonKind.PRESET -> {
                    val preset = TavernPresetImporter.parse(requireNotNull(json), fallbackName = fileName)
                    if (preset == null) {
                        toaster.show("这个文件里没有可导入的设定或正则规则", ToastType.Warning)
                        return
                    }
                    val target = askRegexTarget?.invoke(PendingPreset(preset, fileName))
                        ?: RegexTarget.Skip
                    applyPreset(PendingPreset(preset, fileName), target, toaster)
                }

                TavernJsonKind.CHARACTER_CARD -> toaster.show(
                    message = "这是角色卡，不能当世界书导入。" +
                        "请到 设置 → 助手 → 新建助手（或助手详情）→ 导入角色卡。",
                    type = ToastType.Warning,
                )

                TavernJsonKind.OTHER, null -> importNative(context, uri, toaster)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            exception.printStackTrace()
            toaster.show(exception.message ?: "导入失败", ToastType.Error)
        }
    }

    /** 「导入预设」：提示词 → 全局世界书；正则 → 按预设新建的助手。 */
    /** 预设里的正则要落到哪里：由玩家决定，不再是「自动新建一张角色卡」。 */
    sealed interface RegexTarget {
        /** 加到已有助手（角色卡）的消息正则里 */
        data class Existing(val assistantId: Uuid, val name: String) : RegexTarget
        /** 新建一张角色卡承载这些正则（老行为，保留为显式选项） */
        data object NewAssistant : RegexTarget
        /** 正则不导入，只导世界书 */
        data object Skip : RegexTarget
    }

    /** 解析出来的预设：正文导入前先问一次正则落点。 */
    class PendingPreset(
        internal val preset: TavernPresetImporter.ParsedPreset,
        internal val fileName: String,
    ) {
        val name: String get() = preset.name
        val promptCount: Int get() = preset.prompts.size
        val regexCount: Int get() = preset.regexes.size
    }

    /**
     * 只解析、不落库：世界书导入前要先问「正则放哪个助手」，
     * 解析结果交给 UI 弹选择框，再由 [applyPreset] 真正写入。
     */
    suspend fun parsePresetFile(context: Context, uri: Uri): PendingPreset? {
        val text = readText(context, uri) ?: return null
        val json = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val fileName = LorebookSerializer.getUriFileName(context, uri)
            ?.removeSuffix(".json")?.removeSuffix(".JSON")?.trim().orEmpty()
        val preset = TavernPresetImporter.parse(json, fallbackName = fileName) ?: return null
        return PendingPreset(preset, fileName)
    }

    /** 按玩家选定的落点写入世界书与正则。 */
    suspend fun applyPreset(
        pending: PendingPreset,
        regexTarget: RegexTarget,
        toaster: ToasterState,
    ) {
        val preset = pending.preset
        val store: SettingsStore = get()
        var bookName = preset.name
        var assistantName = ""
        store.update { settings ->
            bookName = uniqueName(preset.name, settings.lorebooks.map { it.name })
            val lorebook = preset.toLorebook().copy(name = bookName)
            val next = settings.copy(lorebooks = settings.lorebooks + lorebook)
            when (regexTarget) {
                // 选中的角色卡：挂上正则，并直接打开这本世界书（不用再去手动勾一次）
                is RegexTarget.Existing -> next.copy(
                    assistants = next.assistants.map { assistant ->
                        if (assistant.id == regexTarget.assistantId) {
                            assistant.copy(
                                regexes = (assistant.regexes + preset.regexes).distinctBy { it.id },
                                lorebookIds = assistant.lorebookIds + lorebook.id,
                            )
                        } else {
                            assistant
                        }
                    },
                )
                RegexTarget.NewAssistant -> {
                    assistantName = uniqueName(preset.name, next.assistants.map { it.name })
                    next.copy(
                        assistants = next.assistants + preset.toAssistant().copy(
                            name = assistantName,
                            // 新建的角色卡同样默认打开这本世界书
                            lorebookIds = setOf(lorebook.id),
                        ),
                    )
                }
                RegexTarget.Skip -> next
            }
        }

        toaster.show(
            message = buildString {
                append("已导入预设「$bookName」：提示词 ${pending.promptCount} 条 → ${TavernImportLanding.LOREBOOK.path}")
                when (regexTarget) {
                    is RegexTarget.Existing -> append("；正则 ${pending.regexCount} 条 → 助手「${regexTarget.name}」的消息正则")
                    RegexTarget.NewAssistant -> append("；正则 ${pending.regexCount} 条 → 新助手「$assistantName」的消息正则")
                    RegexTarget.Skip -> append("；正则未导入")
                }
                append("。")
            },
            type = ToastType.Success,
        )
    }

    /** 本项目自己的世界书导出（`{"version":1,"type":"lorebook",...}`）。 */
    private suspend fun importNative(
        context: Context,
        uri: Uri,
        toaster: ToasterState,
    ) {
        LorebookSerializer.import(context, uri)
            .onSuccess { book ->
                val store: SettingsStore = get()
                var name = book.name
                store.update { settings ->
                    name = uniqueName(book.name, settings.lorebooks.map { it.name })
                    settings.copy(lorebooks = settings.lorebooks + book.copy(name = name))
                }
                toaster.show("已导入世界书「$name」→ ${TavernImportLanding.LOREBOOK.path}", ToastType.Success)
            }
            .onFailure { error ->
                toaster.show(
                    message = error.message ?: "导入失败（不是世界书，也不是预设）",
                    type = ToastType.Error,
                )
            }
    }


    private fun hasWorldbookEntries(json: JsonObject): Boolean =
        json["entries"] is kotlinx.serialization.json.JsonObject ||
            json["entries"] is kotlinx.serialization.json.JsonArray

    private fun hasRegexScripts(json: JsonObject): Boolean {
        if (json["regex_scripts"] is kotlinx.serialization.json.JsonArray) return true
        val extensions = json["extensions"] as? JsonObject
        return extensions?.get("regex_scripts") is kotlinx.serialization.json.JsonArray
    }

    /**
     * 同一份文件里既有世界书又有正则：书进全局世界书，正则按玩家选的落点挂上去，
     * 并把这本书直接绑到那张卡上（否则导完还得手动打开一次）。
     */
    private suspend fun importWorldbookWithRegex(
        book: StandaloneWorldbookImporter.ParsedBook,
        regexes: List<me.rerere.rikkahub.data.model.AssistantRegex>,
        regexTarget: RegexTarget,
        toaster: ToasterState,
    ) {
        val store: SettingsStore = get()
        var bookName = book.name
        var assistantName = ""
        var imported = 0
        store.update { settings ->
            val lorebook = me.rerere.rikkahub.data.model.Lorebook(
                id = Uuid.random(),
                name = uniqueName(book.name, settings.lorebooks.map { it.name }),
                description = book.description,
                enabled = true,
                entries = book.entries,
            )
            bookName = lorebook.name
            imported = lorebook.entries.size
            val next = settings.copy(lorebooks = settings.lorebooks + lorebook)
            when (regexTarget) {
                is RegexTarget.Existing -> next.copy(
                    assistants = next.assistants.map { assistant ->
                        if (assistant.id == regexTarget.assistantId) {
                            assistant.copy(
                                regexes = (assistant.regexes + regexes).distinctBy { it.id },
                                lorebookIds = assistant.lorebookIds + lorebook.id,
                            )
                        } else {
                            assistant
                        }
                    },
                )
                RegexTarget.NewAssistant -> {
                    assistantName = uniqueName(book.name, next.assistants.map { it.name })
                    next.copy(
                        assistants = next.assistants + me.rerere.rikkahub.data.model.Assistant(
                            name = assistantName,
                            regexes = regexes,
                            lorebookIds = setOf(lorebook.id),
                        ),
                    )
                }
                RegexTarget.Skip -> next
            }
        }
        toaster.show(
            message = buildString {
                append("已导入世界书「$bookName」$imported 条条目")
                when (regexTarget) {
                    is RegexTarget.Existing -> append("；正则 ${regexes.size} 条 → 助手「${regexTarget.name}」")
                    RegexTarget.NewAssistant -> append("；正则 ${regexes.size} 条 → 新助手「$assistantName」")
                    RegexTarget.Skip -> if (regexes.isNotEmpty()) append("；正则未导入") else Unit
                }
                append("。")
            },
            type = ToastType.Success,
        )
    }

    private suspend fun readText(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
    }

    /** 同名时补「（2）」，不覆盖已有条目。 */
    private fun uniqueName(base: String, existingNames: List<String>): String {
        val name = base.ifBlank { TavernPresetImporter.DEFAULT_PRESET_NAME }
        if (name !in existingNames) return name
        var index = 2
        while ("$name（$index）" in existingNames) index++
        return "$name（$index）"
    }
}
