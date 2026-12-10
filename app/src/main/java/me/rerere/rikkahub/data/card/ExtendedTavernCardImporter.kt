package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar

/**
 * 角色卡格式（本项目新增的判定结果）。
 *
 * 前三种是酒馆标准（[V2]/[V3] 由上游解析器处理），后三种是上游原来**不认**的变体，
 * 由 [ExtendedTavernCardImporter] 补上。
 */
enum class TavernCardFormat(val label: String) {
    V1("SillyTavern v1（字段平铺在顶层）"),
    V2("SillyTavern v2"),
    V3("SillyTavern v3"),
    FENGYUE("风月 AI 角色卡（ttl/desc/pre_pt）"),
    CONVERSATION_EXPORT("对话导出（messages + character_name）"),
}

/** 角色卡解析失败：消息直接给用户看（上游导入入口会把它 toast 出来）。 */
class TavernCardParseException(message: String) : IllegalArgumentException(message)

/**
 * 补上游缺的角色卡格式（移植自旧分支的 `AssistantImporter` 解析分支）。
 *
 * 只做「上游解析器不认」的三种：
 * - **V1 / 缺 spec 的平铺卡**：字段在顶层，上游要求 `spec`，直接报「缺少 spec 字段」；
 * - **风月 AI 卡**：`ttl` / `desc` / `pre_pt` / `world_book`，没有 `spec` 也没有 `data`；
 * - **对话导出（春水 AI 等）**：是一段聊过的对话，设定在首条 user 消息、开场白在首条
 *   assistant 消息。
 *
 * v2/v3 一律返回 null，交回上游解析器——本文件不重复实现上游已经做好的东西。
 *
 * 这是纯 Kotlin（不碰 Android Context），所以规则都能在 JVM 单测里穷举。
 */
object ExtendedTavernCardImporter {

    /**
     * 认出这是哪种卡。
     *
     * @throws TavernCardParseException 既不是酒馆卡、也不是已知变体时
     */
    fun detect(json: JsonObject): TavernCardFormat {
        val spec = json.stringOrNull("spec")
        return when (spec) {
            "chara_card_v3" -> TavernCardFormat.V3
            "chara_card_v2" -> TavernCardFormat.V2
            "chara_card_v1", "chara_card" -> TavernCardFormat.V1
            // 未知 spec（比如以后的 v4）：交回上游，让它给出自己的「不支持的 spec」提示
            null -> when {
                looksLikeFengyueCard(json) -> TavernCardFormat.FENGYUE
                looksLikeConversationExport(json) -> TavernCardFormat.CONVERSATION_EXPORT
                // 没有 spec 但有 data 对象：社区导出里很常见，结构其实等同 v2
                json.asObjectOrNull("data") != null -> TavernCardFormat.V2
                // 顶层平铺的 name + 描述/开场白：V1 卡
                json.stringOrNull("name")?.isNotBlank() == true -> TavernCardFormat.V1
                else -> throw TavernCardParseException(
                    "无法识别的角色卡：没有 spec，也没有 name / data / messages 字段"
                )
            }

            else -> throw TavernCardParseException("不支持的角色卡 spec：$spec")
        }
    }

    /**
     * 解析上游不认的格式。
     *
     * @return null 表示「这张卡交给上游的 v2/v3 解析器处理」
     * @throws TavernCardParseException 认得出格式但缺关键字段时
     */
    fun parseUnsupported(json: JsonObject, background: String? = null): Assistant? {
        val spec = json.stringOrNull("spec")
        if (spec == "chara_card_v2" || spec == "chara_card_v3") return null
        return when (detect(json)) {
            TavernCardFormat.V2, TavernCardFormat.V3 -> null
            TavernCardFormat.V1 -> parseV1Card(json, background)
            TavernCardFormat.FENGYUE -> parseFengyueCard(json, background)
            TavernCardFormat.CONVERSATION_EXPORT -> parseConversationExport(json, background)
        }
    }

    /** 直接给一段 JSON 文本：测试与调试用，还额外把 JSON 语法错误翻成人话。 */
    fun parseText(text: String, background: String? = null): Assistant? {
        val json = runCatching { Json.parseToJsonElement(text) }
            .getOrElse { throw TavernCardParseException("这个文件不是有效的角色卡：${it.message ?: "读不出来"}") }
        val obj = json as? JsonObject ?: throw TavernCardParseException("角色卡内容格式不对")
        return parseUnsupported(obj, background)
    }

