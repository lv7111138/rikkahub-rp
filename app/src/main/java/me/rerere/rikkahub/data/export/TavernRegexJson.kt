package me.rerere.rikkahub.data.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantRegex
import kotlin.uuid.Uuid

/**
 * 两套「酒馆正则」JSON 的双向映射（从扩展规范 `ui/pages/chat/TavernRegex.kt` 搬过来，逐字段对齐）。
 *
 * 为什么是**两套**格式：
 * 1. `tavern_regex.d.ts`（酒馆助手 / TavernHelper 的运行时格式）——`script_name` / `find_regex` /
 *    `source.{user_input,ai_output}` / `destination.{display,prompt}`，扩展规范的 `TavernRegex.kt` 用的是这套；
 * 2. 官方 SillyTavern 正则编辑器导入/导出的 `regex_scripts` 数组——`scriptName` / `findRegex` /
 *    `placement` / `markdownOnly` / `promptOnly` / `minDepth` / `maxDepth`，本项目导入器
 *    [TavernRegexScriptImporter] 读的是这套。
 *
 * 界面上的「导出」用第 2 套（导出后能直接喂回酒馆的「导入脚本」），第 1 套保留给酒馆助手互通，
 * 两套都从同一个 [AssistantRegex] 投影，字段语义见 [AssistantRegex] 的注释。
 */

// ==================== 酒馆助手 TavernRegex（tavern_regex.d.ts） ====================

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.content == "null" }?.content

private fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

/** 本地正则 → 酒馆助手 TavernRegex 对象。 */
fun AssistantRegex.toTavernRegexJson(scope: String = "global"): JsonObject = buildJsonObject {
    put("id", JsonPrimitive(id.toString()))
    put("script_name", JsonPrimitive(name))
    put("enabled", JsonPrimitive(enabled))
    put("run_on_edit", JsonPrimitive(false))
    put("scope", JsonPrimitive(scope))
    put("find_regex", JsonPrimitive(findRegex))
    put("trim_strings", JsonPrimitive(""))
    put("replace_string", JsonPrimitive(replaceString))
    put(
        "source",
        buildJsonObject {
            put("user_input", JsonPrimitive(AssistantAffectScope.USER in affectingScope))
            put("ai_output", JsonPrimitive(AssistantAffectScope.ASSISTANT in affectingScope))
            put("slash_command", JsonPrimitive(false))
            put("world_info", JsonPrimitive(false))
            put("reasoning", JsonPrimitive(false))
        },
    )
    put(
        "destination",
        buildJsonObject {
            // 酒馆助手：display = 显示层生效，prompt = 提示词层生效
            put("display", JsonPrimitive(!promptOnly))
            put("prompt", JsonPrimitive(!visualOnly))
        },
    )
    put("min_depth", if (minDepth > 0) JsonPrimitive(minDepth) else JsonNull)
    put("max_depth", if (maxDepth > 0) JsonPrimitive(maxDepth) else JsonNull)
}

/**
 * 酒馆助手 TavernRegex 对象 → 本地正则。
 *
 * [fallback] 用于「原地改一条」的场景（保留 id 等未出现在 JSON 里的字段）。
 */
