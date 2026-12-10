package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.TavernAsset
import me.rerere.rikkahub.data.model.TavernBookEntry
import me.rerere.rikkahub.data.model.TavernCharacterData
import me.rerere.rikkahub.data.model.TavernEmbeddedBook

/**
 * 角色卡 JSON → [TavernCharacterData]（结构化角色卡字段）。
 *
 * ## 为什么要有这个文件
 * 目标仓库的角色卡导入把卡「摊平」进 `Assistant.systemPrompt` / `presetMessages` 之后就把结构丢了，
 * 于是 `description` / `personality` / `scenario` / `mes_example` / `creator_notes` /
 * `post_history_instructions` / `alternate_greetings` 全部只剩在提示词正文里，
 * 宏引擎只能把它们降级成空串（见 `docs/PORT_NOTES.md`）。
 * 这里按源仓库的字段映射把结构**同时**存进 `Assistant.tavernData`，
 * 摊平行为原样保留（`systemPrompt` / `presetMessages` 一个字都不改），老卡不受影响。
 *
 * ## 字段映射的依据（逐个对照源仓库实现，不自己发明字段）
 * - V2: `AssistantImporter.parseV2Card`（源仓库第 887~945 行）
 * - V3: `AssistantImporter.parseV3Card`（第 949~1005 行）
 * - 内嵌世界书: `parseEmbeddedBook` / `parseEntriesArray` / `parseEntriesMap` /
 *   `applyEntryExtensions`（第 1057~1230 行）
 * - V1（上游不认，只有本地/目标仓库的 `ExtendedTavernCardImporter` 认）：
 *   沿用源仓库 `flattenV1Card`（第 871~885 行）的字段清单后再走 V2 映射
 *
 * ## 不放进来的东西
 * - `spec_version` 之外的顶层字段（`talkativeness` / `fav`）只按源仓库的做法并进
 *   `extensions`，不单独立字段；
 * - 头像/背景（源仓库走 `resolveCardAvatar`，目标仓库走 `TavernCardAvatar`，与本解析无关）；
 * - 正则脚本（源仓库 `extractCardRegexScripts` 从 `extensionsRaw` 里再取一次；
 *   目标仓库已有 `TavernRegexScriptImporter.parseFromJson` 在导入时并进 `Assistant.regexes`，
 *   这里只在 `extensionsRaw` 里**无损**保留原文，不重复造第二套语义）。
 */
object TavernCardDataParser {

    /**
     * 解析一张卡。
     *
     * @return null 表示「这不是酒馆角色卡」（风月卡 / 对话导出 / 认不出的格式），
     *         调用方应保持原有导入结果不动。
     */
    fun parse(json: JsonObject): TavernCharacterData? {
        val format = runCatching { ExtendedTavernCardImporter.detect(json) }.getOrNull() ?: return null
        return when (format) {
            TavernCardFormat.V2 -> parseV2(json, spec = "chara_card_v2")
            TavernCardFormat.V3 -> parseV3(json)
            TavernCardFormat.V1 -> parseV1(json)
            TavernCardFormat.FENGYUE, TavernCardFormat.CONVERSATION_EXPORT -> null
        }
    }

    /** 直接给一段 JSON 文本（PNG 里挖出来的也是文本）。 */
    fun parseText(text: String): TavernCharacterData? {
        val json = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        return parse(json)
    }

    /**
     * 把结构字段挂到助手身上。
     *
     * 只填 `tavernData`，别的字段一个都不碰——摊平结果保持导入原样。
     * 解析不出结构时原样返回（老卡 / 非酒馆卡的导入结果与移植前完全一致）。
     */
    fun applyTo(assistant: Assistant, json: JsonObject): Assistant {
        val data = parse(json) ?: return assistant
        return assistant.copy(tavernData = data)
    }

    // ==================== 三种 spec ====================

    /** V1：字段平铺在顶层（源仓库 `flattenV1Card` 的字段清单）。 */
    private fun parseV1(json: JsonObject): TavernCharacterData =
        parseDataObject(flattenV1Card(json), spec = "chara_card_v1", root = json)

    private fun parseV2(json: JsonObject, spec: String): TavernCharacterData {
        val data = json.asObjectOrNull("data") ?: return emptyData(spec)
        return parseDataObject(data, spec = spec, root = json)
    }