    // ==================== 各格式 ====================

    /**
     * V1 卡：字段平铺在顶层，等价于把每个字段搬进 v2 的 `data`。
     *
     * 提示词形状与上游 V2 解析器保持一致（`You are roleplaying as …` + 三段小节），
     * 这样同一张卡不管是 v1 还是 v2 导出，导进助手后看到的东西是同一套。
     */
    private fun parseV1Card(json: JsonObject, background: String?): Assistant {
        val name = json.stringOrNull("name")?.takeIf { it.isNotBlank() }
            ?: throw TavernCardParseException("角色卡缺少 name 字段")

        val systemPrompt = buildTavernSystemPrompt(
            name = name,
            systemPrompt = json.stringOrNull("system_prompt"),
            description = json.stringOrNull("description"),
            personality = json.stringOrNull("personality"),
            scenario = json.stringOrNull("scenario"),
        )
        val firstMessage = json.stringOrNull("first_mes")

        return Assistant(
            name = name,
            avatar = TavernCardAvatar.resolve(background, json.stringOrNull("avatar")),
            systemPrompt = systemPrompt,
            presetMessages = firstMessage?.takeIf { it.isNotBlank() }?.let { listOf(UIMessage.assistant(it)) }.orEmpty(),
            background = background,
        )
    }

    /**
     * 风月 AI 卡：`ttl` 名称 / `pre_pt` 前置提示词 / `desc` 前端界面（HTML）。
     *
     * `desc` 就是这张卡的界面，原样作为开场白保留，**不剥 HTML**——
     * 剥了卡片就只剩一堆散字。`world_book` 是它的世界书，上游没有「随卡导入世界书」的入口
     * （世界书在全局设置里），这里跳过、不影响其余字段。
     */
    private fun parseFengyueCard(json: JsonObject, background: String?): Assistant {
        val name = json.stringOrNull("ttl")?.takeIf { it.isNotBlank() }
            ?: throw TavernCardParseException("风月角色卡缺少 ttl（角色名）")
        val systemPrompt = json.stringOrNull("pre_pt").orEmpty()
        val greetingHtml = json.stringOrNull("desc").orEmpty()

        return Assistant(
            name = name,
            avatar = TavernCardAvatar.resolve(background, json.stringOrNull("avatar")),
            systemPrompt = systemPrompt,
            presetMessages = if (greetingHtml.isBlank()) {
                emptyList()
            } else {
                listOf(UIMessage.assistant(greetingHtml))
            },
            background = background,
        )
    }

