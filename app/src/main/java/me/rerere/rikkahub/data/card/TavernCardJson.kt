package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.rerere.rikkahub.data.model.TavernAsset
import me.rerere.rikkahub.data.model.TavernBookEntry
import me.rerere.rikkahub.data.model.TavernCharacterData
import me.rerere.rikkahub.data.model.TavernEmbeddedBook

/**
 * `TavernCharacterData` → 酒馆角色卡 JSON（V2 / V3）。
 *
 * ## 来源
 * 逐字段照抄源仓库 `utils/CardExporter.kt` 的 `buildV3CardJson`（PNG 内嵌与 JSON 导出共用同一份），
 * 只是把「从 `Assistant` 取 `tavernData`」换成「直接吃 `TavernCharacterData`」，
 * 这样这份构造器是**纯 Kotlin**：不碰 `Context` / `Bitmap`，JVM 单测能直接跑。
 *
 * ## 无损优先
 * - `extensions` 有原始 JSON（`extensionsRaw`）就原样带回，只把深度提示（`extensions.depth_prompt`）
 *   用当前编辑值覆盖——用户在页面上改深度提示不能丢；
 * - `character_book` 条目的 `extensions` 同样「原始 JSON + 当前值覆盖」，并且
 *   **顶层与 extensions 双写**（官方 `convertCharacterBook` 只读 extensions，第三方工具读顶层），
 *   与源仓库一致；
 * - `assets` / `group_only_greetings` / `nickname` / `source` / 时间戳属于 V3 独有字段，V2 导出时不写。
 *
 * ## 读回来能不能对得上
 * 与本仓库的 [TavernCardDataParser] 成对使用，`parse(buildV3(data))` 的语义与 `data` 一致
 * （单测 `TavernCardJsonTest`）。导入端有两处**刻意**的归一化，导出侧无法绕开：
 * 1. 导入的世界书条目一律 `disable = true`（用户按需逐条启用）；
 * 2. 条目的 `extensionsRaw` 由导入时重新序列化，文本可能与原卡不同。
 */
object TavernCardJson {

    const val SPEC_V2 = "chara_card_v2"
    const val SPEC_V3 = "chara_card_v3"

    const val VERSION_V2 = "2.0"
    const val VERSION_V3 = "3.0"

    /** V3 卡（官方 spec_version 强制 3.0，与源仓库一致，不沿用导入时的旧版本号）。 */
    fun buildV3(data: TavernCharacterData): String = build(data, SPEC_V3, VERSION_V3, v3Fields = true)

    /** V2 卡（官方 2.0）。V3 独有字段（assets / group_only_greetings / nickname / source）不写。 */
    fun buildV2(data: TavernCharacterData): String = build(data, SPEC_V2, VERSION_V2, v3Fields = false)

    /** 按 spec 挑一份（导出对话框里选 V2/V3 用）。 */
    fun build(data: TavernCharacterData, v3: Boolean): String = if (v3) buildV3(data) else buildV2(data)

    /**
     * V2 兼容视图：官方 PNG 卡是「同一个 data 块，两份 spec」，`chara` 块写 V2、`ccv3` 块写 V3。
     * 这里给 [TavernCardPngWriter] 用。
     */
    fun buildV2Companion(data: TavernCharacterData): String = buildV2(data)

    private fun build(
        data: TavernCharacterData,
        spec: String,
        specVersion: String,
        v3Fields: Boolean,
    ): String = buildJsonObject {
        put("spec", spec)
        put("spec_version", specVersion)
        putJsonObject("data") {
            put("name", data.name)
            put("description", data.description)
            put("personality", data.personality)
            put("scenario", data.scenario)
            put("first_mes", data.firstMessage)
            put("mes_example", data.mesExample)
            put("system_prompt", data.systemPrompt)
            put("creator", data.creator)
            put("creator_notes", data.creatorNotes)
            put("character_version", data.characterVersion)
            put("post_history_instructions", data.postHistoryInstructions)
            putJsonArray("tags") { data.tags.forEach { add(it) } }
            putJsonArray("alternate_greetings") { data.alternateGreetings.forEach { add(it) } }

            if (v3Fields) {
                putJsonArray("group_only_greetings") { data.groupOnlyGreetings.forEach { add(it) } }
                if (data.assets.isNotEmpty()) {
                    putJsonArray("assets") { data.assets.forEach { add(assetJson(it)) } }
                }
                if (data.nickname.isNotBlank()) put("nickname", data.nickname)
                jsonElementOrNull(data.creatorNotesMultilingual)?.let { put("creator_notes_multilingual", it) }
                if (data.source.isNotEmpty()) {
                    putJsonArray("source") { data.source.forEach { add(it) } }
                }
                jsonElementOrNull(data.creationDate)?.let { put("creation_date", it) }
                jsonElementOrNull(data.modificationDate)?.let { put("modification_date", it) }
            }

            put("extensions", extensionsJson(data))

            data.embeddedBook?.let { put("character_book", characterBookJson(it)) }
        }
    }.toString()

