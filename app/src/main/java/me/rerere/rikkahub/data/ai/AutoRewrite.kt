package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant

/**
 * 二次生成（自动审稿并重写一版）。
 *
 * 工作流：
 * 1. 第一轮使用草稿模型（[Assistant.autoRewriteDraftModelId]，未配置则跟随当前聊天模型）生成初稿；
 * 2. 将初稿封装在 `<draft_to_rewrite>` 中并附带边界说明与修订指令（[DEFAULT_FEEDBACK]），
 *    追加到本轮末条用户消息的临时副本上，调用当前聊天模型生成第二版；
 * 3. 两版保存在同一消息节点的分支中（第 1 版为原稿、第 2 版为重写稿并默认选中），
 *    修订指令与初稿包裹块不落库、不污染后续上下文。
 */
internal object AutoRewrite {

    internal const val DRAFT_TAG = "draft_to_rewrite"

    private val STRAY_DRAFT_TAG_REGEX = Regex("""</?\s*draft_to_rewrite\s*>""", RegexOption.IGNORE_CASE)

    /**
     * 默认的审稿与重写指令。
     */
    val DEFAULT_FEEDBACK: String = """
        请对本轮初稿进行彻底重审并重写。注意：重写不是局部润色，在遵守本轮用户剧情指引的前提下，可以采用更合理、更具张力的行动与剧情推进，但必须严格承接上一轮已定稿正文的结尾继续往下写，绝不回溯或重复已经演过的内容。
        输出正式正文前，请先使用 <pre>...</pre> 标签包裹审稿分析与修订方案，再直接写出重写后的完整正文。
        审稿分析请依次覆盖以下五个维度（先指出具体问题，逐一检视在场重要角色，最后用简明要点给出可执行纠正措施并在正文中严格落实）：
        1. 逻辑与人设一致性：结合前文剧情、角色背景与现实常识，逐一检视在场重要角色的反应、情绪与行为是否合理、有无偏离人设、用力过猛或脸谱化失真。
        2. 对白自然度：检查角色台词是否符合各自身份口吻、是否自然流畅，有无冗长说教或堆砌大段说明性台词。
        3. 心理与互动层次：评估角色内在动机与情绪过渡是否单薄，是否能通过具体动作、停顿与潜台词展现真实层次。
        4. 叙事与文风克制：排查是否存在过度堆砌修饰、无关细节注水或明显模板化腔调，确保行文简洁有画面感。
        5. 修订与重写方案：总结本轮核心纠偏要点与新版本的起承转合安排，随后直接闭合 </pre> 并输出重写正文。
    """.trimIndent()

    private val INLINE_ERROR_PATTERNS = listOf(
        Regex("""^\s*\{\s*"error"\s*:"""),
        Regex("""^\s*(?:\[?(?:API\s+)?Error\]?|HTTP\s+[45]\d{2})\s*[:：]""", RegexOption.IGNORE_CASE),
        Regex("""^\s*Failed to get response:\s*[45]\d{2}\b""", RegexOption.IGNORE_CASE),
    )

    fun isEnabled(assistant: Assistant): Boolean = assistant.autoRewrite

    /**
     * 清理初稿中的显式思维链（`<thinking>` / `<think>` / `<Interleaving>` 等）及残留初稿标签，
     * 避免第二轮批评重写时将第一轮的思考过程作为正文上下文发送给模型。
     */
    fun sanitizeDraftForRewrite(rawDraft: String): String =
        STRAY_DRAFT_TAG_REGEX.replace(OracleOutputSanitizer.stripThinking(rawDraft), "").trim()

    /**
     * 判断第一轮初稿是否属于「空回 / 仅思考 / 道歉拒答 / 代理内联报错」；
     * 命中时自动跳过第二轮批评重写，避免把报错或拒答当成正文去重写。
     */
    fun shouldSkipRewriteForDraft(rawDraft: String): Boolean {
        val cleaned = sanitizeDraftForRewrite(rawDraft)
            .removeSceneTags()
            .let(KunlunOutputSanitizer::stripIdeTraceEcho)
            .trim()
        if (cleaned.isEmpty()) return true
        if (OracleErrorFormatter.looksLikeRefusalOrApology(cleaned)) return true
        if (cleaned.length <= 600 && INLINE_ERROR_PATTERNS.any { it.containsMatchIn(cleaned) }) {
            return true
        }
        return false
    }

