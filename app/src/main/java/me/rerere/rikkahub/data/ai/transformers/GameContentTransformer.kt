package me.rerere.rikkahub.data.ai.transformers

import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.GameContentTool

/**
 * `game_content` 还原：把伪工具调用换回正文（本项目移植件）。
 *
 * 预设 Reborn（随附 SPreset 扩展）把全部正文放进 `game_content` 工具调用的 `content`
 * 参数里输出，以规避中转站对正文的截断/审查（见 [GameContentTool] 的说明）。本客户端
 * 需要把这一层抹掉，否则：
 * - 气泡里显示的是工具调用卡片，而不是正文；
 * - 后续上下文里正文变成 `{"content": "..."}`，模型读不到正确格式的历史。
 *
 * 两个时机都处理：
 * - [visualTransform]：流式过程中即可见正文（预设原本靠 SPreset 的前端脚本做到这点）；
 * - [onGenerationFinish]：落库前的最终形态。
 *
 * **位置纪律**：本转换器必须排在输出链最前面——先把正文还原出来，后面的
 * [ThinkTagTransformer] 抽取思维链、[RegexOutputTransformer] 清标记才能作用在
 * 真正的正文上（否则它们面对的是一坨 JSON 转义串）。
 *
 * **循环终止**：上游 AgentLoop 会先执行工具（执行只回一个 `ok` 确认），下一轮判定
 * 没有待执行工具即收尾；本转换器在落库前把整个工具 part 移除，历史里不会留下
 * `{"content": ...}` 这种形状。
 */
object GameContentTransformer : OutputMessageTransformer {

    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = messages.map { it.restored() }

    override suspend fun visualTransform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = messages.map { it.restored() }

    override suspend fun onGenerationFinish(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = messages.map { it.restored() }

    /** 非 ASSISTANT、或不含伪工具调用时原样返回（零开销短路）。 */
    private fun UIMessage.restored(): UIMessage {
        if (role != MessageRole.ASSISTANT) return this
        if (parts.none { it is UIMessagePart.Tool && it.toolName == GameContentTool.TOOL_NAME }) return this

        var changed = false
        val rebuilt = ArrayList<UIMessagePart>(parts.size)
        for (part in parts) {
            if (part !is UIMessagePart.Tool || part.toolName != GameContentTool.TOOL_NAME) {
                rebuilt.add(part)
                continue
            }
            val text = GameContentTool.extractContent(part.input, json)
            if (text == null) {
                // 取不出正文（JSON 尚未收完 / 形状不认识）：保留原样，
                // 宁可显示工具卡片也不能吞掉模型输出。
                rebuilt.add(part)
                continue
            }
            changed = true
            if (text.isNotBlank()) rebuilt.add(UIMessagePart.Text(text))
        }
        return if (changed) copy(parts = rebuilt) else this
    }

    /** 宽松解析：流式过程中参数可能是半截 JSON，交给 [GameContentTool.extractContent] 的兜底分支。 */
    private val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** 单条消息的还原入口，供测试直接验证（生产路径走 visualTransform / onGenerationFinish）。 */
    internal fun restoreForTest(message: UIMessage): UIMessage = message.restored()
}
