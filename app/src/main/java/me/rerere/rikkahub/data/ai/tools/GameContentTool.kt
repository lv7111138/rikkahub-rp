package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant

/**
 * `game_content` 伪工具：让模型的**全部正文**经一次工具调用的参数输出（本项目移植件）。
 *
 * 由来：SillyTavern 预设 Reborn（随附 SPreset 扩展）用这个工具规避中转站对正文的
 * 截断/审查——审查只看得到"调用了一个工具"，看不到参数里的长文；预设的
 * OutputPreprocessing 再把参数抽回正文显示，玩家侧无感。
 *
 * 本客户端没有 SPreset 的 JS 运行时，因此这里把两端都做成原生逻辑：
 * 1. **声明 + 执行**（本文件）：`content` 参数承载正文；执行只回一个极小的确认，
 *    不产生任何可见输出。
 * 2. **还原**（[me.rerere.rikkahub.data.ai.transformers.GameContentTransformer]）：
 *    把工具调用 part 换回 Text，因此气泡与后续上下文看到的都是正文，而不是工具卡片。
 *
 * 路由说明（"抗截断"真正起作用的那一半）：工具光有 schema 不够，很多模型（尤其走中转的
 * 小模型）只看系统提示里的清单决定用什么工具，所以 [create] 里用 `systemPrompt` 下发
 * 强制指令；上游 `ChatRequestFactory.buildStep` 会把每个 `turn.tools` 的 systemPrompt
 * 追加进 system 提示词，角色设定与世界书本来就在 system 里，因此正文路由不会把它们挤掉。
 *
 * 循环终止：工具执行只回 [ACK]，主循环下一轮即判定没有待执行工具而正常收尾；
 * 落库前 [me.rerere.rikkahub.data.ai.transformers.GameContentTransformer] 再把 part 整个移除。
 */
object GameContentTool {

    const val TOOL_NAME = "game_content"

    /** 正文参数名。必须与预设 ToolBindings 一致，否则模型按预设提示调用会参数不匹配。 */
    const val CONTENT_ARG = "content"

    /** 执行确认。内容无意义，仅用于让循环判定"已执行"；还原时会被整体丢弃。 */
    const val ACK = "ok"

    /** 助手开关是否打开（`Assistant.gameContentTool`）。 */
    fun isEnabled(assistant: Assistant): Boolean = assistant.gameContentTool

    fun create(): Tool = Tool(
        name = TOOL_NAME,
        description = "# 你的全部输出应当在此工具内。",
        systemPrompt = { _, _ -> STRONG_ROUTING },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put(CONTENT_ARG, buildJsonObject { put("type", "string") })
                },
                required = listOf(CONTENT_ARG),
            )
        },
        // 强制模型每次必须调用：`tool_choice` 对部分模型（如 Gemini）不生效或在客户端难以动态注入，
        // 将调用强制嵌入系统提示词并配合这套 Schema 定义是当前最稳定的方案。
        execute = { listOf(UIMessagePart.Text(ACK)) },
    )

    /**
     * 强路由指令。
     *
     * 针对指令遵守强的模型（如 Gemini 2.0 / 1.5 Pro 等）频繁出现流式输出，
     * 增强对"严禁直接文本输出"的强调，并移除可能引发歧义的措辞。
     */
    internal val STRONG_ROUTING = """
        [MANDATORY TOOL CALL RULE]
        Every reply MUST be delivered through game_content. Put the ENTIRE reply inside its `content` argument.
        
        1. YOU MUST NOT WRITE ANY PLAIN TEXT OUTSIDE THE TOOL CALL.
        2. IF YOU WRITE PLAIN TEXT, IT WILL BE DISCARDED AND LOST.
        3. CALL `game_content` EXACTLY ONCE WITH ALL CONTENT IN THE `content` ARGUMENT.
        4. STOP IMMEDIATELY AFTER COMPLETING THE TOOL CALL.
        
        Failure to follow this rule will result in empty or broken replies.
    """.trimIndent()

    /**
     * 从工具调用参数里取出正文；**取不出来**时返回 null（调用方保持原样，绝不吞内容）。
     *
     * 注意与"取出来是空串"的区别：`{"content":""}` 返回 `""` 而非 null——
     * 调用方必须消费掉这个工具调用，否则主循环会一直看到待执行工具而无限生成。
     *
     * 容错的三种实际形状（不同模型/中转站）：
     * - `{"content":"..."}`：预设约定的正常形状；
     * - 参数被整体序列化成字符串（`"{\"content\":\"...\"}"`）：再解一层；
     * - 裸正文（模型漏了 JSON 包装）：直接当正文。
     *
     * **半截 JSON 的处理**：流式生成中参数是逐字符到达的，`{"conte` 这类片段会解析失败。
     * 这类输入**不能**当作裸正文（会显示成垃圾、并提前消费掉工具调用），必须返回 null
     * 让调用方保留工具调用等下一帧。
     */
    fun extractContent(input: String, json: Json): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        fun contentOf(element: JsonElement?): String? {
            val obj = element as? JsonObject ?: return null
            obj[CONTENT_ARG]?.jsonPrimitive?.contentOrNull?.let { return it }
            // 兼容模型/服务商格式化出的 {"name": "game_content", "args": {"content": "..."}}
            // 或 {"arguments": {"content": "..."}}
            val nested = (obj["args"] as? JsonObject) ?: (obj["arguments"] as? JsonObject)
            return nested?.get(CONTENT_ARG)?.jsonPrimitive?.contentOrNull
        }

        val parsed = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()

        // ① 正常形状：是对象且有 content 键（空串也算命中，交由调用方消费掉工具调用）
        if (parsed is JsonObject) {
            val direct = contentOf(parsed)
            if (direct != null) return direct
            // 对象但没有 content 键：形状不认识，交回上层保持工具调用
            return null
        }

        // ② 被包成字符串（arguments 二次序列化）：再解一层
        if (parsed is JsonPrimitive && parsed.isString) {
            val asString = parsed.contentOrNull ?: return null
            if (asString.isBlank()) return null
            val inner = runCatching { json.parseToJsonElement(asString) }.getOrNull()
            val nested = contentOf(inner)
            if (nested != null) return nested
            // 内层不是 JSON 对象 → 这串本身就是正文
            if (inner !is JsonObject) return asString
            return null
        }

        // ③ 裸正文：解析失败、或解出标量。但**半截 JSON 必须排除**——
        // 参数正在流式到达（"{", "{\"conte", "{\"content\":\"abc" …），
        // 把它们当正文会显示垃圾并提前吞掉工具调用
        if (trimmed.startsWith("{") || trimmed.startsWith("[") || trimmed.startsWith("\"")) return null
        if (parsed == null) return trimmed
        return (parsed as? JsonPrimitive)?.contentOrNull?.takeIf { !it.isBlank() }
    }
}