fun jsonToAssistantRegex(obj: JsonObject, fallback: AssistantRegex? = null): AssistantRegex {
    val base = fallback ?: AssistantRegex(id = Uuid.random())
    val source = obj["source"] as? JsonObject
    val destination = obj["destination"] as? JsonObject
    val scopes = buildSet {
        if (source?.bool("user_input") == true) add(AssistantAffectScope.USER)
        if (source?.bool("ai_output") == true) add(AssistantAffectScope.ASSISTANT)
    }
    val display = destination?.bool("display") ?: true
    val prompt = destination?.bool("prompt") ?: true
    val id = obj.str("id")?.let { runCatching { Uuid.parse(it) }.getOrNull() } ?: base.id
    return base.copy(
        id = id,
        name = obj.str("script_name") ?: base.name,
        enabled = obj.bool("enabled") ?: base.enabled,
        findRegex = obj.str("find_regex") ?: base.findRegex,
        replaceString = obj.str("replace_string") ?: base.replaceString,
        affectingScope = if (source == null) base.affectingScope else scopes,
        visualOnly = display && !prompt,
        promptOnly = prompt && !display,
        minDepth = (obj["min_depth"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
        maxDepth = (obj["max_depth"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
    )
}

/** 一组本地正则 → 酒馆助手 TavernRegex 数组。 */
fun tavernRegexesToJson(regexes: List<AssistantRegex>, scope: String = "global"): JsonArray =
    buildJsonArray {
        regexes.forEach { add(it.toTavernRegexJson(scope)) }
    }

/** 酒馆助手 TavernRegex 数组 → 本地正则（认不出的条目跳过，不抛异常）。 */
fun jsonToAssistantRegexes(element: JsonElement?): List<AssistantRegex> =
    (element as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let { obj -> jsonToAssistantRegex(obj) } }
        .orEmpty()

// ==================== 官方 SillyTavern regex_scripts ====================

/**
 * 本地正则 → 官方 SillyTavern 正则脚本对象。
 *
 * 三态层级按官方语义编码（与 [TavernRegexScriptImporter] 的解析严格互逆）：
 * - `visualOnly` → `markdownOnly = true`、`promptOnly = false`
 * - `promptOnly` → `markdownOnly = false`、`promptOnly = true`
 * - 都不设 → 两者 false，酒馆默认两层都生效
 *
 * 深度 0 写成 `null`（官方导出的就是 null，0 与 null 在酒馆里都等于「不设限」）。
 */
fun AssistantRegex.toSillyTavernRegexJson(): JsonObject = buildJsonObject {
    put("id", JsonPrimitive(id.toString()))
    put("scriptName", JsonPrimitive(name))
    put("findRegex", JsonPrimitive(findRegex))
    put("replaceString", JsonPrimitive(replaceString))
    put("trimStrings", buildJsonArray {})
    put(
        "placement",
        buildJsonArray {
            if (AssistantAffectScope.USER in affectingScope) add(JsonPrimitive(1))
            if (AssistantAffectScope.ASSISTANT in affectingScope) add(JsonPrimitive(2))
        },
    )
    put("disabled", JsonPrimitive(!enabled))
    // 两个开关同时打开时按「仅提示词」处理（与引擎的层级判定一致）
    put("markdownOnly", JsonPrimitive(visualOnly && !promptOnly))
    put("promptOnly", JsonPrimitive(promptOnly))
    put("runOnEdit", JsonPrimitive(false))
    put("substituteRegex", JsonPrimitive(0))
    put("minDepth", if (minDepth > 0) JsonPrimitive(minDepth) else JsonNull)
    put("maxDepth", if (maxDepth > 0) JsonPrimitive(maxDepth) else JsonNull)
}

/** 一组本地正则 → 官方 `regex_scripts` 数组。 */
fun tavernRegexScriptsToJson(regexes: List<AssistantRegex>): JsonArray = buildJsonArray {
    regexes.forEach { add(it.toSillyTavernRegexJson()) }
}

private val prettyJson = Json {
    prettyPrint = true
}

/**
 * 导出成能被酒馆「导入脚本」直接读回的 JSON 文本（顶层就是数组，与酒馆导出文件一致）。
 */
fun serializeTavernRegexScripts(regexes: List<AssistantRegex>): String =
    prettyJson.encodeToString(JsonArray.serializer(), tavernRegexScriptsToJson(regexes))

/**
 * 从一份 JSON 文本里读正则脚本，覆盖用户在界面上可能选到的三种文件：
 * - 顶层脚本数组（酒馆「导出全部脚本」的文件 / 本项目导出的文件）；
 * - 角色卡 / 预设（`extensions.regex_scripts`、`data.extensions.regex_scripts`）；
 * - 单条脚本对象。
 *
 * 认不出就返回空列表，**不抛异常**（界面据此提示「这个文件里没有可导入的正则」）。
 */
fun parseTavernRegexScriptsJson(text: String): List<AssistantRegex> {
    val element = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return emptyList()
    return when (element) {
        is JsonArray -> TavernRegexScriptImporter.parseScripts(element)
        is JsonObject -> {
            // 先按角色卡/预设的容器路径找；找不到再当作单条脚本
            TavernRegexScriptImporter.parseFromJson(element)
                .ifEmpty { TavernRegexScriptImporter.parseScripts(element) }
        }
        else -> emptyList()
    }
}

// 说明：酒馆导入只认上面这些键，多余字段会被忽略；所以导出不夹带 `extensions` 里的私有内容。