    /**
     * 组装第二轮批评重写的临时历史消息：
     *
     * 为什么不直接追加 `[UIMessage.assistant(draftText), UIMessage.user(DEFAULT_FEEDBACK)]`：
     * 1. 当剧情节拍跨多轮或开启工具载体封装（去除了角色标注）时，把初稿作为一条无标记的 `assistant` 消息
     *    紧跟在历史消息之后，配合「上一轮正文需要重写」极易让模型误把「上一轮正式回复 / 当前拍已演完的前半段」
     *    一并当成待重写初稿，导致直接从上一轮或本拍开头重头写起；
     * 2. 追加新 `UIMessage.user(...)` 会生成新消息 id，导致世界书 sticky/cooldown 与深度缓存把一次回复算成两轮。
     *
     * 因此保留 `history` 中所有既有历史原封不动（上一条 `assistant` 明确就是已定稿历史），
     * 仅在本轮末条 `user` 消息的临时副本末尾（保持原 `id` 与附件不变）附上带显式边界说明的 `<draft_to_rewrite>` 与批评指令。
     */
    fun buildRewriteHistory(
        history: List<UIMessage>,
        draftText: String,
        userSuggestion: String? = null,
    ): List<UIMessage> {
        val hasPreviousAssistant = history.any { it.role == MessageRole.ASSISTANT }
        val feedbackBlock = buildRewriteFeedbackBlock(
            draftText = draftText,
            hasPreviousAssistant = hasPreviousAssistant,
            userSuggestion = userSuggestion,
        )
        val last = history.lastOrNull()
        if (last?.role == MessageRole.USER) {
            val lastTextIndex = last.parts.indexOfLast { it is UIMessagePart.Text && it.text.isNotBlank() }
            val updatedParts = if (lastTextIndex >= 0) {
                val original = last.parts[lastTextIndex] as UIMessagePart.Text
                last.parts.toMutableList().apply {
                    set(lastTextIndex, original.copy(text = "${original.text}\n\n---\n$feedbackBlock"))
                }
            } else {
                last.parts + UIMessagePart.Text(feedbackBlock)
            }
            return history.dropLast(1) + last.copy(parts = updatedParts)
        }
        return history + UIMessage.user(feedbackBlock)
    }

    internal fun buildRewriteFeedbackBlock(
        draftText: String,
        hasPreviousAssistant: Boolean,
        userSuggestion: String? = null,
    ): String = buildString {
        appendLine("【二次重写任务边界】")
        if (hasPreviousAssistant) {
            appendLine("- 截止到上一条助手回复为止的全部对话均为**已经发生的既定历史剧情**（包含当前剧情节拍已经演完的前半部分），严禁回溯、重复或从上一轮/本节拍开头重写。")
            appendLine("- 下方 <$DRAFT_TAG> 标签内**仅是针对本轮用户输入刚生成的一版待废弃初稿**（不属于已发生的剧情）。请只批评并彻底重写这版初稿，正文必须严格承接**上一条助手回复的结尾**继续往下推进。")
        } else {
            appendLine("- 下方 <$DRAFT_TAG> 标签内是针对本轮用户输入刚生成的一版**待重写初稿**，请先对其进行批评分析，再彻底重写本轮正文。")
        }
        appendLine("- 请勿在输出中复述或保留 <$DRAFT_TAG> 标签。")
        appendLine()
        appendLine("<$DRAFT_TAG>")
        appendLine(draftText.trim())
        appendLine("</$DRAFT_TAG>")
        val suggestion = userSuggestion?.trim().orEmpty()
        if (suggestion.isNotEmpty()) {
            appendLine()
            appendLine("【用户补充重写建议】")
            appendLine("用户在审阅本轮初稿后额外提出了以下修改建议，请在下方反思分析与重写方案中一并考虑，并在重写正文时优先落实：")
            appendLine(suggestion)
        }
        appendLine()
        append(DEFAULT_FEEDBACK)
    }

    /**
     * 解析第一轮草稿使用的 `(Model, ProviderSetting)`；未配置或配置无效时返回 null（回退当前聊天模型）。
     */
    fun resolveDraftModelAndProvider(
        settings: Settings,
        assistant: Assistant,
    ): Pair<Model, ProviderSetting>? {
        val model = settings.findModelById(assistant.autoRewriteDraftModelId) ?: return null
        val provider = model.findProvider(settings.providers) ?: return null
        return model to provider
    }
}
