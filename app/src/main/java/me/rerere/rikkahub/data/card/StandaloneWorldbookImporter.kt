package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.SelectiveLogic
import me.rerere.rikkahub.data.model.SelectiveLogicSerializer
import me.rerere.ui.toast.ToastType
import me.rerere.ui.toast.ToasterState
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import kotlin.uuid.Uuid

/**
 * 独立世界书 JSON（不是角色卡）→ 全局 [Lorebook]。
 *
 * ## 为什么需要这个文件
 * 角色卡导入入口（`ui/pages/assistant/detail/AssistantImporter.kt`）只认角色卡：
 * 用户把 SillyTavern 世界书 JSON 丢进去时，`ExtendedTavernCardImporter.detect` 看到顶层
 * `name` 就按「V1 平铺卡」处理，于是只建出一个**只有名字的空助手**，`entries` 全丢。
 *
 * 这里先把「这份 JSON 到底是什么」判清楚：是世界书就导成全局世界书（进 `settings.lorebooks`），
 * 不再建助手；是角色卡就原样交回原路径（角色卡字段解析不在本文件）。
 *
 * ## 判型规则（顺序即优先级，见 [detect]）
 * 1. 有 `spec`（任何值）/ `data` 对象 / `messages` 数组 / 风月卡三件套 `ttl`+`desc`+`pre_pt`
 *    → **角色卡**，返回 null，交回原导入路径（卡里的 `character_book` 由
 *    [CardCharacterBookImporter] 处理）；
 * 2. 有 `world_book` 数组 → **风月世界书**；
 * 3. 有 `entries`（对象 `{"0": {...}}` 或数组 `[...]`）→ **酒馆世界书**；
 * 4. 其余 → null（不是世界书，也不在这里报错）。
 *
 * ## 目录来源（照抄，未新增格式）
 * - 酒馆世界书条目的扁平写法：源仓库 `data/export/ExportSerializer.kt` 的
 *   `LorebookSerializer.tryImportSillyTavern`（`SillyTavernEntry` 字段表）+
 *   `AssistantImporter.parseEntriesArray/parseEntriesMap/parseEntryPosition/parseEntryRole`；
 * - 酒馆助手（TavernHelper）世界书条目的嵌套写法：源仓库 `ui/pages/chat/TavernWorldbook.kt`
 *   的 `jsonToLorebookEntry`（`strategy` / `position` / `recursion` / `effect` 对象）；
 * - 风月世界书：源仓库 `AssistantImporter.parseFengyueWorldBook`。
 *
 * ## 条目字段映射（源字段 → 本地 [PromptInjection.RegexInjection]）
 *
 * 上一轮因为 `RegexInjection` 没有这些字段而"整段丢弃"的东西，**这一轮全部落地**：
 *
 * | 源字段（酒馆世界书） | 本地字段 | 说明 |
 * |---|---|---|
 * | `content` | `content` | 空白条目整条跳过（空注入没有意义） |
 * | `comment` → `name` → 首条 `key` → `条目 N` | `name` | 源仓库用 `comment`/`key`；补 `name`/序号兜底 |
 * | `disable`（兼容 `enabled` 取反） | `enabled` | 缺字段按启用（与源仓库一致） |
 * | `order`（兼容 `insertion_order` / `priority`） | `priority` | 缺字段按 100（源仓库默认值） |
 * | `position`（0~7 或字符串） | `position` | 见 [positionFromFlat]：0=before_char 1=after_char 4=atDepth 5=EMTop 6=EMBottom |
 * | `depth` | `injectDepth` | 缺字段按 4 |
 * | `role`（0/1/2 或字符串） | `role` | 缺字段按 `SYSTEM`（源仓库 `mapTavernRole` 默认） |
 * | `key`（兼容 `keys`） | `keywords` | 单个字符串时按逗号/换行拆 |
 * | `secondary_keys` / `keysecondary` | `secondaryKeys` | 二级触发词 |
 * | `selective` | `selective` | 缺字段时：有二级词即视为 selective |
 * | `selectiveLogic` / `selective_logic`（0~3 或名字） | `selectiveLogic` | 0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL |
 * | `use_regex` / `useRegex` | `useRegex` | 缺字段按 false |
 * | `caseSensitive` / `case_sensitive` | `caseSensitive` | 缺字段按 false |
 * | `match_whole_words` | `matchWholeWords` | 整词匹配 |
 * | `scan_depth`（条目）→ 书级 `scan_depth` | `scanDepth` | 缺字段按 4；0 视为"跟随全局"（null） |
 * | `constant` 或 `key` 为空 | `constantActive` | 没有触发词的条目否则永远不会触发（同 [CardCharacterBookImporter]） |
 * | `probability` | `probability` | 0~100，越界夹紧 |
 * | `useProbability` / `use_probability` | `useProbability` | 缺字段但有 `probability` 时按"写概率即启用"兜底 |
 * | `group` | `group` | 同组互斥 |
 * | `group_weight` / `groupWeight` | `groupWeight` | 缺字段 100 |
 * | `group_override` / `groupOverride` | `groupOverride` | 覆盖同组（取优先级最高者） |
 * | `inclusion_group` | `inclusionGroup` | 本地遗留分组，逗号分隔 |
 * | `use_group_scoring` / `useGroupScoring` | `useGroupScoring` | 按匹配词数评分 |
 * | `group_priority` / `groupPriority` | `groupPriority` | 本地遗留，等价 groupOverride |
 * | `sticky` / `cooldown` / `delay` | `sticky` / `cooldown` / `delay` | 时序控制 |
 * | `exclude_recursion` / `prevent_recursion` | `excludeRecursion` / `preventRecursion` | 递归控制 |
 * | `delay_until_recursion`（bool/数字/字符串） | `delayUntilRecursion` | 0=关闭，N=第 N 级 |
 * | `triggers` | `triggers` | 生成类型过滤（数组或逗号分隔字符串） |
 * | `display_index` / `display_position` | `displayIndex` / `displayPosition` | 展示顺序 |
 * | `automation_id` | `automationId` | 仅保留 |
 * | `vectorized`（或酒馆助手 `strategy.type = "vectorized"`） | `vectorized` | 仅保留（本仓库暂无嵌入检索） |
 * | `match_persona_description` / `match_character_*` / `match_scenario` / `match_creator_notes` | 同名字段 | 扩展扫描面 |
 * | `ignore_budget` | `ignoreBudget` | 仅保留 |
 * | `role` / `position` / `depth`（嵌套写法在 `position.*`） | 对应字段 | 见 [parseTavernHelperEntry] |
 * | 书级 `name` / `description` | `Lorebook.name` / `description` | `isCharacterBook` 恒 false（独立世界书） |
 *
 * 仍未落地的只有书级容器字段：`token_budget` / `recursive_scanning` / `extensions`
 * （官方按书覆盖全局预算与递归开关，本仓库暂无对应的全局设置项，等第二批接 `Settings.worldInfo*`）。
 *
 * 风月条目（`key` / `value` / `enable` / `probability` / `depth` / `match_type` / `value_region`）：
 * `value`→`content`、`key`→`keywords`（`@wb@` 分隔，`_or_` 前缀等价"任一命中"）、`enable`→`enabled`、
 * `depth`→`scanDepth`（源仓库的语义就是扫描深度）、`probability`→`probability`+`useProbability`；
 * 位置统一 `AFTER_SYSTEM_PROMPT`（源仓库同）。`match_type` / `value_region` 没有对应语义，
 * 只保留在原始 JSON 里（这两个字段本仓库全程不用）。
 */
