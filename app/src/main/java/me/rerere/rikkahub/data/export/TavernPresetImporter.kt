package me.rerere.rikkahub.data.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import kotlin.uuid.Uuid

/**
 * 酒馆 Chat Completion 预设（`prompts[]` / 旧版 `main_prompt`）→ 本项目模型。
 *
 * ## 为什么单独一个文件
 * 本项目的世界书导入（`LorebookSerializer`）只认 `entries`，预设这种 JSON 会被
 * 「entries 有默认值」骗过去解成**零条目**的空书；角色卡导入则把它当成 V1 平铺卡
 * （顶层有 `name`）。解析放在这里，两个入口只加一处调用。
 *
 * ## 语义（以 `upstream/HEAD` 的 `LorebookSerializer.tryImportPreset*` 为准）
 * - 新版预设：`prompts` 数组 + `prompt_order`（`character_id` 100001 是当前生效顺序）；
 *   `prompt_order` 里未启用的条目**照样导入、只是关着**（关着不会被注入），
 *   未列进 order 的条目（酒馆的「未加入顺序」区）也一并导入；
 * - `marker` 条目（`chatHistory` 等占位）不是提示词，跳过；
 * - 旧版预设：`main_prompt` / `nsfw_prompt` / `jailbreak_prompt` 三个平铺字段；
 * - 采样参数（`temperature` / `top_p` / …）本地由模型设置管理，**不导入**（同源仓库）；
 * - `extensions.regex_scripts` 里的脚本交给 [TavernRegexScriptImporter]（与本项目
 *   「消息正则」同一套解析），落到 `Assistant.regexes`。
 *
 * ## 落点（本项目没有源仓库的全局正则分组）
 * - 提示词 → [toLorebook] 的常驻条目（全局，设置 → 扩展管理 → 提示词 → 世界书）；
 * - 正则 → [toAssistant] 的 `regexes`（助手级：设置 → 助手 → 提示词 → 消息正则）。
 *
 * 纯 Kotlin（不碰 Context / Koin / DataStore），判型与字段映射都能在 JVM 单测里穷举。
 */
object TavernPresetImporter {

    /** 解析结果：预设名 + 提示词条目 + 正则脚本。 */
    data class ParsedPreset(
        val name: String,
        val prompts: List<PromptInjection.RegexInjection>,
        val regexes: List<AssistantRegex>,
    ) {
        /** 拼给系统提示词的正文：只取启用且非空的条目，保持预设顺序。 */
        val systemPrompt: String
            get() = prompts
                .filter { it.enabled && it.content.isNotBlank() }
                .joinToString("\n\n") { it.content }

        /** 提示词 → 全局世界书（每条都是常驻条目，与源仓库一致）。 */
        fun toLorebook(): Lorebook = Lorebook(
            id = Uuid.random(),
            name = name,
            description = DEFAULT_LOREBOOK_DESCRIPTION,
            enabled = true,
            entries = prompts,
        )

        /** 整份预设 → 助手：提示词进系统提示词、正则进消息正则。 */
        fun toAssistant(): Assistant = Assistant(
            name = name,
            systemPrompt = systemPrompt,
            regexes = regexes,
        )
    }

    /**
     * 解析一份预设。
     *
     * @param fallbackName 预设里没写名字时用（一般是文件名）
     * @return null 表示这份 JSON 里既没有提示词也没有正则脚本（不是预设）
     */
    fun parse(json: JsonObject, fallbackName: String = ""): ParsedPreset? {
        val prompts = parseOrderedPrompts(json) ?: parseFlatPrompts(json) ?: emptyList()
        val regexes = TavernRegexScriptImporter.parseFromJson(json)
        if (prompts.isEmpty() && regexes.isEmpty()) return null
        return ParsedPreset(
            name = presetName(json, fallbackName),
            prompts = prompts,
            regexes = regexes,
        )
    }

    /** 直接给一段 JSON 文本；语法错误 / 不是对象返回 null（不抛，交给入口 toast）。 */
    fun parseText(text: String, fallbackName: String = ""): ParsedPreset? {
        val obj = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        return parse(obj, fallbackName)
    }

    // ==================== 新版：prompts + prompt_order ====================

