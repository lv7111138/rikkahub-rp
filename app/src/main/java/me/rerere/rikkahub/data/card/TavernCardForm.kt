package me.rerere.rikkahub.data.card

import me.rerere.rikkahub.data.model.TavernAsset
import me.rerere.rikkahub.data.model.TavernCharacterData

/**
 * 酒馆角色卡的「表单态」—— 角色卡页里那一屏可编辑字段的快照。
 *
 * ## 为什么单独抽一份
 * `TavernCharacterData` 是**数据模型**：它同时装着页面不该碰的东西（`spec` / `specVersion` /
 * `extensionsRaw` / `embeddedBook` / `nickname` / `source` / 时间戳 …）。如果让 UI 直接拿着
 * `TavernCharacterData` 做 `copy(...)`，每加一个编辑框就要在页面里写一遍「哪些字段能改」，
 * 漏一个就是悄悄丢字段。
 *
 * 这里把「**可编辑的那一部分**」定成一个独立的 data class：
 * - [toForm] 从模型取值；
 * - [applyTo] 把表单写回模型，**没在表单里的字段原样保留**（`embeddedBook` / `extensionsRaw` /
 *   `assets` 之外的所有原始 JSON 都不会被这条路径改掉）。
 *
 * 两边合起来就是「字段不丢」的单测（见 `TavernCardFormTest`）。
 *
 * ## 空值约定
 * 酒馆的数组字段（`tags` / `alternate_greetings` / `group_only_greetings`）在**导入**时会被
 * `TavernCardDataParser.parseStringArray` 过滤掉空串。表单写回时用同一套规则（[filterBlank]），
 * 这样「导出 JSON 再导入」不会因为一个空标签/空开场白而对不上。
 *
 * 移植自源仓库 `ui/pages/assistant/detail/TavernCharacterCard.kt` 的可编辑字段集合
 * （源仓库那 8 个 `FieldSpec` + 备选开场白 + 深度提示 + 资源文件），字段名与源仓库逐字对应。
 */
data class TavernCardForm(
    val name: String = "",
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMessage: String = "",
    val mesExample: String = "",
    val creatorNotes: String = "",
    val systemPrompt: String = "",
    val postHistoryInstructions: String = "",
    val alternateGreetings: List<String> = emptyList(),
    val groupOnlyGreetings: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val creator: String = "",
    val characterVersion: String = "",
    // 官方深度提示（extensions.depth_prompt）
    val depthPrompt: String = "",
    val depthPromptDepth: Int = 4,
    val depthPromptRole: String = DEPTH_ROLE_SYSTEM,
    val assets: List<TavernAsset> = emptyList(),
) {
    /** 导出时用的呈现名：卡名优先，其次助手名。 */
    fun displayName(fallback: String = ""): String = name.ifBlank { fallback }.ifBlank { "角色卡" }

    companion object {
        const val DEPTH_ROLE_SYSTEM = "system"
        const val DEPTH_ROLE_USER = "user"
        const val DEPTH_ROLE_ASSISTANT = "assistant"

        /** 深度提示的 role 只有这三个取值（官方 spec）。 */
        val DEPTH_ROLES = listOf(DEPTH_ROLE_SYSTEM, DEPTH_ROLE_USER, DEPTH_ROLE_ASSISTANT)

        /** 把 role 规整成三个官方取值之一（页面下拉/单选直接用）。 */
        fun normalizeDepthRole(raw: String): String {
            val value = raw.trim().lowercase()
            return if (value in DEPTH_ROLES) value else DEPTH_ROLE_SYSTEM
        }

        /** 逗号（中英文）分隔 → 列表，与导入端的空白过滤保持一致。 */
        fun splitList(raw: String): List<String> =
            raw.split(',', '，', '\n').map { it.trim() }.filter { it.isNotBlank() }

        /** 列表 → 逗号分隔文本（页面输入框回显）。 */
        fun joinList(values: List<String>): String = values.joinToString(", ")

        private fun List<String>.filterBlank(): List<String> = filter { it.isNotBlank() }
    }
}