    /**
     * 对话导出：`messages` 里是一段已经聊过的对话。
     *
     * - 首条 user 消息 = 人物设定（进 systemPrompt，**不进开场白**，否则每开新对话都要重复一遍长文）；
     * - 首条 assistant 消息 = 开场白（原文保留，这类导出常常本身就是前端卡）；
     * - 名字优先 `character_name`，空的话退回 `title`（春水的导出经常是空的）。
     */
    private fun parseConversationExport(json: JsonObject, background: String?): Assistant {
        val messages = (json["messages"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        if (messages.isEmpty()) throw TavernCardParseException("对话导出里没有 messages")

        val firstIsUser = messages.firstOrNull()?.let { roleOf(it) } == "user"
        val setting = if (firstIsUser) textOf(messages.first()) else ""
        val greetingIndex = if (firstIsUser) 1 else 0
        val greeting = messages.getOrNull(greetingIndex)
            ?.takeIf { roleOf(it) == "assistant" }
            ?.let { textOf(it) }
            .orEmpty()

        val name = json.stringOrNull("character_name")?.takeIf { it.isNotBlank() }
            ?: json.stringOrNull("title")?.takeIf { it.isNotBlank() }
            ?: throw TavernCardParseException("对话导出缺少 character_name / title，无法确定角色名")

        return Assistant(
            name = name,
            avatar = TavernCardAvatar.resolve(background, json.stringOrNull("avatar")),
            systemPrompt = setting,
            presetMessages = if (greeting.isBlank()) {
                emptyList()
            } else {
                listOf(UIMessage.assistant(greeting))
            },
            background = background,
        )
    }

    // ==================== 判定 ====================

    /**
     * 风月卡：`ttl` + `desc` + `pre_pt` 三个同时具备。
     *
     * 不用它的 `type` 字段当依据——那个值恒为 1，什么都说明不了。
     */
    private fun looksLikeFengyueCard(json: JsonObject): Boolean {
        if (json["spec"] != null || json["data"] != null) return false
        val hasTtl = json.stringOrNull("ttl")?.isNotBlank() == true
        val hasDesc = json.stringOrNull("desc")?.isNotBlank() == true
        return hasTtl && hasDesc && json["pre_pt"] != null
    }

    /**
     * 对话导出：没有 spec/data，但有 messages 数组。
     *
     * 这里只认「有 messages」——名字字段（`character_name` / `conversation_id` / `title`）
     * 放到解析阶段校验：缺了能给出「导出缺少角色名」这种精确提示，比笼统的
     * 「无法识别的角色卡」好得多。
     */
    private fun looksLikeConversationExport(json: JsonObject): Boolean {
        if (json["spec"] != null || json["data"] != null) return false
        return json["messages"] is JsonArray
    }

    // ==================== 小工具 ====================

    /** 消息角色：`role` 字段，认不出时按 assistant 处理（多数导出只有 assistant）。 */
    private fun roleOf(message: JsonObject): String =
        message.stringOrNull("role")?.lowercase() ?: "assistant"

    /**
     * 取出消息正文：`content` 可能是字符串，也可能是 `[{type,text}]` 数组；
     * 个别导出把正文放在 `text` 字段里。
     */
    private fun textOf(message: JsonObject): String {
        val content = message["content"] ?: return message.stringOrNull("text").orEmpty()
        return when (content) {
            is JsonPrimitive -> content.contentOrNull.orEmpty()
            is JsonArray -> content.mapNotNull { part ->
                val obj = part as? JsonObject ?: return@mapNotNull (part as? JsonPrimitive)?.contentOrNull
                obj.stringOrNull("text")
                    ?: obj.stringOrNull("content")
                    ?: obj.stringOrNull("value")
            }.joinToString("\n")
            else -> message.stringOrNull("text").orEmpty()
        }
    }

    /**
     * 上游 V2 解析器的提示词形状（改动前请对照 `AssistantImporter.CharaCardV2Parser`）。
     * 复制这一份是为了让 v1 卡与 v2 卡导进助手后长得一样。
     */
    private fun buildTavernSystemPrompt(
        name: String,
        systemPrompt: String?,
        description: String?,
        personality: String?,
        scenario: String?,
    ): String = buildString {
        appendLine("You are roleplaying as $name.")
        appendLine()
        if (!systemPrompt.isNullOrBlank()) {
            appendLine(systemPrompt)
            appendLine()
        }
        appendLine("## Description of the character")
        appendLine(description ?: "Empty")
        appendLine()
        appendLine("## Personality of the character")
        appendLine(personality ?: "Empty")
        appendLine()
        appendLine("## Scenario")
        append(scenario ?: "Empty")
    }
}

/**
 * 头像解析：本地 PNG（整张卡就是头像）优先，其次是平台给的远程地址。
 *
 * 远程地址只在是 `http(s)` 时才用——`data.avatar` 在 chub 这类平台上是 CDN URL，
 * 但在本地导出里可能是一个相对路径，拿去当图片加载只会得到灰框。
 */
object TavernCardAvatar {
    fun resolve(localImage: String?, remoteAvatar: String?): Avatar = when {
        !localImage.isNullOrBlank() -> Avatar.Image(localImage)
        !remoteAvatar.isNullOrBlank() &&
            (remoteAvatar.startsWith("http://") || remoteAvatar.startsWith("https://")) -> Avatar.Image(remoteAvatar)

        else -> Avatar.Dummy
    }
}

/**
 * `JsonElement?.jsonObject` 挡不住「字段存在、值是 JSON null」——那会抛
 * `Element class kotlinx.serialization.json.JsonNull is not a JsonObject`。
 * 角色卡里 `character_book: null` 是常态，所以取对象一律走这个安全版本。
 */
fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject

/** `json["key"]` 取对象的安全版（字段不存在 / 值是 null 都返回 null）。 */
fun JsonObject.asObjectOrNull(key: String): JsonObject? = this[key].asObjectOrNull()

/** 取字符串：同样挡 JSON null 与数字/布尔（返回 null 而不是崩）。 */
fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString || it.contentOrNull != null }?.contentOrNull