    // ==================== extensions ====================

    /**
     * 原始 JSON 优先（无损），再把页面能改的 `depth_prompt` 覆盖上去。
     *
     * 深度提示只在「有内容 / 深度≠默认 / 角色≠system / 原卡本来就有」时写，
     * 免得给没填深度提示的卡平白加一个空对象。
     */
    private fun extensionsJson(data: TavernCharacterData): JsonObject {
        val map = jsonObjectOrNull(data.extensionsRaw)?.toMutableMap()
            ?: data.extensions.mapValuesTo(mutableMapOf()) { (_, value) -> JsonPrimitive(value) as JsonElement }

        val hasDepthPrompt = map.containsKey("depth_prompt")
        val shouldWrite = data.depthPrompt.isNotBlank() ||
            data.depthPromptDepth != 4 ||
            TavernCardForm.normalizeDepthRole(data.depthPromptRole) != TavernCardForm.DEPTH_ROLE_SYSTEM ||
            hasDepthPrompt
        if (shouldWrite) {
            map["depth_prompt"] = buildJsonObject {
                put("prompt", data.depthPrompt)
                put("depth", data.depthPromptDepth)
                put("role", TavernCardForm.normalizeDepthRole(data.depthPromptRole))
            }
        }
        return JsonObject(map)
    }

    // ==================== assets ====================

    private fun assetJson(asset: TavernAsset): JsonObject = buildJsonObject {
        put("type", asset.type)
        put("name", asset.name)
        put("uri", asset.uri)
        put("ext", asset.ext)
    }

    // ==================== 内嵌世界书 ====================

    private fun characterBookJson(book: TavernEmbeddedBook): JsonObject = buildJsonObject {
        put("name", book.name)
        put("description", book.description)
        jsonObjectOrNull(book.extensionsRaw)?.let { put("extensions", it) }
            ?: run {
                if (book.extensions.isNotEmpty()) {
                    putJsonObject("extensions") {
                        book.extensions.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
                    }
                }
            }
        // 官方与酒馆导出的 character_book.entries 都是**数组**；数组不会因 id 重复而互相覆盖
        putJsonArray("entries") { book.entries.forEach { add(entryJson(it)) } }
    }

    private fun entryJson(entry: TavernBookEntry): JsonObject = buildJsonObject {
        put("id", entry.id)
        putJsonArray("keys") { entry.keys.forEach { add(it) } }
        putJsonArray("secondary_keys") { entry.secondaryKeys.forEach { add(it) } }
        put("comment", entry.comment)
        put("content", entry.content)
        put("constant", entry.constant)
        put("selective", entry.selective)
        put("selectiveLogic", entry.selectiveLogic)
        // 官方 convertWorldInfoToCharacterBook：顶层 position 只写 before_char / after_char，
        // 具体数字位置（@Depth / EM / AN / outlet）一律走 extensions.position
        put("position", if (entry.position == 0) "before_char" else "after_char")
        put("order", entry.priority)
        put("insertion_order", entry.priority)
        put("disable", entry.disable)
        put("caseSensitive", entry.caseSensitive)
        put("useRegex", entry.useRegex)
        put("use_regex", true)
        put("probability", entry.probability)
        put("sticky", entry.sticky)
        put("cooldown", entry.cooldown)
        put("delay", entry.delay)
        entry.scanDepth?.let { put("scan_depth", it) }
        put("role", entry.role)
        put("group", entry.group)
        put("group_weight", entry.groupWeight)
        put("group_override", entry.groupOverride)
        put("depth", entry.depth)
        put("matchWholeWords", entry.matchWholeWords)
        put("excludeRecursion", entry.excludeRecursion)
        put("preventRecursion", entry.preventRecursion)
        put("delayUntilRecursion", entry.delayUntilRecursion)
        put("useProbability", entry.useProbability)
        put("extensions", entryExtensionsJson(entry))
    }