    private fun parseV3(json: JsonObject): TavernCharacterData {
        val data = json.asObjectOrNull("data") ?: return emptyData("chara_card_v3")
        val extensionsObj = data.asObjectOrNull("extensions")
        return parseDataObject(data, spec = "chara_card_v3", root = json).copy(
            assets = parseAssets(data["assets"] as? JsonArray),
            groupOnlyGreetings = parseStringArray(data["group_only_greetings"]),
            nickname = data.stringOrNull("nickname") ?: "",
            creatorNotesMultilingual = data["creator_notes_multilingual"]?.toString() ?: "",
            source = parseStringArray(data["source"]),
            creationDate = data["creation_date"]?.toString() ?: "",
            modificationDate = data["modification_date"]?.toString() ?: "",
            extensionsRaw = extensionsObj?.toString() ?: "",
            embeddedBook = parseEmbeddedBook(data.asObjectOrNull("character_book")),
        )
    }

    /**
     * V2/V3 共用的 `data` 映射（源仓库两份 `parseV2Card` / `parseV3Card` 的交集部分）。
     *
     * `root` 只用来取 `spec_version`（它在卡的最外层，不在 `data` 里）。
     */
    private fun parseDataObject(
        data: JsonObject,
        spec: String,
        root: JsonObject,
    ): TavernCharacterData {
        // 官方兼容：V2 顶层 talkativeness/fav 归入 data.extensions（源仓库同款），原始结构保持无损
        val mergedExtensions = data.asObjectOrNull("extensions")?.toMutableMap() ?: mutableMapOf()
        (root["talkativeness"] as? JsonPrimitive)?.let { mergedExtensions.putIfAbsent("talkativeness", it) }
        (root["fav"] as? JsonPrimitive)?.let { mergedExtensions.putIfAbsent("fav", it) }
        val mergedExtensionsRaw = if (mergedExtensions.isEmpty()) "" else JsonObject(mergedExtensions).toString()
        val extensionsObj = data.asObjectOrNull("extensions")

        return TavernCharacterData(
            spec = spec,
            specVersion = root.stringOrNull("spec_version") ?: "",
            name = data.stringOrNull("name") ?: "",
            description = data.stringOrNull("description") ?: "",
            personality = data.stringOrNull("personality") ?: "",
            scenario = data.stringOrNull("scenario") ?: "",
            firstMessage = data.stringOrNull("first_mes") ?: "",
            alternateGreetings = parseStringArray(data["alternate_greetings"]),
            mesExample = data.stringOrNull("mes_example") ?: "",
            systemPrompt = data.stringOrNull("system_prompt") ?: "",
            creator = data.stringOrNull("creator") ?: "",
            creatorNotes = data.stringOrNull("creator_notes") ?: "",
            characterVersion = data.stringOrNull("character_version") ?: "",
            tags = parseStringArray(data["tags"]),
            postHistoryInstructions = data.stringOrNull("post_history_instructions") ?: "",
            extensions = parseExtensions(if (mergedExtensions.isEmpty()) null else JsonObject(mergedExtensions)),
            extensionsRaw = mergedExtensionsRaw,
            depthPrompt = parseDepthPromptText(extensionsObj),
            depthPromptDepth = parseDepthPromptDepth(extensionsObj),
            depthPromptRole = parseDepthPromptRole(extensionsObj),
            embeddedBook = parseEmbeddedBook(data.asObjectOrNull("character_book")),
        )
    }

    /** 认得出格式但缺 `data`：给一份空结构（字段全默认，宏取到空串而不是崩）。 */
    private fun emptyData(spec: String): TavernCharacterData = TavernCharacterData(spec = spec)

    /**
     * V1 卡：字段平铺在顶层，包装成 V2 的 `data` 结构。
     * V1 的 embeddings 也归一为 character_book 以复用解析。
     *
     * 照抄源仓库 `flattenV1Card`。
     */
    private fun flattenV1Card(json: JsonObject): JsonObject {
        val fields = listOf(
            "name", "description", "personality", "scenario", "first_mes",
            "mes_example", "system_prompt", "creator", "creator_notes",
            "character_version", "tags", "post_history_instructions",
        )
        val data = buildMap<String, JsonElement> {
            fields.forEach { f -> json[f]?.let { put(f, it) } }
            json["alternate_greetings"]?.let { put("alternate_greetings", it) }
            // V1 世界书字段名是 character_embdings（官方拼写就是错的，照抄）
            (json["character_book"] ?: json["character_embdings"])?.let { put("character_book", it) }
            json["extensions"]?.let { put("extensions", it) }
        }
        return JsonObject(data)
    }