object StandaloneWorldbookImporter : KoinComponent {

    /** 认出来的世界书格式。 */
    enum class Format {
        /** 酒馆世界书：`entries` 是 `{"0": {...}}` 映射或数组。 */
        TAVERN,

        /** 风月世界书：`world_book` 数组。 */
        FENGYUE,
    }

    /** 解析结果：格式 + 书名 + 描述 + 已映射好的条目。 */
    data class ParsedBook(
        val format: Format,
        val name: String,
        val description: String,
        val entries: List<PromptInjection.RegexInjection>,
    )

    // ==================== 判型 ====================

    /**
     * 判型。规则只有一份：见 [TavernJsonDetector] 顶部的判型表（角色卡 / 预设 / 世界书共用一个入口）。
     *
     * @return 世界书格式；不是独立世界书（角色卡 / 预设 / 认不出）时返回 null
     */
    fun detect(json: JsonObject): Format? = when (TavernJsonDetector.detect(json)) {
        TavernJsonKind.TAVERN_WORLDBOOK -> Format.TAVERN
        TavernJsonKind.FENGYUE_WORLDBOOK -> Format.FENGYUE
        // 角色卡（风月卡也带 world_book）/ 预设（prompts）/ 其它都不当独立世界书
        else -> null
    }

    /** 是不是独立世界书（导入入口用它决定走哪条路）。 */
    fun isWorldbook(json: JsonObject): Boolean = detect(json) != null

