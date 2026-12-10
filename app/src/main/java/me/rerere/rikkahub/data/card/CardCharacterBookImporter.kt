package me.rerere.rikkahub.data.card

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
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
 * 角色卡里的 `character_book`（世界书）→ 全局 [Lorebook] + 绑定到这次导入的助手。
 *
 * ## 为什么要单独一个文件
 * 上游的角色卡导入（`ui/pages/assistant/detail/AssistantImporter.kt`）只把卡解析成
 * [Assistant]，回调也只有 `onUpdate(Assistant)`：函数签名里没有「写全局世界书」的入口，
 * 于是卡里的 `character_book` 整段被丢掉（`data.character_book` / `extensions.character_book`
 * 也都一样）。解析与写入放在这里，上游导入文件只多**一行**调用，rebase 不会撞车。
 *
 * ## 卡的哪个字段 → 上游哪个字段
 *
 * | 角色卡（`character_book.entries[]`） | 上游 [PromptInjection.RegexInjection] | 说明 |
 * |---|---|---|
 * | `content` | `content` | 为空的条目直接跳过（空注入没有意义） |
 * | `keys` | `keywords` | 兼容 `key`；**为空按常驻条目处理** |
 * | （`keys` 为空）或 `constant` | `constantActive` | 酒馆里"常驻/蓝灯"条目 |
 * | `enabled`（兼容 `disable` 取反） | `enabled` | 缺字段按 true |
 * | `insertion_order`（兼容 `order`） | `priority` | 卡里的 `priority` 只在没有前两者时兜底 |
 * | `case_sensitive` / `caseSensitive` | `caseSensitive` | 缺字段按 false |
 * | `position`（字符串或 0~4） | `position` | 与上游 `LorebookSerializer` 的世界书导入同一套映射 |
 * | `depth` | `injectDepth` | 缺字段按 4 |
 * | `role`（`system`/`user`/`assistant` 或 0/1/2） | `role` | 缺字段按 `SYSTEM`（世界书是背景设定） |
 * | （`character_book.scan_depth`）或条目 `scan_depth` | `scanDepth` | 缺字段按 4 |
 * | `use_regex` / `useRegex` | `useRegex` | 缺字段按 false（与上游世界书导入一致） |
 * | `name` → `comment` → 首个 key → `条目 N` | `name` | 上游 UI 按名字展示条目 |
 * | `id` | 仅用于兜底命名 | 上游条目 id 是 `Uuid`，不是卡的整数 id |
 * | `secondary_keys` / `keysecondary` | `secondaryKeys` | 二级触发词 |
 * | `selective` | `selective` | 缺字段时：有二级词即视为 selective |
 * | `selectiveLogic` / `selective_logic`（0~3 或名字） | `selectiveLogic` | 0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL |
 * | `match_whole_words` | `matchWholeWords` | 整词匹配 |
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
 * | `vectorized` | `vectorized` | 仅保留（本仓库暂无嵌入检索） |
 * | `match_persona_description` / `match_character_*` / `match_scenario` / `match_creator_notes` | 同名字段 | 扩展扫描面 |
 * | `ignore_budget` | `ignoreBudget` | 仅保留 |
 * | 书级 `name` / `description` | `Lorebook.name` / `description` | 内嵌书导入后 `isCharacterBook=true` |
 *
 * 仍未落地的只有书级容器字段 `token_budget` / `recursive_scanning` / `extensions`
 * （官方按书覆盖全局预算与递归开关，本仓库暂无对应全局设置，等第二批接 `Settings.worldInfo*`）。
 *
 * ## 去重
 * - 同一本世界书（**同 id**，或**同名且条目正文完全一致**）按条目内容合并：已有的条目不再堆叠，
 *   只追加卡里多出来的（重复导入同一张卡时新增 0 条）。
 * - 同名但条目不一样 = 另一本书：新建一本，名字依次尝试 `名字（卡名）`、`名字（2）`、`名字（3）`……
 */
object CardCharacterBookImporter : KoinComponent {

    /** 卡片里的世界书：名字 + 描述 + 已映射好的条目。 */
    data class CardCharacterBook(
        val name: String = "",
        val description: String = "",
        val entries: List<PromptInjection.RegexInjection> = emptyList(),
    )

