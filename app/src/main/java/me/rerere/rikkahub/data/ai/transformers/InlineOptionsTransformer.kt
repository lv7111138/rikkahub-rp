package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.InlineOptionsStore
import me.rerere.rikkahub.data.ai.prompts.InlineOptions
import me.rerere.rikkahub.data.model.Assistant
import java.util.Locale

/**
 * 让正文模型顺带输出「行动选项」（本项目移植件）。
 *
 * 挂在最后一条用户消息末尾而不是加一条 system：OpenAI 兼容、Google 原生、Anthropic
 * 对 system 位置的处理不一致，追加到用户内容里三种协议都一样生效，
 * 也不会动到 system 前缀缓存。
 */
object InlineOptionsInstructionTransformer : InputMessageTransformer {

    /**
     * 判断当前步是否需要向最后一条用户消息末尾注入 `<options>` 指令。
     *
     * 上游将工具调用与其执行结果合在同一条 `ASSISTANT` 消息的 [UIMessagePart.Tool] 中
     * （不再拆分独立的 `MessageRole.TOOL` 消息）：
     * - 若最后一条是 `ASSISTANT` 且末尾有效分片为「已执行的工具调用」或「运行时通知」，
     *   说明当前正处于调完工具后生成正式回复的步骤，必须继续注入 `<options>`
     *   （否则 `asset_registry`、`search_web`、记忆、MCP 等任意工具调用都会吞掉行动选项）；
     * - 若最后一条是普通助手正文续写或含未执行工具调用的中间态，则跳过注入。
     */
    internal fun shouldInject(enabled: Boolean, messages: List<UIMessage>): Boolean {
        if (!enabled || messages.isEmpty()) return false
        val last = messages.last()
        if (last.role == MessageRole.ASSISTANT && !last.isAwaitingPostToolReply()) return false
        val lastUser = messages.lastOrNull { it.role == MessageRole.USER } ?: return false
        if (lastUser.parts.none { it is UIMessagePart.Text }) return false
        val text = lastUser.parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
        return !text.contains("<options>", ignoreCase = true)
    }

    private fun UIMessage.isAwaitingPostToolReply(): Boolean {
        val lastMeaningfulPart = parts.lastOrNull { part ->
            part !is UIMessagePart.Text || part.text.isNotBlank()
        }
        return (lastMeaningfulPart is UIMessagePart.Tool && lastMeaningfulPart.isExecuted) ||
            lastMeaningfulPart is UIMessagePart.Notice
    }

    internal fun appendInstruction(messages: List<UIMessage>, instruction: String): List<UIMessage> {
        val lastUserIndex = messages.indexOfLast { it.role == MessageRole.USER }
        if (lastUserIndex < 0) return messages
        val target = messages[lastUserIndex]
        val textIndex = target.parts.indexOfLast { it is UIMessagePart.Text }
        if (textIndex < 0) return messages
        val part = target.parts[textIndex] as UIMessagePart.Text
        val newParts = target.parts.toMutableList()
        newParts[textIndex] = part.copy(text = part.text + "\n\n" + instruction)
        val result = messages.toMutableList()
        result[lastUserIndex] = target.copy(parts = newParts)
        return result
    }

    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        // 行动选项**只认助手级开关**（`assistant.suggestionsEnabled`）。
        // 全局 `settings.enableSuggestion` 是上游「对话建议（独立请求）」的总闸，只管
        // `ChatService.generateSuggestion` —— 以前两者相与会让「只想关掉每轮额外建议」的人
        // 静默失去行动选项，用户以为助手开关坏了。
        if (!shouldInject(inlineOptionsEnabled(ctx.assistant), messages)) return messages
        // 上游没有 personas 列表，玩家名就是全局昵称（与 {{user}} / {{nickname}} 同源）。
        // 扩展规范这里是 `settings.personas[activePersonaId].name` —— 这是已知取舍
        // （docs/FIDELITY_AUDIT.md 第 11 项"persona 取数"），其余取数与扩展规范一致。
        val personaName = ctx.settings.displaySetting.userNickname
        val instruction = InlineOptions.buildInstruction(
            userPrompt = ctx.settings.suggestionPrompt,
            // 与扩展规范 `InlineOptionsInstructionTransformer.kt:63` 同口径：跟随系统语言，
            // 不再写死「简体中文」（用户把 {locale} 用在自定义要求里时才有区别）
            locale = Locale.getDefault().displayName,
            persona = personaName,
        )
        return appendInstruction(messages, instruction)
    }
}

/**
 * 行动选项要不要注入：**只看助手级开关**。
 *
 * 与全局 `Settings.enableSuggestion` 无关（那个是「对话建议（独立请求）」的总闸）。
 * 单测覆盖两者的关系，见 `InlineOptionsSwitchTest`。
 */
internal fun inlineOptionsEnabled(assistant: Assistant): Boolean = assistant.suggestionsEnabled

/** 把 `<options>` 块从正文里剥掉，交给 [InlineOptionsStore]。 */
object InlineOptionsOutputTransformer : OutputMessageTransformer {

    /**
     * 落库链（`finishStep`：`transforms` → `visualTransforms` → `onGenerationFinish`）。
     *
     * 必须**抢在最前面**：后面的 [visualTransform] 也会剥一次（那是给流式气泡用的），
     * 等它跑完正文里已经没有 `<options>`，[onGenerationFinish] 就再也认不出来，
     * [InlineOptionsStore] 永远是空 —— 于是「正文顺带输出选项、省一次请求」从来没有生效过，
     * 每次都白跑一次独立的建议请求。
     */
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = strip(messages, ctx.conversationId)

    override suspend fun visualTransform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = strip(messages, null)

    override suspend fun onGenerationFinish(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = strip(messages, ctx.conversationId)

    internal fun strip(messages: List<UIMessage>, conversationId: String?): List<UIMessage> {
        var collected: List<String>? = null
        val result = messages.map { message ->
            if (message.parts.none { it is UIMessagePart.Text && mayContainOptionsBlock(it.text) }) {
                return@map message
            }
            message.copy(parts = message.parts.map { part ->
                if (part is UIMessagePart.Text) {
                    val (cleaned, options) = InlineOptions.extract(part.text)
                    if (options.isNotEmpty()) collected = options
                    part.copy(text = cleaned)
                } else part
            })
        }
        if (conversationId != null) collected?.let { InlineOptionsStore.put(conversationId, it) }
        return result
    }

    private fun mayContainOptionsBlock(text: String): Boolean =
        text.contains("<options>", ignoreCase = true) ||
            text.contains("【行动选项】") ||
            text.contains("【选项】") ||
            text.contains("<选项>")
}