    // ==================== 解析 ====================

    /**
     * 解析世界书。
     *
     * @param fallbackName 书里没写名字时用（一般是文件名）
     * @return null 表示不是世界书；是世界书但一条可用条目都没有时返回 [ParsedBook.entries] 为空的实例
     */
    fun parse(json: JsonObject, fallbackName: String = ""): ParsedBook? = when (detect(json)) {
        Format.TAVERN -> parseTavernBook(json, fallbackName)
        Format.FENGYUE -> parseFengyueBook(json, fallbackName)
        null -> null
    }

    /** 直接给一段 JSON 文本；语法错误返回 null（不抛，交给入口 toast）。 */
    fun parseText(text: String, fallbackName: String = ""): ParsedBook? {
        val obj = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        return parse(obj, fallbackName)
    }

    private fun parseTavernBook(json: JsonObject, fallbackName: String): ParsedBook {
        // 书级 scan_depth：条目没写时兜底（源仓库 SillyTavernLorebook 只认条目级，
        // 这里的书级兜底与 CardCharacterBookImporter.parseBook 一致）
        val bookScanDepth = json.int("scan_depth")?.takeIf { it > 0 }
            ?: json.int("scanDepth")?.takeIf { it > 0 }

        val entries = when (val raw = json["entries"]) {
            is JsonArray -> raw.mapIndexedNotNull { index, item ->
                (item as? JsonObject)?.let { parseTavernEntry(it, index, bookScanDepth) }
            }

            is JsonObject -> raw.values.toList().mapIndexedNotNull { index, item ->
                (item as? JsonObject)?.let { parseTavernEntry(it, index, bookScanDepth) }
            }

            else -> emptyList()
        }

        return ParsedBook(
            format = Format.TAVERN,
            name = bookName(json, fallbackName, DEFAULT_TAVERN_NAME),
            description = json.str("description")?.trim().orEmpty(),
            entries = entries,
        )
    }

    private fun parseFengyueBook(json: JsonObject, fallbackName: String): ParsedBook {
        val raw = json["world_book"] as? JsonArray
        val entries = raw?.mapIndexedNotNull { index, item ->
            (item as? JsonObject)?.let { parseFengyueEntry(it, index) }
        }.orEmpty()

        return ParsedBook(
            format = Format.FENGYUE,
            name = bookName(json, fallbackName, DEFAULT_FENGYUE_NAME),
            description = json.str("description")?.trim().orEmpty(),
            entries = entries,
        )
    }

