package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 导入 JSON 的落点（导入完成后用户能在哪里找到它）。
 *
 * 文案按**本项目的界面**写（本项目没有源仓库的全局正则分组，正则只能挂在助手上）。
 */
enum class TavernImportLanding(val path: String) {
    /** 设置 → 扩展管理 → 提示词 → 世界书 */
    LOREBOOK("设置 → 扩展管理 → 提示词 → 世界书"),

    /** 世界书放提示词条目；正则挂到新建的预设助手（本客户端正则是助手级） */
    LOREBOOK_AND_ASSISTANT("提示词 → 世界书；正则 → 新助手「预设名」的消息正则"),

    /** 助手的系统提示词 / 消息正则 */
    ASSISTANT("设置 → 助手 → 该助手的「提示词」页（系统提示词 / 消息正则）"),

    /** 不导入 */
    NONE("不导入"),
}

/**
 * 一份酒馆 JSON 到底是什么。
 *
 * 判型只有这一处（[TavernJsonDetector]）：世界书导入、角色卡导入、预设导入三个入口
 * 都问它，避免各写一套互相矛盾的规则——上一次「预设被判成 V1 角色卡」和
 * 「预设被世界书的 entries 默认值吞成一本空书」就是分头判型的结果。
 */
enum class TavernJsonKind(
    val label: String,
    val landing: TavernImportLanding,
) {
    /** 酒馆世界书：`entries` 是 `{"0": {...}}` 映射或数组。 */
    TAVERN_WORLDBOOK("酒馆世界书（entries）", TavernImportLanding.LOREBOOK),

    /** 风月世界书：顶层 `world_book` 数组。 */
    FENGYUE_WORLDBOOK("风月世界书（world_book）", TavernImportLanding.LOREBOOK),

    /** 角色卡：`spec` / `data` / `first_mes` / `messages` / 风月卡 `ttl+desc+pre_pt` / 平铺 `name`。 */
    CHARACTER_CARD("角色卡", TavernImportLanding.ASSISTANT),

    /** 酒馆 Chat Completion 预设：`prompts` 数组、旧版平铺字段、`extensions.regex_scripts`。 */
    PRESET("酒馆预设", TavernImportLanding.LOREBOOK_AND_ASSISTANT),

    /** 其它（本项目的世界书导出、单条/一组正则脚本、认不出的东西）。 */
    OTHER("其它", TavernImportLanding.NONE),
}

/**
 * 判型表（自上而下，**第一条命中即返回**，顺序即优先级）。
 *
 * | # | 顶层字段条件 | 判型 | 落点 |
 * |---|---|---|---|
 * | 1 | `spec` 是非 null 的原始值（`null` 不算） | [TavernJsonKind.CHARACTER_CARD] | 助手 |
 * | 2 | `data` 是对象 | 角色卡（社区导出里等同 v2） | 助手 |
 * | 3 | `first_mes` 是非 null 的原始值 | 角色卡（V1 常见写法） | 助手 |
 * | 4 | `messages` 是数组 | 角色卡（对话导出） | 助手 |
 * | 5 | `ttl` + `desc` + `pre_pt` 三者齐全 | 角色卡（风月，占 `world_book` 也不当书） | 助手 |
 * | 6 | `prompts` 是非空数组 | **预设** | 世界书 + 预设助手 |
 * | 7 | `main_prompt` / `nsfw_prompt` / `jailbreak_prompt` 任一非空 | **预设**（旧版平铺） | 世界书 + 预设助手 |
 * | 8 | `extensions.regex_scripts` 或 `regex_scripts` 是数组 | **预设**（酒馆把脚本挂在预设里；这类 JSON 顶层通常还带 `temperature`/`top_p` 等采样参数，但脚本容器本身已足够定位） | 世界书 + 预设助手 |
 * | 9 | `prompt_order` 是数组（`prompts` 被删空） | **预设** | 世界书 + 预设助手 |
 * | 10 | `entries` 是对象或数组 | 酒馆世界书 | 世界书 |
 * | 11 | `world_book` 是数组 | 风月世界书 | 世界书 |
 * | 12 | `name` 非空（前面都没命中） | 角色卡（V1 弱判定，兜底） | 助手 |
 * | 13 | 其余 | 其它 | 不导入 |
 *
 * 两条看不见但重要的约束：
 * - **角色卡优先于世界书**：V2/V3 卡里也可能带 `character_book.entries`，`spec` 命中就不会
 *   被当成独立世界书（`character_book` 由 [CardCharacterBookImporter] 单独处理）。
 * - **世界书优先于「有 name 就是 V1 卡」**：酒馆世界书顶层也有 `name`，弱判定必须排在
 *   第 10/11 条之后，否则世界书会被导成一个只有名字的空助手（上一版的行为）。
 */