    private fun parseOrderedPrompts(json: JsonObject): List<PromptInjection.RegexInjection>? {
        val rawPrompts = json["prompts"] as? JsonArray ?: return null
        if (rawPrompts.isEmpty()) return null

        val prompts = rawPrompts.mapNotNull { (it as? JsonObject)?.let(::readPrompt) }
        if (prompts.isEmpty()) return null
        val byIdentifier = prompts.associateBy { it.identifier }

        val order = pickOrder(json)
        // 没有 prompt_order 的预设（手写/工具生成）：按 prompts 原顺序导入
        if (order == null) {
            return prompts.mapIndexedNotNull { index, prompt -> toInjection(prompt, index, null) }
        }

        // chatHistory 标记位置：绝对定位条目在它之前/之后决定落点
        val chatHistoryIndex = order.indexOfFirst {
            byIdentifier[it.identifier]?.marker == true && it.identifier == "chatHistory"
        }

        val ordered = order.mapIndexedNotNull { index, entry ->
            val prompt = byIdentifier[entry.identifier] ?: return@mapIndexedNotNull null
            val injection = toInjection(prompt, index, chatHistoryIndex)
            if (injection == null) return@mapIndexedNotNull null
            // order 与 prompts 两处开关任一关即视为未激活（源仓库同规则）
            injection.copy(enabled = injection.enabled && entry.enabled)
        }

        // prompts 里存在但没列进 prompt_order 的条目（酒馆的「未加入顺序」区）。
        // 位置统一给角色卡区（上游同规则：不按 chatHistory 相对定位），状态沿用条目自身开关。
        val orderedIds = order.map { it.identifier }.toSet()
        val extras = prompts.mapIndexedNotNull { index, prompt ->
            if (prompt.identifier in orderedIds) return@mapIndexedNotNull null
            toInjection(prompt, order.size + index, chatHistoryIndex = null)
        }

        return ordered + extras
    }