    // ==================== 字段小工具（源仓库同名函数） ====================

    private fun parseStringArray(element: JsonElement?): List<String> {
        val arr = element as? JsonArray ?: return emptyList()
        return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it.isNotBlank() }
    }

    private fun parseExtensions(obj: JsonObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        return obj.entries.associate { (k, v) -> k to ((v as? JsonPrimitive)?.contentOrNull ?: v.toString()) }
    }

    /** 官方深度提示（extensions.depth_prompt）解析 */
    private fun parseDepthPrompt(obj: JsonObject?): JsonObject? {
        if (obj == null) return null
        return try {
            (obj["depth_prompt"] as? JsonObject) ?: runCatching {
                (obj["depth_prompt"]?.let { (it as? JsonPrimitive)?.contentOrNull }?.let {
                    Json.parseToJsonElement(it)
                } as? JsonObject)
            }.getOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun parseDepthPromptText(obj: JsonObject?): String =
        parseDepthPrompt(obj)?.stringOrNull("prompt") ?: ""

    private fun parseDepthPromptDepth(obj: JsonObject?): Int =
        parseDepthPrompt(obj)?.stringOrNull("depth")?.toIntOrNull() ?: 4

    private fun parseDepthPromptRole(obj: JsonObject?): String =
        parseDepthPrompt(obj)?.stringOrNull("role")?.lowercase() ?: "system"

    private fun parseAssets(arr: JsonArray?): List<TavernAsset> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            TavernAsset(
                type = obj.stringOrNull("type") ?: "",
                name = obj.stringOrNull("name") ?: "",
                uri = obj.stringOrNull("uri") ?: "",
                ext = obj.stringOrNull("ext") ?: "",
            )
        }
    }

    // ==================== 内嵌世界书 ====================

    private fun parseEmbeddedBook(obj: JsonObject?): TavernEmbeddedBook? {
        if (obj == null) return null
        val entries = try {
            when (val entriesJson = obj["entries"]) {
                null -> emptyList()
                is JsonArray -> parseEntriesArray(entriesJson)
                is JsonObject -> parseEntriesMap(entriesJson)
                else -> emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }

        if (entries.isEmpty()) return null

        return TavernEmbeddedBook(
            name = obj.stringOrNull("name") ?: "",
            description = obj.stringOrNull("description") ?: "",
            extensions = parseExtensions(obj.asObjectOrNull("extensions")),
            extensionsRaw = obj["extensions"]?.toString() ?: "",
            entries = entries,
        )
    }

    private fun parseEntriesArray(arr: JsonArray): List<TavernBookEntry> {
        return arr.mapNotNull { el ->
            val e = el as? JsonObject ?: return@mapNotNull null
            applyEntryExtensions(
                TavernBookEntry(
                    id = e.stringOrNull("id")?.toIntOrNull() ?: 0,
                    keys = parseStringArray(e["keys"]) + parseStringArray(e["key"]),
                    secondaryKeys = parseStringArray(e["secondary_keys"]),
                    comment = e.stringOrNull("comment") ?: "",
                    content = e.stringOrNull("content") ?: "",
                    constant = e.stringOrNull("constant")?.toBooleanStrictOrNull() ?: false,
                    selective = e.stringOrNull("selective")?.toBooleanStrictOrNull() ?: false,
                    selectiveLogic = e.stringOrNull("selectiveLogic")?.toIntOrNull() ?: 0,
                    group = e.stringOrNull("group") ?: "",
                    position = parseEntryPosition(e),
                    priority = e.stringOrNull("order")?.toIntOrNull()
                        ?: e.stringOrNull("insertion_order")?.toIntOrNull()
                        ?: e.stringOrNull("priority")?.toIntOrNull() ?: 100,
                    // 导入的世界书条目一律默认关闭，由用户按需逐条启用（源仓库同款）
                    disable = true,
                    caseSensitive = e.stringOrNull("caseSensitive")?.toBooleanStrictOrNull() ?: false,
                    useRegex = e.stringOrNull("useRegex")?.toBooleanStrictOrNull()
                        ?: e.stringOrNull("use_regex")?.toBooleanStrictOrNull() ?: false,
                    probability = e.stringOrNull("probability")?.toIntOrNull() ?: 100,
                    sticky = parseStickyInt(e["sticky"]),
                    cooldown = e.stringOrNull("cooldown")?.toIntOrNull() ?: 0,
                    depth = e.stringOrNull("depth")?.toIntOrNull() ?: 4,
                    // 官方语义：条目未写 scan_depth 时为 null → 注入时用全局默认
                    scanDepth = e.stringOrNull("scan_depth")?.toIntOrNull(),
                    role = parseEntryRole(e),
                    groupWeight = e.stringOrNull("group_weight")?.toIntOrNull() ?: 100,
                    groupOverride = e.stringOrNull("group_override")?.toBooleanStrictOrNull() ?: false,
                    delay = e.stringOrNull("delay")?.toIntOrNull() ?: 0,
                    useProbability = e.stringOrNull("useProbability")?.toBooleanStrictOrNull()
                        ?: e.stringOrNull("use_probability")?.toBooleanStrictOrNull() ?: false,
                    extensionsRaw = e["extensions"]?.toString() ?: "",
                    outletName = outletNameOf(e),
                    vectorized = e.stringOrNull("vectorized")?.toBooleanStrictOrNull() ?: false,
                ),
                e,
            )
        }
    }

    private fun parseEntriesMap(obj: JsonObject): List<TavernBookEntry> {
        return obj.entries.mapNotNull { (idStr, el) ->
            val e = el as? JsonObject ?: return@mapNotNull null
            applyEntryExtensions(
                TavernBookEntry(
                    id = idStr.toIntOrNull() ?: 0,
                    keys = parseStringArray(e["keys"]) + parseStringArray(e["key"]),
                    secondaryKeys = parseStringArray(e["secondary_keys"]),
                    comment = e.stringOrNull("comment") ?: "",
                    content = e.stringOrNull("content") ?: "",
                    constant = e.stringOrNull("constant")?.toBooleanStrictOrNull() ?: false,
                    selective = e.stringOrNull("selective")?.toBooleanStrictOrNull() ?: false,
                    selectiveLogic = e.stringOrNull("selectiveLogic")?.toIntOrNull() ?: 0,
                    group = e.stringOrNull("group") ?: "",
                    position = parseEntryPosition(e),
                    priority = e.stringOrNull("order")?.toIntOrNull()
                        ?: e.stringOrNull("insertion_order")?.toIntOrNull()
                        ?: e.stringOrNull("priority")?.toIntOrNull() ?: 100,
                    disable = true,
                    caseSensitive = e.stringOrNull("caseSensitive")?.toBooleanStrictOrNull() ?: false,
                    useRegex = e.stringOrNull("useRegex")?.toBooleanStrictOrNull()
                        ?: e.stringOrNull("use_regex")?.toBooleanStrictOrNull() ?: false,
                    probability = e.stringOrNull("probability")?.toIntOrNull() ?: 100,
                    sticky = parseStickyInt(e["sticky"]),
                    cooldown = e.stringOrNull("cooldown")?.toIntOrNull() ?: 0,
                    depth = e.stringOrNull("depth")?.toIntOrNull() ?: 4,
                    scanDepth = e.stringOrNull("scan_depth")?.toIntOrNull(),
                    role = parseEntryRole(e),
                    groupWeight = e.stringOrNull("group_weight")?.toIntOrNull() ?: 100,
                    groupOverride = e.stringOrNull("group_override")?.toBooleanStrictOrNull() ?: false,
                    delay = e.stringOrNull("delay")?.toIntOrNull() ?: 0,
                    useProbability = e.stringOrNull("useProbability")?.toBooleanStrictOrNull()
                        ?: e.stringOrNull("use_probability")?.toBooleanStrictOrNull() ?: false,
                    extensionsRaw = e["extensions"]?.toString() ?: "",
                    outletName = outletNameOf(e),
                    vectorized = e.stringOrNull("vectorized")?.toBooleanStrictOrNull() ?: false,
                ),
                e,
            )
        }
    }

    /**
     * 应用酒馆条目 extensions 里的新字段（整词匹配/递归控制/概率/权重等）。
     * 旧版顶层字段优先保留，只有 extensions 显式提供时才覆盖。
     */
    private fun applyEntryExtensions(entry: TavernBookEntry, e: JsonObject): TavernBookEntry {
        val extensions = e.asObjectOrNull("extensions") ?: return entry
        return try {
            entry.copy(
                matchWholeWords = extensions.stringOrNull("match_whole_words")?.toBooleanStrictOrNull()
                    ?: entry.matchWholeWords,
                preventRecursion = extBool(extensions["prevent_recursion"]) || entry.preventRecursion,
                // 官方 delay_until_recursion 可为 true 或数字层级
                delayUntilRecursion = parseDelayUntilRecursionInt(extensions["delay_until_recursion"])
                    ?: parseDelayUntilRecursionInt(e["delayUntilRecursion"])
                    ?: entry.delayUntilRecursion,
                excludeRecursion = extensions.stringOrNull("exclude_recursion")?.toBooleanStrictOrNull()
                    ?: entry.excludeRecursion,
                caseSensitive = extensions.stringOrNull("case_sensitive")?.toBooleanStrictOrNull()
                    ?: entry.caseSensitive,
                selectiveLogic = extensions.stringOrNull("selectiveLogic")?.toIntOrNull()
                    ?: entry.selectiveLogic,
                probability = extensions.stringOrNull("probability")?.toIntOrNull() ?: entry.probability,
                useProbability = extensions.stringOrNull("useProbability")?.toBooleanStrictOrNull()
                    ?: extensions.stringOrNull("use_probability")?.toBooleanStrictOrNull()
                    // 旧卡只写 probability 没写开关时，按"有概率值即启用"兜底
                    ?: (extensions.stringOrNull("probability")?.toIntOrNull() != null || entry.useProbability),
                sticky = extensions["sticky"]?.let { parseStickyInt(it) }?.takeIf { it > 0 } ?: entry.sticky,
                cooldown = extensions.stringOrNull("cooldown")?.toIntOrNull() ?: entry.cooldown,
                delay = extensions.stringOrNull("delay")?.toIntOrNull() ?: entry.delay,
                scanDepth = extensions.stringOrNull("scan_depth")?.toIntOrNull() ?: entry.scanDepth,
                priority = extensions.stringOrNull("order")?.toIntOrNull() ?: entry.priority,
                position = extensions.stringOrNull("position")?.toIntOrNull() ?: entry.position,
                depth = extensions.stringOrNull("depth")?.toIntOrNull() ?: entry.depth,
                group = extensions.stringOrNull("group") ?: entry.group,
                groupWeight = extensions.stringOrNull("group_weight")?.toIntOrNull() ?: entry.groupWeight,
                groupOverride = extensions.stringOrNull("group_priority")?.toBooleanStrictOrNull()
                    ?: entry.groupOverride,
                inclusionGroup = parseInclusionGroup(extensions["inclusion_group"])
                    .ifBlank { parseInclusionGroup(e["inclusion_group"]) },
                useGroupScoring = extensions.stringOrNull("use_group_scoring")?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("use_group_scoring")?.toBooleanStrictOrNull() ?: entry.useGroupScoring,
                groupPriority = extensions.stringOrNull("group_priority")?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("group_priority")?.toBooleanStrictOrNull() ?: entry.groupPriority,
                automationId = extensions.stringOrNull("automation_id")
                    ?: e.stringOrNull("automation_id") ?: entry.automationId,
                displayIndex = extensions.stringOrNull("display_index")?.toIntOrNull()
                    ?: e.stringOrNull("display_index")?.toIntOrNull() ?: entry.displayIndex,
                displayPosition = extensions.stringOrNull("display_position")?.toIntOrNull()
                    ?: e.stringOrNull("display_position")?.toIntOrNull() ?: entry.displayPosition,
                triggers = (parseStringArray(extensions["triggers"]) + parseStringArray(e["triggers"])).distinct(),
                matchPersonaDescription = extensions.stringOrNull("match_persona_description")?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("match_persona_description")?.toBooleanStrictOrNull()
                    ?: entry.matchPersonaDescription,
                matchCharacterDescription = extensions.stringOrNull("match_character_description")
                    ?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("match_character_description")?.toBooleanStrictOrNull()
                    ?: entry.matchCharacterDescription,
                matchCharacterPersonality = extensions.stringOrNull("match_character_personality")
                    ?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("match_character_personality")?.toBooleanStrictOrNull()
                    ?: entry.matchCharacterPersonality,
                matchCharacterDepthPrompt = extensions.stringOrNull("match_character_depth_prompt")
                    ?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("match_character_depth_prompt")?.toBooleanStrictOrNull()
                    ?: entry.matchCharacterDepthPrompt,
                matchScenario = extensions.stringOrNull("match_scenario")?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("match_scenario")?.toBooleanStrictOrNull() ?: entry.matchScenario,
                matchCreatorNotes = extensions.stringOrNull("match_creator_notes")?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("match_creator_notes")?.toBooleanStrictOrNull()
                    ?: entry.matchCreatorNotes,
                ignoreBudget = extensions.stringOrNull("ignore_budget")?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("ignore_budget")?.toBooleanStrictOrNull() ?: entry.ignoreBudget,
                vectorized = extensions.stringOrNull("vectorized")?.toBooleanStrictOrNull()
                    ?: e.stringOrNull("vectorized")?.toBooleanStrictOrNull() ?: entry.vectorized,
            )
        } catch (_: Exception) {
            entry
        }
    }

    /** inclusion_group 可为逗号分隔字符串或数组，统一转逗号分隔字符串 */
    private fun parseInclusionGroup(element: JsonElement?): String = when (element) {
        null -> ""
        is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(",")
        else -> (element as? JsonPrimitive)?.contentOrNull ?: ""
    }

    /** extensions 里的递归控制可为布尔、数字（延迟层级）或 uid 数组，统一转布尔 */
    private fun extBool(element: JsonElement?): Boolean = when (element) {
        null -> false
        is JsonArray -> element.isNotEmpty()
        else -> (element as? JsonPrimitive)?.contentOrNull?.let { str ->
            str.toBooleanStrictOrNull() ?: (str.toIntOrNull()?.let { it > 0 } ?: false)
        } ?: false
    }

    /**
     * 官方 delay_until_recursion：true=层级1，数字=层级 N，字符串同理解析。
     * 返回 null 表示字段不存在/无法解析。
     */
    fun parseDelayUntilRecursionInt(element: JsonElement?): Int? {
        val content = (element as? JsonPrimitive)?.contentOrNull ?: return null
        content.toBooleanStrictOrNull()?.let { return if (it) 1 else 0 }
        return content.toIntOrNull()
    }

    /** 解析 role：酒馆 JSON 可能用 0/1/2 数字或 "system"/"user"/"assistant" 字符串 */
    private fun parseRoleString(element: JsonElement?): String {
        val primitive = element as? JsonPrimitive ?: return "system"
        val str = primitive.contentOrNull ?: return "system"
        return when (str.lowercase()) {
            "system" -> "system"
            "user" -> "user"
            "assistant" -> "assistant"
            "0" -> "system"
            "1" -> "user"
            "2" -> "assistant"
            else -> "system"
        }
    }

    /**
     * 解析世界书条目 position（官方 V2 spec 字符串 + 新版 extensions.position 数字优先）：
     * 0=before_char 1=after_char 2=ANTop 3=ANBottom 4=atDepth 5=EMTop 6=EMBottom 7=outlet
     */
    private fun parseEntryPosition(e: JsonObject): Int {
        val base = e.stringOrNull("position")?.let { raw ->
            when (raw.trim().lowercase()) {
                "before_char", "before" -> 0
                "after_char", "after" -> 1
                else -> raw.trim().toIntOrNull()
            }
        } ?: 1
        // 官方新版 UI：扩展位置数字存 extensions.position
        return e.asObjectOrNull("extensions")?.stringOrNull("position")?.trim()?.toIntOrNull() ?: base
    }

    /** 解析世界书条目 role（官方 extensions.role 数字/字符串优先） */
    private fun parseEntryRole(e: JsonObject): String =
        parseRoleString(e.asObjectOrNull("extensions")?.get("role") ?: e["role"])

    /** 解析 sticky：兼容数字和布尔值（酒馆旧格式） */
    private fun parseStickyInt(element: JsonElement?): Int {
        val str = (element as? JsonPrimitive)?.contentOrNull ?: return 0
        return str.toIntOrNull() ?: if (str.toBooleanStrictOrNull() == true) 1 else 0
    }

    /** 条目 extensions.outlet_name（upstream 新增字段；老卡没有就是空串） */
    private fun outletNameOf(e: JsonObject): String =
        e.asObjectOrNull("extensions")?.stringOrNull("outlet_name") ?: ""
}