    /** 条目的 extensions：原始 JSON 打底，官方字段用当前值覆盖（用户改过的以当前值为准）。 */
    private fun entryExtensionsJson(entry: TavernBookEntry): JsonObject {
        val map: MutableMap<String, JsonElement> =
            jsonObjectOrNull(entry.extensionsRaw)?.toMutableMap() ?: mutableMapOf()

        map["position"] = JsonPrimitive(entry.position)
        map["depth"] = JsonPrimitive(entry.depth)
        map["selectiveLogic"] = JsonPrimitive(entry.selectiveLogic)
        map["role"] = JsonPrimitive(entry.role)
        map["group"] = JsonPrimitive(entry.group)
        map["sticky"] = JsonPrimitive(entry.sticky)
        map["cooldown"] = JsonPrimitive(entry.cooldown)
        map["delay"] = JsonPrimitive(entry.delay)
        map["match_whole_words"] = JsonPrimitive(entry.matchWholeWords)
        map["case_sensitive"] = JsonPrimitive(entry.caseSensitive)
        map["exclude_recursion"] = JsonPrimitive(entry.excludeRecursion)
        map["prevent_recursion"] = JsonPrimitive(entry.preventRecursion)
        map["delay_until_recursion"] = JsonPrimitive(entry.delayUntilRecursion)
        entry.scanDepth?.let { map["scan_depth"] = JsonPrimitive(it) }
        if (entry.scanDepth == null) map.remove("scan_depth")
        map["group_weight"] = JsonPrimitive(entry.groupWeight)
        map["group_override"] = JsonPrimitive(entry.groupOverride)
        map["use_group_scoring"] = JsonPrimitive(entry.useGroupScoring)
        // 导入端把 extensions.group_priority 直接当作 group_override 读（TavernCardDataParser
        // :366），所以只在它真为 true 时才写，否则会把 groupOverride 写没
        if (entry.groupPriority) map["group_priority"] = JsonPrimitive(true)
        else map.remove("group_priority")
        map["match_persona_description"] = JsonPrimitive(entry.matchPersonaDescription)
        map["match_character_description"] = JsonPrimitive(entry.matchCharacterDescription)
        map["match_character_personality"] = JsonPrimitive(entry.matchCharacterPersonality)
        map["match_character_depth_prompt"] = JsonPrimitive(entry.matchCharacterDepthPrompt)
        map["match_scenario"] = JsonPrimitive(entry.matchScenario)
        map["match_creator_notes"] = JsonPrimitive(entry.matchCreatorNotes)
        map["ignore_budget"] = JsonPrimitive(entry.ignoreBudget)
        map["probability"] = JsonPrimitive(entry.probability)
        map["useProbability"] = JsonPrimitive(entry.useProbability)
        map["vectorized"] = JsonPrimitive(entry.vectorized)
        if (entry.inclusionGroup.isBlank()) map.remove("inclusion_group")
        else map["inclusion_group"] = JsonPrimitive(entry.inclusionGroup)
        if (entry.automationId.isBlank()) map.remove("automation_id")
        else map["automation_id"] = JsonPrimitive(entry.automationId)
        if (entry.outletName.isBlank()) map.remove("outlet_name")
        else map["outlet_name"] = JsonPrimitive(entry.outletName)
        if (entry.displayIndex != 0) map["display_index"] = JsonPrimitive(entry.displayIndex)
        else map.remove("display_index")
        if (entry.displayPosition != 0) map["display_position"] = JsonPrimitive(entry.displayPosition)
        else map.remove("display_position")
        if (entry.triggers.isNotEmpty()) {
            map["triggers"] = JsonArray(entry.triggers.map { JsonPrimitive(it) })
        } else {
            map.remove("triggers")
        }
        return JsonObject(map)
    }

    // ==================== 小工具 ====================

    private fun jsonObjectOrNull(raw: String): JsonObject? {
        if (raw.isBlank()) return null
        return runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
    }

    /** 原始 JSON 片段（`creator_notes_multilingual` / 时间戳可能是数字、对象或数组）。 */
    private fun jsonElementOrNull(raw: String): JsonElement? {
        if (raw.isBlank()) return null
        return runCatching { Json.parseToJsonElement(raw) }.getOrNull()
    }

    /** 给测试与 UI 用的「格式化导出」：同一份 JSON，缩进两格（不影响卡本身）。 */
    fun pretty(json: String): String = runCatching {
        val element = Json.parseToJsonElement(json)
        Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), element)
    }.getOrDefault(json)
}