    /** [merge] 的结果：写完的整份世界书列表、目标世界书 id、新增条目数与是否新建。 */
    data class MergeResult(
        val lorebooks: List<Lorebook>,
        val lorebookId: Uuid,
        val added: Int,
        val created: Boolean,
    )

    /** [plan] 的结果：新的世界书列表、新的助手列表、目标世界书 id、新增条目数。 */
    data class ImportPlan(
        val lorebooks: List<Lorebook>,
        val assistants: List<Assistant>,
        val lorebookId: Uuid?,
        val imported: Int,
    )

    /** 找不到 `character_book` 的卡：条数为 0，调用方不应改任何设置。 */
    const val NO_ENTRIES = 0

    // ==================== 解析 ====================

    /**
     * 从一整份角色卡 JSON 里取 `character_book`。
     *
     * 覆盖四处（按优先级）：顶层、`data.`、`extensions.`、`data.extensions.`。
     * 字段存在但值是 JSON null（chub 卡的常态）时按"没有世界书"处理，返回 null。
     */
    fun parseFromJson(json: JsonObject): CardCharacterBook? {
        val roots = buildList {
            add(json)
            json.asObjectOrNull("data")?.let { add(it) }
            json.asObjectOrNull("extensions")?.let { add(it) }
            json.asObjectOrNull("data")?.asObjectOrNull("extensions")?.let { add(it) }
        }
        return roots.firstNotNullOfOrNull { root -> parseBook(root["character_book"]) }
    }

    /**
     * 解析一段 `character_book`。
     *
     * @param element 可以是 `{name, entries:[...]}`，也兼容 `entries` 是 `{"0": {...}}` 的对象写法
     * @return 没有可用条目（不是对象 / entries 为空 / 条目全部缺 content）时返回 null
     */
    fun parseBook(element: JsonElement?): CardCharacterBook? {
        val book = element as? JsonObject ?: return null
        val scanDepth = book.intField("scan_depth")?.takeIf { it > 0 }
            ?: book.intField("scanDepth")?.takeIf { it > 0 }

        val entries = when (val raw = book["entries"]) {
            is JsonArray -> raw.mapIndexedNotNull { index, item ->
                (item as? JsonObject)?.let { parseEntry(it, index, scanDepth) }
            }

            is JsonObject -> raw.values.toList().mapIndexedNotNull { index, item ->
                (item as? JsonObject)?.let { parseEntry(it, index, scanDepth) }
            }

            else -> emptyList()
        }

        // 同一张卡里重复导出的同一条目只留一条（去重键是条目正文）
        val unique = entries.distinctBy { it.contentKey() }
        if (unique.isEmpty()) return null

        return CardCharacterBook(
            name = book.stringOrNull("name")?.trim().orEmpty(),
            description = book.stringOrNull("description")?.trim().orEmpty(),
            entries = unique,
        )
    }

