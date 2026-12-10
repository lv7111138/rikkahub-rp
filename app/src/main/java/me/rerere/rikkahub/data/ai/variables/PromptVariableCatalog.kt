package me.rerere.rikkahub.data.ai.variables

import me.rerere.rikkahub.data.ai.macros.MacroEngine
import me.rerere.rikkahub.data.ai.macros.MacroGroup
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.templateVariables

/**
 * 提示词编辑页「可用变量」的数据源。
 *
 * ## 为什么不手抄清单
 * 手抄的清单迟早和真实渲染走散——用户插进一个客户端根本不替换的 `{{xxx}}`，点了没反应。
 * 所以三组 key 全部**现算**：
 * - 基础占位符 ← [DefaultPlaceholderProvider.placeholders]（宏引擎的 legacy 表就是这张表）；
 * - 宏 ← [MacroEngine.macroCatalog]（宏引擎自己的登记表，解析实现与目录同一处维护）；
 * - 模板变量 ← [templateVariables]（`TemplateTransformer` 渲染 Pebble 时真正喂进去的那张表）。
 *
 * 分组标题沿用源仓库那套（基础占位符 / 角色 / 消息 / 时间 / 变量 / 条件 / 随机与工具 / 模板变量）。
 *
 * 只用纯 Kotlin 数据结构：@Composable 的显示名留在上游 UI 里，方便 JVM 单测穷举。
 */
enum class PromptVariableGroup(val title: String) {
    PLACEHOLDER("基础占位符"),
    CHARACTER("角色"),
    MESSAGE("消息"),
    TIME("时间"),
    VARIABLE("变量"),
    CONDITION("条件"),
    ENVIRONMENT("环境"),
    RANDOM_TOOL("随机与工具"),

    /** Pebble 消息模板（`TemplateTransformer`）的变量，不是宏引擎的宏。 */
    MACRO("模板变量"),
}

/** 宏引擎分组 → 目录分组（同序同义，名称常量一一对应）。 */
internal fun MacroGroup.toPromptGroup(): PromptVariableGroup = when (this) {
    MacroGroup.CHARACTER -> PromptVariableGroup.CHARACTER
    MacroGroup.MESSAGE -> PromptVariableGroup.MESSAGE
    MacroGroup.TIME -> PromptVariableGroup.TIME
    MacroGroup.VARIABLE -> PromptVariableGroup.VARIABLE
    MacroGroup.CONDITION -> PromptVariableGroup.CONDITION
    MacroGroup.ENVIRONMENT -> PromptVariableGroup.ENVIRONMENT
    MacroGroup.RANDOM_TOOL -> PromptVariableGroup.RANDOM_TOOL
}

/** 一个可以插进提示词的变量。 */
data class PromptVariable(
    val key: String,
    val group: PromptVariableGroup,
    val description: String,
) {
    /**
     * 插入编辑器时的字面量：`{{key}}`。
     *
     * `key` 对功能性宏是整段语法（如 `setvar::变量名::值`），包上花括号即为可用示例，
     * 用户点击后自己改参数即可。
     */
    val insertion: String get() = "{{$key}}"
}

object PromptVariableCatalog {

    /** 「基础占位符」组的 key：宏引擎 legacy 表（= 上游 PlaceholderTransformer 那张表）。 */
    val placeholderKeys: List<String> = DefaultPlaceholderProvider.placeholders.keys.toList()

    /** 「宏」各组的 key：宏引擎登记表，顺序即源仓库 `macroCatalog` 的登记顺序。 */
    val macroKeys: List<String> = MacroEngine.macroCatalog.map { it.syntax }

    /** 「模板变量」组的原始来源：Pebble 渲染时喂进去的变量表（含被宏引擎抢走的同名宏）。 */
    val pebbleVariableKeys: List<String> = templateVariables("", "", "", "").keys.toList()