    private fun bookName(json: JsonObject, fallbackName: String, defaultName: String): String =
        json.str("name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackName.trim().takeIf { it.isNotEmpty() }
            ?: defaultName

    // ---------- 酒馆条目 ----------

    /**
     * 酒馆条目两种写法：
     * - 扁平（世界书文件 / `character_book.entries`）：`key` / `comment` / `disable` / `position: 0`
     * - 嵌套（酒馆助手 WorldbookEntry）：`strategy` / `position` 是对象
     */
    private fun parseTavernEntry(
        entry: JsonObject,
        index: Int,
        bookScanDepth: Int?,
    ): PromptInjection.RegexInjection? =
        if (entry["strategy"] is JsonObject || entry["position"] is JsonObject) {
            parseTavernHelperEntry(entry, index, bookScanDepth)
        } else {
            parseFlatTavernEntry(entry, index, bookScanDepth)
        }

    private fun parseFlatTavernEntry(
        entry: JsonObject,
        index: Int,
        bookScanDepth: Int?,
    ): PromptInjection.RegexInjection? {
        val content = entry.str("content") ?: return null
        if (content.isBlank()) return null

        val extensions = entry["extensions"] as? JsonObject
        val keywords = entry.stringList("key", "keys").filter { it.isNotBlank() }
        val secondaryKeys = entry.stringList("secondary_keys", "keysecondary", "secondaryKeys")
            .filter { it.isNotBlank() }
        val cardId = entry.int("id") ?: entry.int("uid")
        val name = entry.str("comment")?.trim()?.takeIf { it.isNotEmpty() }
            ?: entry.str("name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: keywords.firstOrNull()
            ?: cardId?.let { "条目 ${it + 1}" }
            ?: "条目 ${index + 1}"

        return PromptInjection.RegexInjection(
            id = Uuid.random(),
            name = name,
            enabled = entry.bool("enabled") ?: entry.bool("disable")?.let { !it } ?: true,
            priority = entry.int("insertion_order")
                ?: entry.int("order")
                ?: entry.int("priority")
                ?: DEFAULT_PRIORITY,
            position = positionFromFlat(entry["position"]),
            content = content,
            injectDepth = entry.int("depth")?.coerceAtLeast(0) ?: DEFAULT_INJECT_DEPTH,
            role = roleFromNumberOrString(entry["role"]),
            keywords = keywords,
            secondaryKeys = secondaryKeys,
            // 老文件（酒馆 1.10 之前）只有 keysecondary 没有 selective：有二级词即视为选择性触发
            selective = entry.bool("selective") ?: secondaryKeys.isNotEmpty(),
            selectiveLogic = selectiveLogicOf(entry["selectiveLogic"] ?: entry["selective_logic"]),
            useRegex = entry.bool("use_regex") ?: entry.bool("useRegex") ?: false,
            caseSensitive = entry.bool("case_sensitive") ?: entry.bool("caseSensitive") ?: false,
            matchWholeWords = entry.bool("match_whole_words") ?: entry.bool("matchWholeWords")
                ?: extBool(extensions, "match_whole_words") ?: false,
            scanDepth = entry.int("scan_depth")?.takeIf { it > 0 }
                ?: entry.int("scanDepth")?.takeIf { it > 0 }
                ?: bookScanDepth
                ?: DEFAULT_SCAN_DEPTH,
            // 没有触发词的条目当常驻，否则永远不会被触发
            constantActive = (entry.bool("constant") ?: false) || keywords.isEmpty(),
            probability = (entry.int("probability") ?: 100).coerceIn(0, 100),
            useProbability = entry.bool("useProbability")
                ?: entry.bool("use_probability")
                ?: extBool(extensions, "useProbability")
                ?: extBool(extensions, "use_probability")
                // 只写了 probability 没写开关的老文件：按"写概率即启用"兜底
                ?: (entry.int("probability") != null && entry.int("probability") != 100),
            group = entry.str("group") ?: extStr(extensions, "group") ?: "",
            groupWeight = entry.int("group_weight") ?: entry.int("groupWeight")
                ?: extInt(extensions, "group_weight") ?: DEFAULT_GROUP_WEIGHT,
            groupOverride = entry.bool("group_override") ?: entry.bool("groupOverride")
                ?: extBool(extensions, "group_priority") ?: false,
            groupPriority = entry.bool("group_priority") ?: entry.bool("groupPriority")
                ?: extBool(extensions, "group_priority") ?: false,
            inclusionGroup = inclusionGroupOf(entry["inclusion_group"] ?: extensions?.get("inclusion_group")),
            useGroupScoring = entry.bool("use_group_scoring") ?: entry.bool("useGroupScoring")
                ?: extBool(extensions, "use_group_scoring") ?: false,
            sticky = intOrBool(entry["sticky"], extensions, "sticky") ?: 0,
            cooldown = entry.int("cooldown") ?: extInt(extensions, "cooldown") ?: 0,
            delay = entry.int("delay") ?: extInt(extensions, "delay") ?: 0,
            excludeRecursion = entry.bool("exclude_recursion") ?: entry.bool("excludeRecursion")
                ?: extBool(extensions, "exclude_recursion") ?: false,
            preventRecursion = entry.bool("prevent_recursion") ?: entry.bool("preventRecursion")
                ?: extBool(extensions, "prevent_recursion") ?: false,
            delayUntilRecursion = delayUntilRecursionOf(
                entry["delay_until_recursion"] ?: entry["delayUntilRecursion"] ?: extensions?.get("delay_until_recursion"),
            ),
            triggers = entry.stringList("triggers") + stringListOfExtensions(extensions, "triggers"),
            displayIndex = entry.int("display_index") ?: extInt(extensions, "display_index") ?: 0,
            displayPosition = entry.int("display_position") ?: extInt(extensions, "display_position") ?: 0,
            automationId = entry.str("automation_id") ?: extStr(extensions, "automation_id") ?: "",
            vectorized = entry.bool("vectorized") ?: entry.bool("vectorized_activation") ?: false,
            matchPersonaDescription = matchFlag(entry, extensions, "match_persona_description"),
            matchCharacterDescription = matchFlag(entry, extensions, "match_character_description"),
            matchCharacterPersonality = matchFlag(entry, extensions, "match_character_personality"),
            matchCharacterDepthPrompt = matchFlag(entry, extensions, "match_character_depth_prompt"),
            matchScenario = matchFlag(entry, extensions, "match_scenario"),
            matchCreatorNotes = matchFlag(entry, extensions, "match_creator_notes"),
            ignoreBudget = matchFlag(entry, extensions, "ignore_budget"),
        )
    }

    /**
     * 酒馆助手 `WorldbookEntry`（`ui/pages/chat/TavernWorldbook.kt` 的 `jsonToLorebookEntry`）：
     * 触发词与激活方式在 `strategy` 里，位置在 `position` 里，递归控制在 `recursion` 里，
     * 时序控制在 `effect` 里。
     */
    private fun parseTavernHelperEntry(
        entry: JsonObject,
        index: Int,
        bookScanDepth: Int?,
    ): PromptInjection.RegexInjection? {
        val content = entry.str("content") ?: return null
        if (content.isBlank()) return null

        val strategy = entry["strategy"] as? JsonObject
        val secondary = strategy?.get("keys_secondary") as? JsonObject
        val position = entry["position"] as? JsonObject
        val recursion = entry["recursion"] as? JsonObject
        val effect = entry["effect"] as? JsonObject
        val keywords = keysOf(strategy?.get("keys"))
        val secondaryKeys = keysOf(secondary?.get("keys") ?: strategy?.get("keys_secondary"))
        val strategyType = strategy.str("type")

        val name = entry.str("name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: keywords.firstOrNull()
            ?: "条目 ${index + 1}"

        return PromptInjection.RegexInjection(
            id = Uuid.random(),
            name = name,
            enabled = entry.bool("enabled") ?: true,
            priority = position.int("order") ?: DEFAULT_PRIORITY,
            position = positionFromType(position.str("type")),
            content = content,
            injectDepth = position.int("depth")?.coerceAtLeast(0) ?: DEFAULT_INJECT_DEPTH,
            role = roleFromName(position.str("role")),
            keywords = keywords,
            secondaryKeys = secondaryKeys,
            selective = secondaryKeys.isNotEmpty() || strategyType == "selective",
            selectiveLogic = selectiveLogicOf(secondary?.get("logic") ?: strategy?.get("logic")),
            matchWholeWords = strategy?.bool("match_whole_words") ?: false,
            // 本地模型没有 scanDepth=null 的"跟随全局"表达，未给时按默认 4
            scanDepth = strategy.int("scan_depth")?.takeIf { it > 0 } ?: bookScanDepth ?: DEFAULT_SCAN_DEPTH,
            constantActive = strategyType == "constant" || keywords.isEmpty(),
            vectorized = strategyType == "vectorized",
            probability = (entry.int("probability") ?: 100).coerceIn(0, 100),
            useProbability = entry.bool("useProbability") ?: (entry.int("probability") != null && entry.int("probability") != 100),
            // 递归控制：官方 prevent_incoming = 禁止被递归触发；prevent_outgoing = 内容不进递归缓冲
            preventRecursion = recursion?.bool("prevent_incoming") ?: false,
            excludeRecursion = recursion?.bool("prevent_outgoing") ?: false,
            delayUntilRecursion = intOrNullOf(recursion?.get("delay_until")) ?: 0,
            // 时序控制
            sticky = intOrNullOf(effect?.get("sticky")) ?: 0,
            cooldown = intOrNullOf(effect?.get("cooldown")) ?: 0,
            delay = intOrNullOf(effect?.get("delay")) ?: 0,
            group = strategy.str("group") ?: "",
            groupWeight = strategy.int("group_weight") ?: DEFAULT_GROUP_WEIGHT,
            groupOverride = strategy.bool("group_override") ?: false,
            triggers = (strategy?.let { it.stringList("triggers") } ?: emptyList()) + entry.stringList("triggers"),
            displayIndex = entry.int("display_index") ?: 0,
            displayPosition = entry.int("display_position") ?: 0,
            automationId = entry.str("automation_id") ?: "",
            ignoreBudget = entry.bool("ignore_budget") ?: false,
        )
    }

    // ---------- 风月条目 ----------

    /** 风月世界书条目：`key` / `value` / `enable` / `depth`（源仓库 `parseFengyueWorldBook`）。 */
    private fun parseFengyueEntry(entry: JsonObject, index: Int): PromptInjection.RegexInjection? {
        val content = entry.str("value") ?: return null
        if (content.isBlank()) return null

        val keywords = entry.str("key").orEmpty()
            .removePrefix("_or_")
            .split(FENGYUE_KEY_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val probability = (entry.int("probability") ?: 100).coerceIn(0, 100)

        return PromptInjection.RegexInjection(
            id = Uuid.random(),
            name = keywords.firstOrNull() ?: "条目 ${index + 1}",
            // 源仓库随卡导入时一律置 false（怕改聊天行为）；独立世界书是用户主动导入的，
            // 这里按文件里的 enable 走，缺字段按启用
            enabled = entry.bool("enable") ?: true,
            content = content,
            keywords = keywords,
            // 风月的 probability 是"命中后仍要掷点"，直接启用概率过滤（源仓库无此开关位）
            probability = probability,
            useProbability = probability < 100,
            scanDepth = entry.int("depth")?.takeIf { it > 0 } ?: DEFAULT_SCAN_DEPTH,
            constantActive = keywords.isEmpty(),
            position = InjectionPosition.AFTER_SYSTEM_PROMPT,
        )
    }

    // ==================== 落库 ====================

    /**
     * 判型为世界书时导成全局世界书（进 `settings.lorebooks`）并提示条数。
     *
     * @return true = 这份 JSON 已按世界书处理（入口应停止，不再建助手）；
     *         false = 不是世界书，交回原角色卡路径
     */
    suspend fun importIfWorldbook(
        json: JsonObject,
        bookName: String = "",
        toaster: ToasterState,
    ): Boolean {
        val book = parse(json, bookName) ?: return false

        if (book.entries.isEmpty()) {
            toaster.show("这本世界书里没有可用条目（entries 为空或条目都没有 content）", ToastType.Warning)
            return true
        }

        val store: SettingsStore = get()
        var imported = 0
        store.update { settings ->
            val lorebook = Lorebook(
                id = Uuid.random(),
                name = uniqueName(book.name, settings.lorebooks.map { it.name }),
                description = book.description,
                enabled = true,
                entries = book.entries,
            )
            imported = lorebook.entries.size
            settings.copy(lorebooks = settings.lorebooks + lorebook)
        }

        toaster.show(
            "已导入 $imported 条世界书条目 → 入口：$WORLDBOOK_ENTRY_PATH",
            ToastType.Success,
        )
        return true
    }

    private fun uniqueName(base: String, existingNames: List<String>): String {
        val name = base.ifBlank { DEFAULT_TAVERN_NAME }
        if (name !in existingNames) return name
        var index = 2
        while ("$name（$index）" in existingNames) index++
        return "$name（$index）"
    }

    // ==================== 位置 / 角色 / 取值 ====================

    /**
     * 官方 `world_info_position`：0=before_char 1=after_char 2=ANTop 3=ANBottom 4=atDepth 5=EMTop 6=EMBottom 7=outlet。
     *
     * 0/1/4/5/6 与官方一一对应；2/3（作者备注位置）与 7（outlet）本仓库没有对应锚点，
     * 分别落到 `AT_DEPTH`（用条目自带的 depth）与 `AFTER_CHARACTER`（与源仓库 `mapTavernPosition` 一致）。
     */
    private fun positionFromFlat(element: JsonElement?): InjectionPosition {
        val primitive = element as? JsonPrimitive ?: return InjectionPosition.AFTER_CHARACTER
        primitive.intOrNull?.let { value ->
            return when (value) {
                0 -> InjectionPosition.BEFORE_CHARACTER
                1 -> InjectionPosition.AFTER_CHARACTER
                2, 3 -> InjectionPosition.AT_DEPTH
                4 -> InjectionPosition.AT_DEPTH
                5 -> InjectionPosition.EM_TOP
                6 -> InjectionPosition.EM_BOTTOM
                else -> InjectionPosition.AFTER_CHARACTER
            }
        }
        return when (primitive.contentOrNull?.trim()?.lowercase()) {
            "before_char", "before_character_definition", "before_an" -> InjectionPosition.BEFORE_CHARACTER
            "after_char", "after_character_definition", "after_an", "after_character" -> InjectionPosition.AFTER_CHARACTER
            "before_author_note", "after_author_note", "an_top", "an_bottom", "author_note" -> InjectionPosition.AT_DEPTH
            "top_of_chat", "top" -> InjectionPosition.TOP_OF_CHAT
            "bottom_of_chat", "bottom" -> InjectionPosition.BOTTOM_OF_CHAT
            "after_dialog" -> InjectionPosition.AFTER_DIALOG
            "antagonize" -> InjectionPosition.ANTAGONIZE
            "before_example_messages", "em_top" -> InjectionPosition.EM_TOP
            "after_example_messages", "em_bottom" -> InjectionPosition.EM_BOTTOM
            "at_depth", "atdepth", "depth" -> InjectionPosition.AT_DEPTH
            else -> InjectionPosition.AFTER_CHARACTER
        }
    }

    /** 酒馆助手 `position.type` 字符串（`before_character_definition` 等）→ 本地位置。 */
    private fun positionFromType(type: String?): InjectionPosition = when (type?.trim()?.lowercase()) {
        "before_character_definition" -> InjectionPosition.BEFORE_CHARACTER
        "after_character_definition" -> InjectionPosition.AFTER_CHARACTER
        "before_example_messages" -> InjectionPosition.EM_TOP
        "after_example_messages" -> InjectionPosition.EM_BOTTOM
        "before_author_note", "after_author_note" -> InjectionPosition.AT_DEPTH
        "at_depth" -> InjectionPosition.AT_DEPTH
        else -> InjectionPosition.AFTER_CHARACTER
    }

    /** 角色：0/1/2 或 `system`/`user`/`assistant`；缺字段按 `SYSTEM`（源仓库 `mapTavernRole` 默认）。 */
    private fun roleFromNumberOrString(element: JsonElement?): MessageRole {
        val primitive = element as? JsonPrimitive ?: return MessageRole.SYSTEM
        primitive.intOrNull?.let { value ->
            return when (value) {
                1 -> MessageRole.USER
                2 -> MessageRole.ASSISTANT
                else -> MessageRole.SYSTEM
            }
        }
        return roleFromName(primitive.contentOrNull)
    }

    private fun roleFromName(name: String?): MessageRole = when (name?.trim()?.lowercase()) {
        "user", "1" -> MessageRole.USER
        "assistant", "2" -> MessageRole.ASSISTANT
        else -> MessageRole.SYSTEM
    }

    private fun keysOf(element: JsonElement?): List<String> =
        (element as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()

    // ---------- 新落地的扩展字段取值 ----------

    /** `selectiveLogic`：0~3 或 `and_any`/`not_all`… 或枚举名；认不出回落 AND_ANY。 */
    private fun selectiveLogicOf(element: JsonElement?): SelectiveLogic {
        val primitive = element as? JsonPrimitive ?: return SelectiveLogic.AND_ANY
        primitive.intOrNull?.let { return SelectiveLogicSerializer.fromTavernLogic(it) }
        return when (primitive.contentOrNull?.trim()?.lowercase()) {
            "and_any", "andany" -> SelectiveLogic.AND_ANY
            "and_all", "andall" -> SelectiveLogic.AND_ALL
            "or_any", "orany" -> SelectiveLogic.OR_ANY
            "not_any", "notany" -> SelectiveLogic.NOT_ANY
            "not_all", "notall" -> SelectiveLogic.NOT_ALL
            else -> SelectiveLogic.AND_ANY
        }
    }

    /**
     * `delay_until_recursion`：true=1、false/null=0、数字/数字字符串=N。
     * 认不出按 0（关闭），绝不抛。
     */
    private fun delayUntilRecursionOf(element: JsonElement?): Int {
        val content = (element as? JsonPrimitive)?.contentOrNull ?: return 0
        content.toBooleanStrictOrNull()?.let { return if (it) 1 else 0 }
        return content.toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    /** 数字或布尔（`sticky: true` 这种旧写法）→ Int。 */
    private fun intOrBool(element: JsonElement?, extensions: JsonObject?, key: String): Int? {
        intOrNullOf(element)?.let { return it }
        return extInt(extensions, key)
    }

    private fun intOrNullOf(element: JsonElement?): Int? =
        (element as? JsonPrimitive)?.intOrNull
            ?: (element as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()?.let { if (it) 1 else 0 }

    /** `triggers`：数组或逗号分隔字符串。 */
    private fun inclusionGroupOf(element: JsonElement?): String = when (element) {
        null -> ""
        is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(",")

        else -> (element as? JsonPrimitive)?.contentOrNull ?: ""
    }

    private fun stringListOfExtensions(extensions: JsonObject?, key: String): List<String> {
        val element = extensions?.get(key) ?: return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { it.isNotEmpty() }

            else -> (element as? JsonPrimitive)?.contentOrNull
                ?.split(',', '\n')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
        }
    }

    /**
     * `match_*` / `ignore_budget` 这类布尔开关：顶层优先，`extensions` 兜底。
     * 酒馆把它们多数放在 `extensions` 里。
     */
    private fun matchFlag(entry: JsonObject, extensions: JsonObject?, key: String): Boolean =
        entry.bool(key) ?: extBool(extensions, key) ?: false

    private fun extStr(obj: JsonObject?, key: String): String? = obj.str(key)

    private fun extInt(obj: JsonObject?, key: String): Int? = obj.int(key)

    private fun extBool(obj: JsonObject?, key: String): Boolean? = obj.bool(key)

    private fun JsonObject?.str(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.contentOrNull

    private fun JsonObject?.int(key: String): Int? = (this?.get(key) as? JsonPrimitive)?.intOrNull

    private fun JsonObject?.bool(key: String): Boolean? = (this?.get(key) as? JsonPrimitive)?.booleanOrNull

    /** 字符串数组字段：也兼容单个字符串（按逗号/换行拆）与数字项。 */
    private fun JsonObject.stringList(vararg keys: String): List<String> {
        for (key in keys) {
            when (val element = this[key]) {
                is JsonArray -> {
                    val values = element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                    if (values.isNotEmpty()) return values
                }

                is JsonPrimitive -> {
                    val text = element.contentOrNull ?: continue
                    val values = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                    if (values.isNotEmpty()) return values
                }

                else -> Unit
            }
        }
        return emptyList()
    }

    /** 导入后提示里的入口路径（按实际界面写）。 */
    const val WORLDBOOK_ENTRY_PATH = "设置 → 扩展管理 → 提示词 → 世界书"

    private const val DEFAULT_TAVERN_NAME = "导入的世界书"
    private const val DEFAULT_FENGYUE_NAME = "风月世界书"
    private const val FENGYUE_KEY_SEPARATOR = "@wb@"
    private const val DEFAULT_PRIORITY = 100
    private const val DEFAULT_INJECT_DEPTH = 4
    private const val DEFAULT_SCAN_DEPTH = 4
    private const val DEFAULT_GROUP_WEIGHT = 100
}

/**
 * 导入入口用的一行调用：判型是世界书就导成全局世界书并返回 true（入口据此不再建助手）。
 *
 * `AssistantImporter.kt` 里只加这一处分支，角色卡解析一行没动。
 */
suspend fun importStandaloneWorldbookIfAny(
    json: JsonObject,
    bookName: String = "",
    toaster: ToasterState,
): Boolean = StandaloneWorldbookImporter.importIfWorldbook(
    json = json,
    bookName = bookName,
    toaster = toaster,
)