    private fun parseEntry(
        entry: JsonObject,
        index: Int,
        bookScanDepth: Int?,
    ): PromptInjection.RegexInjection? {
        val content = entry.stringOrNull("content")?.takeIf { it.isNotBlank() } ?: return null

        val extensions = entry["extensions"] as? JsonObject
        val keywords = entry.stringList("keys", "key").filter { it.isNotBlank() }
        val secondaryKeys = entry.stringList("secondary_keys", "keysecondary", "secondaryKeys")
            .filter { it.isNotBlank() }
        val cardId = entry.intField("id")
        val name = entry.stringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: entry.stringOrNull("comment")?.trim()?.takeIf { it.isNotEmpty() }
            ?: keywords.firstOrNull()
            ?: cardId?.let { "条目 ${it + 1}" }
            ?: "条目 ${index + 1}"
        val probability = (entry.intField("probability") ?: 100).coerceIn(0, 100)

        return PromptInjection.RegexInjection(
            id = Uuid.random(),
            name = name,
            // 兼容 `disable`（酒馆世界书文件的写法）取反
            enabled = entry.boolField("enabled") ?: entry.boolField("disable")?.let { !it } ?: true,
            // 酒馆里 insertion_order 就是排序优先级；卡的 priority 只在缺它时兜底
            priority = entry.intField("insertion_order")
                ?: entry.intField("order")
                ?: entry.intField("priority")
                ?: DEFAULT_INSERTION_ORDER,
            position = parsePosition(entry["position"]),
            content = content,
            injectDepth = entry.intField("depth")?.coerceAtLeast(0) ?: DEFAULT_INJECT_DEPTH,
            role = parseRole(entry["role"]),
            keywords = keywords,
            secondaryKeys = secondaryKeys,
            // 老卡（酒馆 1.10 之前）只有 secondary_keys 没有 selective：有二级词即视为选择性触发
            selective = entry.boolField("selective") ?: secondaryKeys.isNotEmpty(),
            selectiveLogic = parseSelectiveLogic(entry["selectiveLogic"] ?: entry["selective_logic"]),
            useRegex = entry.boolField("use_regex") ?: entry.boolField("useRegex") ?: false,
            caseSensitive = entry.boolField("case_sensitive")
                ?: entry.boolField("caseSensitive")
                ?: false,
            matchWholeWords = entry.boolField("match_whole_words")
                ?: entry.boolField("matchWholeWords")
                ?: extBoolField(extensions, "match_whole_words")
                ?: false,
            scanDepth = entry.intField("scan_depth")?.takeIf { it > 0 }
                ?: entry.intField("scanDepth")?.takeIf { it > 0 }
                ?: bookScanDepth
                ?: DEFAULT_SCAN_DEPTH,
            // 没有触发词 = 常驻条目（酒馆的"蓝灯"）；卡里显式写 constant: true 也一样
            constantActive = (entry.boolField("constant") ?: false) || keywords.isEmpty(),
            probability = probability,
            useProbability = entry.boolField("useProbability")
                ?: entry.boolField("use_probability")
                ?: extBoolField(extensions, "useProbability")
                ?: extBoolField(extensions, "use_probability")
                // 只写了 probability 没写开关的老卡：按"写概率即启用"兜底
                ?: (entry.intField("probability") != null && probability != 100),
            group = entry.stringOrNull("group") ?: extStringField(extensions, "group") ?: "",
            groupWeight = entry.intField("group_weight")
                ?: entry.intField("groupWeight")
                ?: extIntField(extensions, "group_weight")
                ?: DEFAULT_GROUP_WEIGHT,
            groupOverride = entry.boolField("group_override")
                ?: entry.boolField("groupOverride")
                ?: extBoolField(extensions, "group_priority")
                ?: false,
            groupPriority = entry.boolField("group_priority")
                ?: entry.boolField("groupPriority")
                ?: extBoolField(extensions, "group_priority")
                ?: false,
            inclusionGroup = parseInclusionGroup(entry["inclusion_group"] ?: extensions?.get("inclusion_group")),
            useGroupScoring = entry.boolField("use_group_scoring")
                ?: entry.boolField("useGroupScoring")
                ?: extBoolField(extensions, "use_group_scoring")
                ?: false,
            sticky = parseIntOrBool(entry["sticky"]) ?: extIntField(extensions, "sticky") ?: 0,
            cooldown = entry.intField("cooldown") ?: extIntField(extensions, "cooldown") ?: 0,
            delay = entry.intField("delay") ?: extIntField(extensions, "delay") ?: 0,
            excludeRecursion = entry.boolField("exclude_recursion")
                ?: entry.boolField("excludeRecursion")
                ?: extBoolField(extensions, "exclude_recursion")
                ?: false,
            preventRecursion = entry.boolField("prevent_recursion")
                ?: entry.boolField("preventRecursion")
                ?: extBoolField(extensions, "prevent_recursion")
                ?: false,
            delayUntilRecursion = parseDelayUntilRecursion(
                entry["delay_until_recursion"]
                    ?: entry["delayUntilRecursion"]
                    ?: extensions?.get("delay_until_recursion"),
            ),
            triggers = entry.stringList("triggers") + stringListOf(extensions, "triggers"),
            displayIndex = entry.intField("display_index")
                ?: extIntField(extensions, "display_index")
                ?: 0,
            displayPosition = entry.intField("display_position")
                ?: extIntField(extensions, "display_position")
                ?: 0,
            automationId = entry.stringOrNull("automation_id")
                ?: extStringField(extensions, "automation_id")
                ?: "",
            vectorized = entry.boolField("vectorized") ?: false,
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
     * 注入位置：字符串（`before_char` / `after_char` / `at_depth` / 枚举名）或酒馆的 0~7。
     *
     * 0~7 按官方 `world_info_position` 一一对应（0 before_char 1 after_char 2 ANTop 3 ANBottom
     * 4 atDepth 5 EMTop 6 EMBottom 7 outlet）；ANTop/ANBottom 与 outlet 本仓库没有对应锚点，
     * 分别落到 `AT_DEPTH`（用条目自带的 depth）与 `AFTER_CHARACTER`（与源仓库 `mapTavernPosition` 一致）。
     * 缺字段 / 认不出的字符串仍落 `AFTER_SYSTEM_PROMPT`（保持老卡行为）。
     */
    private fun parsePosition(element: JsonElement?): InjectionPosition {
        val primitive = element as? JsonPrimitive ?: return InjectionPosition.AFTER_SYSTEM_PROMPT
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
            "after_char", "after_character_definition", "after_an" -> InjectionPosition.AFTER_CHARACTER
            "before_author_note", "after_author_note", "an_top", "an_bottom", "author_note" -> InjectionPosition.AT_DEPTH
            "top_of_chat", "top" -> InjectionPosition.TOP_OF_CHAT
            "bottom_of_chat", "bottom" -> InjectionPosition.BOTTOM_OF_CHAT
            "after_dialog" -> InjectionPosition.AFTER_DIALOG
            "antagonize" -> InjectionPosition.ANTAGONIZE
            "before_example_messages", "em_top" -> InjectionPosition.EM_TOP
            "after_example_messages", "em_bottom" -> InjectionPosition.EM_BOTTOM
            "at_depth", "atdepth", "depth" -> InjectionPosition.AT_DEPTH
            else -> InjectionPosition.AFTER_SYSTEM_PROMPT
        }
    }

    /** 注入角色：`system` / `user` / `assistant` 或酒馆的 0/1/2；缺字段按 SYSTEM。 */
    private fun parseRole(element: JsonElement?): MessageRole {
        val primitive = element as? JsonPrimitive ?: return MessageRole.SYSTEM
        primitive.intOrNull?.let { value ->
            return when (value) {
                1 -> MessageRole.USER
                2 -> MessageRole.ASSISTANT
                else -> MessageRole.SYSTEM
            }
        }
        return when (primitive.contentOrNull?.trim()?.lowercase()) {
            "user", "human" -> MessageRole.USER
            "assistant", "ai" -> MessageRole.ASSISTANT
            else -> MessageRole.SYSTEM
        }
    }

    // ==================== 合并 ====================

    /**
     * 把卡里的世界书并进现有世界书列表。
     *
     * - 指定了 [targetId]（同 id）时一定合并进那本世界书，按条目正文补齐缺的条目；
     * - 同名**且条目正文完全一致**时视为同一本世界书（重复导入同一张卡），不再堆一层；
     * - 同名但条目不一样：这是另一本书，新建一本并用 `名字（卡名）` / `名字（序号）` 区分。
     *
     * @param targetId 已知的目标世界书 id（同一个 id 的世界书一定合并进它，不再看名字）
     * @param assistantName 名字冲突时用来区分的卡名
     */
    fun merge(
        existing: List<Lorebook>,
        book: CardCharacterBook,
        assistantName: String = "",
        targetId: Uuid? = null,
    ): MergeResult {
        val bookName = book.name.trim()
        val cardKeys = book.entries.map { it.contentKey() }.toSet()
        val target = targetId?.let { id -> existing.firstOrNull { it.id == id } }
            ?: bookName.takeIf { it.isNotEmpty() }?.let { name ->
                existing.firstOrNull { lorebook ->
                    lorebook.name == name && lorebook.entries.map { it.contentKey() }.toSet() == cardKeys
                }
            }

        if (target == null) {
            val lorebook = Lorebook(
                id = Uuid.random(),
                name = uniqueName(
                    base = bookName.ifEmpty { fallbackName(assistantName) },
                    existingNames = existing.map { it.name },
                    assistantName = assistantName,
                ),
                description = book.description,
                enabled = true,
                entries = book.entries,
                // 来自角色卡内嵌 character_book：官方 world_info_character_str
                isCharacterBook = true,
            )
            return MergeResult(
                lorebooks = existing + lorebook,
                lorebookId = lorebook.id,
                added = book.entries.size,
                created = true,
            )
        }

        // 同一本世界书：按条目正文合并，已经有的条目不再堆一层
        val existingKeys = target.entries.map { it.contentKey() }.toSet()
        val fresh = book.entries.filterNot { it.contentKey() in existingKeys }
        if (fresh.isEmpty()) {
            return MergeResult(lorebooks = existing, lorebookId = target.id, added = 0, created = false)
        }
        val merged = target.copy(entries = target.entries + fresh)
        return MergeResult(
            lorebooks = existing.map { if (it.id == target.id) merged else it },
            lorebookId = target.id,
            added = fresh.size,
            created = false,
        )
    }

    /**
     * 纯函数的"导入计划"：算出新的世界书列表、新的助手列表（把新 id 挂上去）与新增条数。
     *
     * 调用方拿它去**一次**设置更新里同时写 `Settings.lorebooks` 与 `Settings.assistants`。
     * 没有世界书时原样返回两个列表（`imported = 0`），调用方不该写设置。
     */
    fun plan(
        lorebooks: List<Lorebook>,
        assistants: List<Assistant>,
        assistant: Assistant,
        book: CardCharacterBook?,
    ): ImportPlan {
        if (book == null || book.entries.isEmpty()) {
            return ImportPlan(lorebooks = lorebooks, assistants = assistants, lorebookId = null, imported = NO_ENTRIES)
        }
        val merged = merge(existing = lorebooks, book = book, assistantName = assistant.name)
        val bound = assistants.map { current ->
            if (current.id == assistant.id) {
                current.copy(lorebookIds = current.lorebookIds + merged.lorebookId)
            } else {
                current
            }
        }
        return ImportPlan(
            lorebooks = merged.lorebooks,
            assistants = bound,
            lorebookId = merged.lorebookId,
            imported = merged.added,
        )
    }

    // ==================== 写入（唯一一次设置更新） ====================

    /**
     * 导入入口：解析卡里的世界书 → **一次**设置更新里写世界书并把它挂到 [assistant] 上。
     *
     * 助手是在 `onImport(assistant)` 之后由界面异步落库的，所以这里先等它出现在设置里
     * （正常情况下第一次读就已经在了），再把两份数据放在同一次 `update` 里写，绝不分开写两次。
     *
     * @return 新增条目数；没有 `character_book` 时返回 0 且不碰设置
     */
    suspend fun importFor(
        assistant: Assistant,
        json: JsonObject,
        toaster: ToasterState,
    ): Int {
        val book = parseFromJson(json) ?: return NO_ENTRIES
        val store: SettingsStore = get()

        withTimeoutOrNull(ASSISTANT_WAIT_MS) {
            store.settingsFlow.first { settings -> settings.assistants.any { it.id == assistant.id } }
        }

        var imported = NO_ENTRIES
        store.update { settings ->
            // 导入角色卡时助手可能还没进 Settings（UI 那边紧接着才落库）；
            // 原来的实现等 3 秒超时再绑定，超时就绑不上。这里直接按 id 补齐再绑定，
            // UI 之后 addAssistant 也是同 id 合并（见 AssistantVM.addAssistant），不会冲掉。
            val assistants = if (settings.assistants.any { it.id == assistant.id }) {
                settings.assistants
            } else {
                settings.assistants + assistant
            }
            val plan = plan(
                lorebooks = settings.lorebooks,
                assistants = assistants,
                assistant = assistant,
                book = book,
            )
            imported = plan.imported
            if (plan.lorebookId == null) {
                settings
            } else {
                settings.copy(lorebooks = plan.lorebooks, assistants = plan.assistants)
            }
        }

        if (imported > NO_ENTRIES) {
            toaster.show("已一并导入 $imported 条世界书条目", ToastType.Success)
        }
        return imported
    }

    // ==================== 小工具 ====================

    /** 条目去重键：正文（换行统一、去首尾空白）。 */
    private fun PromptInjection.RegexInjection.contentKey(): String =
        content.trim().replace("\r\n", "\n")

    /** 卡里没写世界书名时的兜底：用助手（角色）名。 */
    private fun fallbackName(assistantName: String): String {
        val name = assistantName.trim()
        return if (name.isEmpty()) "角色卡世界书" else "$name 的世界书"
    }

    private fun uniqueName(base: String, existingNames: List<String>, assistantName: String): String {
        if (base !in existingNames) return base
        val cardName = assistantName.trim().ifEmpty { "角色卡" }
        val withCardName = "$base（$cardName）"
        if (withCardName !in existingNames) return withCardName
        var index = 2
        while ("$base（$index）" in existingNames) index++
        return "$base（$index）"
    }

    private fun JsonObject.intField(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.boolField(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    // ---------- 新落地的扩展字段取值 ----------

    /** `selectiveLogic`：0~3 或 `and_any`/`not_all`… 或枚举名；认不出回落 AND_ANY。 */
    private fun parseSelectiveLogic(element: JsonElement?): SelectiveLogic {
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

    /** `delay_until_recursion`：true=1、false/null=0、数字/数字字符串=N。认不出按 0。 */
    private fun parseDelayUntilRecursion(element: JsonElement?): Int {
        val content = (element as? JsonPrimitive)?.contentOrNull ?: return 0
        content.toBooleanStrictOrNull()?.let { return if (it) 1 else 0 }
        return content.toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    /** 数字或布尔（`sticky: true` 这种旧写法）→ Int。 */
    private fun parseIntOrBool(element: JsonElement?): Int? {
        val primitive = element as? JsonPrimitive ?: return null
        primitive.intOrNull?.let { return it }
        return primitive.contentOrNull?.toBooleanStrictOrNull()?.let { if (it) 1 else 0 }
    }

    /** `inclusion_group`：数组或逗号分隔字符串。 */
    private fun parseInclusionGroup(element: JsonElement?): String = when (element) {
        null -> ""
        is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(",")

        else -> (element as? JsonPrimitive)?.contentOrNull ?: ""
    }

    private fun stringListOf(extensions: JsonObject?, key: String): List<String> {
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

    /** `match_*` / `ignore_budget`：顶层优先，`extensions` 兜底。 */
    private fun matchFlag(entry: JsonObject, extensions: JsonObject?, key: String): Boolean =
        entry.boolField(key) ?: extBoolField(extensions, key) ?: false

    private fun extStringField(extensions: JsonObject?, key: String): String? =
        (extensions?.get(key) as? JsonPrimitive)?.contentOrNull

    private fun extIntField(extensions: JsonObject?, key: String): Int? =
        (extensions?.get(key) as? JsonPrimitive)?.intOrNull

    private fun extBoolField(extensions: JsonObject?, key: String): Boolean? =
        (extensions?.get(key) as? JsonPrimitive)?.booleanOrNull

    /** 字符串数组字段：也兼容单个字符串（按逗号/换行拆）与数字项。 */
    private fun JsonObject.stringList(vararg keys: String): List<String> {
        for (key in keys) {
            when (val element = this[key]) {
                is JsonArray -> return element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                is JsonPrimitive -> {
                    val text = element.contentOrNull ?: continue
                    return text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                }

                else -> Unit
            }
        }
        return emptyList()
    }

    private const val DEFAULT_INSERTION_ORDER = 100
    private const val DEFAULT_INJECT_DEPTH = 4
    private const val DEFAULT_SCAN_DEPTH = 4
    private const val DEFAULT_GROUP_WEIGHT = 100

    /** 等助手落库的上限：超时就只写世界书（书还在，用户能手动挂上），不阻塞导入。 */
    private const val ASSISTANT_WAIT_MS = 3_000L
}

/**
 * 导入助手时把卡里的 `character_book` 一并导成世界书并绑到这个助手上，提示新增条数。
 *
 * `AssistantImporter.kt` 里只加这一行调用；没有 `character_book` 的卡返回 0、不弹提示、
 * 不改任何设置，行为与移植前完全一致。
 */
suspend fun importAssistantWithCharacterBook(
    assistant: Assistant,
    json: JsonObject,
    toaster: ToasterState,
): Int = CardCharacterBookImporter.importFor(assistant = assistant, json = json, toaster = toaster)
