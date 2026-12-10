package me.rerere.rikkahub.data.ai.macros

import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.transformers.PlaceholderCtx
import java.time.LocalDateTime

/**
 * 宏目录分组（源仓库 `MacroEntry.group` 的强类型版）。
 *
 * 分组标题只在「可用变量」目录里显示，宏解析本身不看分组；
 * 目录（[MacroEngine.macroCatalog]）与解析实现共用同一份登记表，新增宏只改一处。
 */
enum class MacroGroup(val title: String) {
    CHARACTER("角色"),
    MESSAGE("消息"),
    TIME("时间"),
    VARIABLE("变量"),
    CONDITION("条件"),
    ENVIRONMENT("环境"),
    RANDOM_TOOL("随机与工具"),
}

/** 宏目录条目：`syntax` 是插入模板（`{{syntax}}` 即可用），`description` 是中文说明。 */
data class MacroEntry(
    val syntax: String,
    val description: String,
    val group: MacroGroup,
)

/**
 * 宏求值上下文。
 *
 * 源仓库把它摊在 `PlaceholderCtx` 上（因为那时 PlaceholderCtx 就是整条生成管线的上下文）；
 * 目标仓库的 `PlaceholderCtx` 只服务上游那 11 个基础占位符，所以这里单包一层：
 * - [placeholder]：交给上游 `DefaultPlaceholderProvider` 的 resolver 用（`{{cur_date}}` 等）；
 * - 其余字段是酒馆宏要用的消息/会话信息，目标仓库的 `PlaceholderCtx` 里没有。
 */
data class MacroContext(
    val placeholder: PlaceholderCtx,
    /** 本轮请求的完整消息列表（`{{input}}`、`{{lastMessage}}`、`{{allChatRange}}` 用）。 */
    val messages: List<UIMessage> = emptyList(),
    /** 会话 id（变量作用域）；目标仓库的 `TransformerContext.conversationId` 是 String。 */
    val conversationId: String? = null,
    /** 本仓库没有 `GenerationType` 枚举；有值时原样返回，没有时 `{{lastGenerationType}}` 返回 `normal`。 */
    val generationType: String? = null,
    /** 本轮冻结快照（时间族/位置族宏），null 表示不冻结。 */
    val turnFrozen: TurnMacroSnapshot? = null,
    /** 本轮首步为 true：允许 setvar/incvar 等执行副作用；复用冻结快照的后续步骤为 false。 */
    val allowVarMutations: Boolean = true,
    /**
     * 缓存友好开关：由 `Assistant.cacheFriendlyTimeMacros` / `cacheFriendlyRandomMacros`
     * 传进来（源仓库同名字段，默认都开启）。关掉对应开关 → 时间宏实时取值、随机宏真随机。
     */
    val cacheFriendlyTimeMacros: Boolean = true,
    val cacheFriendlyRandomMacros: Boolean = true,
)

/**
 * 按用户轮冻结的宏取值快照（首步生成，同一轮的后续 agentic 步骤复用）：
 * - frozenTime：时间族宏（`{{datetimeformat}}`/`{{time}}`）共用的冻结时间点
 * - frozenLastIndex：`{{allChatRange}}` 冻结的 lastIndex
 * - frozenLastCharText：`{{lastCharMessage}}` 冻结值（第 2 步起 messages 末尾已是本轮生成的回复）
 */
class TurnMacroSnapshot(
    val frozenTime: LocalDateTime,
    val frozenLastIndex: Int,
    val frozenLastCharText: String,
)

/**
 * 变量存取接口（源仓库同名接口，逐字保留）：local 以 chatKey（会话 id）为作用域，global 全局。
 *
 * 生产实现是 [SettingsMacroVars]（落 DataStore，重启不丢）；纯 JVM 单测用
 * `InMemoryMacroVars`（测试源集里的替身，不写盘）。
 */
interface MacroVars {
    fun get(chatKey: String?, name: String): String?
    fun set(chatKey: String?, name: String, value: String)
    fun inc(chatKey: String?, name: String): String
    fun dec(chatKey: String?, name: String): String
    fun add(chatKey: String?, name: String, value: String)
    fun has(chatKey: String?, name: String): Boolean
    fun delete(chatKey: String?, name: String)
}