object TavernJsonDetector {

    fun detect(json: JsonObject): TavernJsonKind = when {
        // ---- 1~5：角色卡（强特征）----
        hasSpec(json) -> TavernJsonKind.CHARACTER_CARD
        json["data"] is JsonObject -> TavernJsonKind.CHARACTER_CARD
        hasPrimitive(json, "first_mes") -> TavernJsonKind.CHARACTER_CARD
        json["messages"] is JsonArray -> TavernJsonKind.CHARACTER_CARD
        looksLikeFengyueCard(json) -> TavernJsonKind.CHARACTER_CARD

        // ---- 6~9：预设 ----
        (json["prompts"] as? JsonArray)?.isNotEmpty() == true -> TavernJsonKind.PRESET
        hasFlatPresetPrompt(json) -> TavernJsonKind.PRESET
        hasRegexScriptContainer(json) -> TavernJsonKind.PRESET
        hasPromptOrder(json) -> TavernJsonKind.PRESET

        // ---- 10~11：世界书 ----
        json["entries"] is JsonObject || json["entries"] is JsonArray -> TavernJsonKind.TAVERN_WORLDBOOK
        json["world_book"] is JsonArray -> TavernJsonKind.FENGYUE_WORLDBOOK

        // ---- 12~13：兜底 ----
        primitiveText(json, "name")?.isNotBlank() == true -> TavernJsonKind.CHARACTER_CARD
        else -> TavernJsonKind.OTHER
    }

    /** 一段文本的判型；不是 JSON 对象（语法错 / 数组 / 标量）时返回 null。 */
    fun detectText(text: String): TavernJsonKind? =
        runCatching { Json.parseToJsonElement(text) as? JsonObject }
            .getOrNull()
            ?.let(::detect)

    // ==================== 判定细节 ====================

    private fun hasSpec(json: JsonObject): Boolean = primitiveText(json, "spec") != null

    private fun looksLikeFengyueCard(json: JsonObject): Boolean {
        if (json["spec"] != null || json["data"] != null) return false
        val hasTtl = primitiveText(json, "ttl")?.isNotBlank() == true
        val hasDesc = primitiveText(json, "desc")?.isNotBlank() == true
        return hasTtl && hasDesc && json["pre_pt"] != null
    }

    private fun hasFlatPresetPrompt(json: JsonObject): Boolean =
        listOf("main_prompt", "nsfw_prompt", "jailbreak_prompt").any {
            primitiveText(json, it)?.isNotBlank() == true
        }

    private fun hasRegexScriptContainer(json: JsonObject): Boolean {
        if (json["regex_scripts"] is JsonArray) return true
        val extensions = json["extensions"] as? JsonObject ?: return false
        return extensions["regex_scripts"] is JsonArray
    }

    /**
     * 兜底：`prompts` 被工具删空了但 `prompt_order` 还在（二创预设常见）。
     * 世界书与角色卡都不带 `prompt_order`，所以这一条放在世界书之前是安全的。
     */
    private fun hasPromptOrder(json: JsonObject): Boolean = json["prompt_order"] is JsonArray

    private fun hasPrimitive(json: JsonObject, key: String): Boolean = primitiveText(json, key) != null

    /** 取原始值文本：`JsonNull`（`"spec": null`）与数字/布尔都按「没有」处理。 */
    private fun primitiveText(json: JsonObject, key: String): String? =
        (json[key] as? JsonPrimitive)
            ?.takeUnless { it is JsonNull }
            ?.contentOrNull
}