    /**
     * 宏引擎先吃掉的宏名（占位符 key + 宏语法第一段，统一小写）。
     *
     * 输入链顺序是 `PlaceholderTransformer`（宏）在前、`TemplateTransformer`（Pebble）在后，
     * 所以 `{{time}}` / `{{date}}` 会在到达 Pebble 之前就被宏引擎替换掉，
     * Pebble 表里的同名变量实际不可达——目录不能把它们列进「模板变量」组骗用户。
     */
    val engineOwnedNames: Set<String> = buildSet {
        placeholderKeys.forEach { add(it.lowercase()) }
        macroKeys.forEach { add(it.substringBefore("::").substringBefore(' ').lowercase()) }
    }

    /** 「模板变量」组实际可见的 key：Pebble 变量表 - 宏引擎先吃掉的同名宏。 */
    val templateKeys: List<String> = pebbleVariableKeys.filterNot { it.lowercase() in engineOwnedNames }

    /**
     * 中文说明（仅显示用）。上游新增 key 时缺一条只会显示成空说明，
     * 不会让目录少一项、更不会让 `{{key}}` 变成无效变量。
     */
    private val PLACEHOLDER_DESCRIPTIONS: Map<String, String> = mapOf(
        "cur_date" to "今天的日期（按系统语言本地化）",
        "model_id" to "当前模型的 ID",
        "model_name" to "当前模型的显示名",
        "locale" to "系统语言",
        "timezone" to "系统时区",
        "system_version" to "Android 版本",
        "device_info" to "设备厂商与型号",
        "battery_level" to "当前电量百分比",
        "nickname" to "用户昵称",
        "char" to "当前助手名字",
        "user" to "用户昵称（与 nickname 同源）",
    )

    private val TEMPLATE_DESCRIPTIONS: Map<String, String> = mapOf(
        "message" to "当前这条消息的正文（消息模板默认就是 {{ message }}）",
        "role" to "消息角色，小写：user / assistant / system / tool",
        "time" to "消息发送时间（本地时间字符串）",
        "date" to "消息发送日期（本地日期字符串）",
    )

    private val placeholderVariables: List<PromptVariable> = placeholderKeys.map { key ->
        PromptVariable(
            key = key,
            group = PromptVariableGroup.PLACEHOLDER,
            description = PLACEHOLDER_DESCRIPTIONS[key].orEmpty(),
        )
    }

    /** 宏条目：key/说明/分组全部来自宏引擎自己的目录，不在这里重复登记。 */
    private val macroVariables: List<PromptVariable> = MacroEngine.macroCatalog.map { entry ->
        PromptVariable(
            key = entry.syntax,
            group = entry.group.toPromptGroup(),
            description = entry.description,
        )
    }

    /**
     * 「模板变量」不进目录。
     *
     * `{{message}}` / `{{role}}` / `{{time}}` / `{{date}}` 只在助手的**消息模板**
     * （`Assistant.messageTemplate`，由 `TemplateTransformer` 渲染）里才有值；
     * 把它们列在系统提示词的「可用变量」里，用户插进去只会得到字面量 —— 这就是误导。
     * 消息模板那栏自己有默认值 `{{ message }}` 和说明，不需要这份目录再列一次。
     */
    @Suppress("unused")
    private val templatePromptVariables: List<PromptVariable> = emptyList()

    /** 全部变量，按分组顺序排列。 */
    val variables: List<PromptVariable> = placeholderVariables + macroVariables + templatePromptVariables

    /** 分组视图，空分组自动隐藏。 */
    val groups: List<Pair<PromptVariableGroup, List<PromptVariable>>> =
        PromptVariableGroup.entries.mapNotNull { group ->
            variables.filter { it.group == group }.takeIf { it.isNotEmpty() }?.let { group to it }
        }

    fun variablesOf(group: PromptVariableGroup): List<PromptVariable> =
        variables.filter { it.group == group }

    fun find(key: String): PromptVariable? = variables.firstOrNull { it.key == key }

    /** `key` → `{{key}}`；目录外/空 key 返回 null，调用方据此不插入。 */
    fun insertionOf(key: String): String? = find(key)?.insertion
}