/** 模型 → 表单。只取可编辑字段，其余字段留在模型里。 */
fun TavernCharacterData.toForm(): TavernCardForm = TavernCardForm(
    name = name,
    description = description,
    personality = personality,
    scenario = scenario,
    firstMessage = firstMessage,
    mesExample = mesExample,
    creatorNotes = creatorNotes,
    systemPrompt = systemPrompt,
    postHistoryInstructions = postHistoryInstructions,
    alternateGreetings = alternateGreetings.filter { it.isNotBlank() },
    groupOnlyGreetings = groupOnlyGreetings.filter { it.isNotBlank() },
    tags = tags.filter { it.isNotBlank() },
    creator = creator,
    characterVersion = characterVersion,
    depthPrompt = depthPrompt,
    depthPromptDepth = depthPromptDepth,
    depthPromptRole = TavernCardForm.normalizeDepthRole(depthPromptRole),
    assets = assets,
)

/**
 * 表单 → 模型。
 *
 * [base] 提供表单管不到的那些字段（`spec` / `extensionsRaw` / `embeddedBook` / 时间戳 …），
 * 所以这个函数**只在编辑已有卡时用**；从零造卡请直接 `TavernCharacterData(...)`。
 */
fun TavernCardForm.applyTo(base: TavernCharacterData): TavernCharacterData = base.copy(
    name = name,
    description = description,
    personality = personality,
    scenario = scenario,
    firstMessage = firstMessage,
    mesExample = mesExample,
    creatorNotes = creatorNotes,
    systemPrompt = systemPrompt,
    postHistoryInstructions = postHistoryInstructions,
    alternateGreetings = alternateGreetings.filter { it.isNotBlank() },
    groupOnlyGreetings = groupOnlyGreetings.filter { it.isNotBlank() },
    tags = tags.filter { it.isNotBlank() },
    creator = creator,
    characterVersion = characterVersion,
    depthPrompt = depthPrompt,
    depthPromptDepth = depthPromptDepth.coerceAtLeast(0),
    depthPromptRole = TavernCardForm.normalizeDepthRole(depthPromptRole),
    assets = assets,
)

/** 表单 → 模型（简写，页面里读起来更像一次「保存」。） */
fun TavernCardForm.into(base: TavernCharacterData): TavernCharacterData = applyTo(base)

// ==================== 备选开场白（增删改） ====================

fun TavernCardForm.withAlternateGreetingAdded(value: String = ""): TavernCardForm =
    copy(alternateGreetings = alternateGreetings + value)

fun TavernCardForm.withAlternateGreetingUpdated(index: Int, value: String): TavernCardForm {
    if (index !in alternateGreetings.indices) return this
    return copy(alternateGreetings = alternateGreetings.toMutableList().apply { set(index, value) })
}

fun TavernCardForm.withAlternateGreetingRemoved(index: Int): TavernCardForm {
    if (index !in alternateGreetings.indices) return this
    return copy(alternateGreetings = alternateGreetings.toMutableList().apply { removeAt(index) })
}

// ==================== 群聊开场白（同构操作） ====================

fun TavernCardForm.withGroupOnlyGreetingAdded(value: String = ""): TavernCardForm =
    copy(groupOnlyGreetings = groupOnlyGreetings + value)

fun TavernCardForm.withGroupOnlyGreetingUpdated(index: Int, value: String): TavernCardForm {
    if (index !in groupOnlyGreetings.indices) return this
    return copy(groupOnlyGreetings = groupOnlyGreetings.toMutableList().apply { set(index, value) })
}

fun TavernCardForm.withGroupOnlyGreetingRemoved(index: Int): TavernCardForm {
    if (index !in groupOnlyGreetings.indices) return this
    return copy(groupOnlyGreetings = groupOnlyGreetings.toMutableList().apply { removeAt(index) })
}

// ==================== 标签 ====================

fun TavernCardForm.withTagAdded(tag: String): TavernCardForm {
    val value = tag.trim()
    if (value.isBlank() || tags.contains(value)) return this
    return copy(tags = tags + value)
}

fun TavernCardForm.withTagRemoved(tag: String): TavernCardForm = copy(tags = tags - tag)

fun TavernCardForm.withTagsReplaced(raw: String): TavernCardForm =
    copy(tags = TavernCardForm.splitList(raw).distinct())

// ==================== 资源文件（assets） ====================

fun TavernCardForm.withAssetAdded(asset: TavernAsset = TavernAsset()): TavernCardForm =
    copy(assets = assets + asset)

fun TavernCardForm.withAssetUpdated(index: Int, asset: TavernAsset): TavernCardForm {
    if (index !in assets.indices) return this
    return copy(assets = assets.toMutableList().apply { set(index, asset) })
}

fun TavernCardForm.withAssetRemoved(index: Int): TavernCardForm {
    if (index !in assets.indices) return this
    return copy(assets = assets.toMutableList().apply { removeAt(index) })
}