    private fun pickOrder(json: JsonObject): List<OrderEntry>? {
        val raw = json["prompt_order"] as? JsonArray ?: return null
        val groups = raw.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val characterId = obj.long("character_id") ?: 0L
            val entries = (obj["order"] as? JsonArray).orEmpty()
                .mapNotNull { item ->
                    val entry = item as? JsonObject ?: return@mapNotNull null
                    val identifier = entry.string("identifier") ?: return@mapNotNull null
                    // 缺 enabled 字段按酒馆语义视为启用
                    OrderEntry(identifier = identifier, enabled = entry.boolean("enabled") ?: true)
                }
            characterId to entries
        }
        if (groups.isEmpty()) return null
        // 官方用 dummy character 100001 的顺序作为当前生效列表；缺失时取条目最多的
        return groups.firstOrNull { it.first == 100001L }?.second
            ?: groups.maxByOrNull { it.second.size }?.second
    }

    /** 一条预设条目 → 注入条目；marker / 空内容的启用条目返回 null。 */
    private fun toInjection(
        prompt: PromptRule,
        index: Int,
        chatHistoryIndex: Int?,
    ): PromptInjection.RegexInjection? {
        if (prompt.marker) return null
        if (prompt.content.isBlank() && prompt.enabled) return null
        return PromptInjection.RegexInjection(
            id = Uuid.random(),
            name = prompt.name.ifBlank { prompt.identifier.ifBlank { "条目 ${index + 1}" } },
            enabled = prompt.enabled,
            priority = index,
            position = positionOf(prompt, index, chatHistoryIndex),
            content = prompt.content,
            injectDepth = prompt.injectionDepth ?: DEFAULT_INJECT_DEPTH,
            role = roleOf(prompt.role),
            constantActive = true, // 预设条目无条件注入
        )
    }

    /**
     * 位置映射（本项目枚举只有 5 档，源仓库那套 AN/EM/outlet 在这里降级）：
     * - `main` → 系统提示词之前；`nsfw` → 系统提示词之后；`jailbreak` → 聊天末尾；
     * - 相对深度注入（`injection_position = 0`，0 = 聊天最末尾）→ [InjectionPosition.AT_DEPTH]；
     * - 其余按 `chatHistory` 标记分：之前 → 角色卡区（系统提示词之后），之后 → 聊天末尾。
     */
    private fun positionOf(
        prompt: PromptRule,
        index: Int,
        chatHistoryIndex: Int?,
    ): InjectionPosition = when {
        prompt.identifier == "main" -> InjectionPosition.BEFORE_SYSTEM_PROMPT
        prompt.identifier == "nsfw" -> InjectionPosition.AFTER_SYSTEM_PROMPT
        prompt.identifier == "jailbreak" -> InjectionPosition.BOTTOM_OF_CHAT
        prompt.injectionPosition == 0 -> InjectionPosition.AT_DEPTH
        chatHistoryIndex == null || chatHistoryIndex < 0 || index < chatHistoryIndex ->
            InjectionPosition.AFTER_SYSTEM_PROMPT

        else -> InjectionPosition.BOTTOM_OF_CHAT
    }

    // ==================== 旧版：main_prompt 平铺字段 ====================

    private fun parseFlatPrompts(json: JsonObject): List<PromptInjection.RegexInjection>? {
        val mainPrompt = json.string("main_prompt").orEmpty()
        val nsfwPrompt = json.string("nsfw_prompt").orEmpty()
        val jailbreakPrompt = json.string("jailbreak_prompt").orEmpty()
        if (mainPrompt.isBlank() && nsfwPrompt.isBlank() && jailbreakPrompt.isBlank()) return null

        return buildList {
            if (mainPrompt.isNotBlank()) {
                add(flatEntry("Main Prompt", mainPrompt, InjectionPosition.BEFORE_SYSTEM_PROMPT, MessageRole.SYSTEM))
            }
            if (nsfwPrompt.isNotBlank()) {
                add(
                    flatEntry(
                        name = "NSFW Prompt",
                        content = nsfwPrompt,
                        position = if (json.boolean("nsfw_first") == true) {
                            InjectionPosition.BEFORE_SYSTEM_PROMPT
                        } else {
                            InjectionPosition.AFTER_SYSTEM_PROMPT
                        },
                        role = MessageRole.SYSTEM,
                        // nsfw_toggle=false 时导入但默认关闭
                        enabled = json.boolean("nsfw_toggle") ?: false,
                    )
                )
            }
            if (jailbreakPrompt.isNotBlank()) {
                add(
                    flatEntry(
                        name = "Jailbreak",
                        content = jailbreakPrompt,
                        position = InjectionPosition.BOTTOM_OF_CHAT,
                        role = if (json.boolean("jailbreak_system") == false) {
                            MessageRole.USER
                        } else {
                            MessageRole.SYSTEM
                        },
                    )
                )
            }
        }
    }

    private fun flatEntry(
        name: String,
        content: String,
        position: InjectionPosition,
        role: MessageRole,
        enabled: Boolean = true,
    ) = PromptInjection.RegexInjection(
        id = Uuid.random(),
        name = name,
        enabled = enabled,
        position = position,
        content = content,
        role = role,
        constantActive = true,
    )

    // ==================== 字段读取 ====================

    private data class PromptRule(
        val identifier: String,
        val name: String,
        val content: String,
        val marker: Boolean,
        val enabled: Boolean,
        val role: String?,
        val injectionPosition: Int?,
        val injectionDepth: Int?,
    )

    private data class OrderEntry(val identifier: String, val enabled: Boolean)

    private fun readPrompt(obj: JsonObject) = PromptRule(
        identifier = obj.string("identifier").orEmpty(),
        name = obj.string("name").orEmpty(),
        content = obj.string("content").orEmpty(),
        marker = obj.boolean("marker") ?: false,
        // 部分二创预设把激活状态标在 prompts 条目上；缺省按启用
        enabled = obj.boolean("enabled") ?: true,
        role = obj.string("role"),
        injectionPosition = obj.int("injection_position"),
        injectionDepth = obj.int("injection_depth"),
    )

    private fun roleOf(role: String?): MessageRole = when (role?.trim()?.lowercase()) {
        "user", "1" -> MessageRole.USER
        "assistant", "2" -> MessageRole.ASSISTANT
        else -> MessageRole.SYSTEM
    }

    private fun presetName(json: JsonObject, fallbackName: String): String =
        json.string("name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackName.trim().takeIf { it.isNotEmpty() }
            ?: DEFAULT_PRESET_NAME

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

    private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    /** 采样参数的读取口（本版不导入，留作导入报告/后续接线用，避免调用方再写一遍 Json 解析）。 */
    fun samplingParams(json: JsonObject): Map<String, Float> = buildMap {
        SAMPLING_KEYS.forEach { key ->
            (json[key] as? JsonPrimitive)?.floatOrNull?.let { put(key, it) }
        }
    }

    const val DEFAULT_PRESET_NAME = "导入的预设"
    private const val DEFAULT_LOREBOOK_DESCRIPTION = "SillyTavern 预设导入（提示词 → 常驻条目）"
    private const val DEFAULT_INJECT_DEPTH = 4
    private val SAMPLING_KEYS = listOf("temperature", "top_p", "top_k", "frequency_penalty", "presence_penalty")
}
