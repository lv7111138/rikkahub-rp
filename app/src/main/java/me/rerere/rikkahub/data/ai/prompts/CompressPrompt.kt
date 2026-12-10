package me.rerere.rikkahub.data.ai.prompts

/**
 * 滚动压缩提示词——四栏档案结构（主线推进 / 支线线索 / 已确认状态 / 未解决事项）。
 *
 * 规则要点：
 * - 只写镜头内已发生的**具体事实**，禁抽象标签（"关系升温"这种必须写成发生了什么）
 * - 禁擅自补时间
 * - 规则 8：普通追加模式下已有摘要只是参考，只输出新对话（与 `[Existing summary ...]` 标记约定配套）
 * - 规则 9/10：合并重写模式把旧摘要吸收进同一份四栏档案，逐项前置、不丢旧事实
 * - 规则 11：超长时逐步简写早期事件而非删除，绝不砍「已确认状态 / 未解决事项」
 *
 * 占位符：`{locale}` `{target_tokens}` `{additional_context}` `{content}`，
 * 由 [applyCompressPromptPlaceholders] 渲染。
 *
 * 注意：修改本默认值后，已保存的旧提示词不会自动更新——设置页「重置」才生效。
 */
val DEFAULT_COMPRESS_PROMPT = """
    You are a conversation continuity archivist. Condense the dialogue into an objective four-part reference note so subsequent turns stay aligned without losing concrete facts.

    Guidelines:
    1. Structure the note into four sections using headings in the conversation's language:
       - Core Progression: major events, turning points, and decisions in chronological order
       - Side Threads: secondary developments, minor participants, and ongoing side matters
       - Confirmed States: concrete facts later turns must respect — locations, items held, relationships, injuries, agreements, capabilities, current timing
       - Open Questions: pending mysteries, unfulfilled commitments, unresolved tensions, unexplained clues
       Leave out any empty section instead of padding
    2. Record ONLY concrete on-screen facts. Do not invent timestamps, and do not flatten actions into vague summaries (e.g. "they grew closer") — state who did what and where
    3. Keep key details, decisions, and context required to continue naturally
    4. Match the language of the original conversation
    5. Write the output in {locale}
    6. Aim for roughly {target_tokens} tokens
    7. Return the reference note directly with no preamble or meta-commentary
    8. When the input includes an "[Existing summary ...]" block, treat it purely as background reference: do NOT repeat or rewrite it; cover only the NEW turns below it
    9. When the input includes a "[Previous summary — integrate ...]" marker, merge that prior note with the new turns into ONE unified four-part note while keeping chronological continuity across every earlier day and stage without omitting past events
    10. During a merge, preserve every open item under Open Questions and every fact under Confirmed States unless the new turns explicitly settled or altered them (in which case record the updated outcome). Never silently drop earlier Core Progression or Side Threads events just because they are old or recent turns did not revisit them — condense older ones instead of deleting them
    11. Never delete historical events or skip an entire day/period to save space. Whenever the note would exceed {target_tokens}, progressively abbreviate earlier events into brief single-line milestones (keeping the date/time, key participants, decisions, and outcomes); the larger the accumulated volume, the wider the span of older events you abbreviate into concise lines, while keeping recent turns detailed and NEVER trimming Confirmed States or Open Questions

    {additional_context}

    <conversation>
    {content}
    </conversation>
""".trimIndent()

private val LEGACY_COMPRESS_PROMPTS: Set<String> by lazy {
    val previousArchivist = """
        You are a conversation continuity archivist. Condense the dialogue into an objective four-part reference note so subsequent turns stay aligned without losing concrete facts.

        Guidelines:
        1. Structure the note into four sections using headings in the conversation's language:
           - Core Progression: major events, turning points, and decisions in chronological order
           - Side Threads: secondary developments, minor participants, and ongoing side matters
           - Confirmed States: concrete facts later turns must respect — locations, items held, relationships, injuries, agreements, capabilities, current timing
           - Open Questions: pending mysteries, unfulfilled commitments, unresolved tensions, unexplained clues
           Leave out any empty section instead of padding
        2. Record ONLY concrete on-screen facts. Do not invent timestamps, and do not flatten actions into vague summaries (e.g. "they grew closer") — state who did what and where
        3. Keep key details, decisions, and context required to continue naturally
        4. Match the language of the original conversation
        5. Write the output in {locale}
        6. Aim for roughly {target_tokens} tokens
        7. Return the reference note directly with no preamble or meta-commentary
        8. When the input includes an "[Existing summary ...]" block, treat it purely as background reference: do NOT repeat or rewrite it; cover only the NEW turns below it
        9. When the input includes a "[Previous summary — integrate ...]" marker, merge that prior note with the new turns into ONE unified four-part note without dropping still-valid facts
        10. During a merge, preserve every open item under Open Questions and every fact under Confirmed States unless the new turns explicitly settled or altered them (in which case record the updated outcome). Never silently drop an item simply because recent turns did not revisit it
        11. If the draft would exceed {target_tokens}, trim in this order: earliest Core Progression details first, then Side Threads, then older Core Progression. Never trim Confirmed States or Open Questions to save space

        {additional_context}

        <conversation>
        {content}
        </conversation>
    """.trimIndent()

    setOf(
        previousArchivist.trim(),
        editableCompressPrompt(previousArchivist).trim(),
    )
}

/** 未被用户手改过的旧内置压缩提示词，读盘归一化时自动升级为「逐步简写早期事件而非删除」版本。 */
internal fun upgradeLegacyCompressPrompt(prompt: String): String =
    if (prompt.trim() in LEGACY_COMPRESS_PROMPTS) DEFAULT_COMPRESS_PROMPT else prompt

/**
 * 渲染滚动压缩提示词：把 `{content}` `{target_tokens}` `{additional_context}` `{locale}` 替换为实际值。
 *
 * [additionalContext] 为空时渲染成空串（提示词里的那一行就只剩一个空行，模型不会看到
 * 「Additional instructions from user:」这种没有内容的引导）。
 */
private val TRAILING_CONVERSATION_FOOTER_REGEX = Regex(
    """(?:\r?\n[ \t]*)*(?:\{additional_context\}\s*)?(?:<conversation>\s*\{content\}\s*</conversation>|\{content\})\s*$"""
)

private val TRAILING_ADDITIONAL_CONTEXT_REGEX = Regex(
    """(?:\r?\n[ \t]*)*\{additional_context\}\s*$"""
)

/**
 * 去掉压缩提示词底部固定拼接的 `{additional_context}` / `<conversation>{content}</conversation>` 尾部。
 *
 * 设置页输入框只编辑前面的压缩规则（系统提示词），隐藏底部固定素材段，避免用户误删 `{content}`
 * 导致压缩请求漏带对话历史。
 */
fun editableCompressPrompt(template: String): String {
    val withoutConversation = TRAILING_CONVERSATION_FOOTER_REGEX.replace(template, "")
    return TRAILING_ADDITIONAL_CONTEXT_REGEX.replace(withoutConversation, "").trimEnd()
}

/**
 * 拆分后的滚动压缩提示词：规则部分放 SYSTEM，对话素材部分放 USER。
 * 这样抗输入审与抗截断均可直接作用在标准系统提示词与载体上。
 */
data class RollingCompressionPromptParts(
    val systemPrompt: String,
    val userContent: String,
)

private fun replaceInstructionPlaceholders(
    text: String,
    targetTokens: Int,
    additionalContext: String,
    locale: String,
): String {
    var result = text
    result = result.replace("{target_tokens}", targetTokens.toString())
    result = result.replace(
        "{additional_context}",
        if (additionalContext.isNotBlank()) "Additional instructions from user: $additionalContext" else "",
    )
    result = result.replace("{locale}", locale)
    return result
}

/**
 * 把滚动压缩模板拆成 SYSTEM（指令）与 USER（`<conversation>…</conversation>` 对话素材）。
 */
fun buildRollingCompressionPromptParts(
    template: String,
    content: String,
    targetTokens: Int,
    additionalContext: String = "",
    locale: String,
): RollingCompressionPromptParts {
    val stripped = editableCompressPrompt(template).ifBlank {
        editableCompressPrompt(DEFAULT_COMPRESS_PROMPT)
    }
    if (!stripped.contains("{content}")) {
        val systemPrompt = replaceInstructionPlaceholders(stripped, targetTokens, additionalContext, locale).trim()
        val userContent = buildString {
            if (additionalContext.isNotBlank() && !stripped.contains("{additional_context}")) {
                appendLine("Additional instructions from user: $additionalContext")
                appendLine()
            }
            appendLine("<conversation>")
            appendLine(content)
            append("</conversation>")
        }
        return RollingCompressionPromptParts(systemPrompt = systemPrompt, userContent = userContent)
    }
    val contentIdx = stripped.indexOf("{content}")
    val before = stripped.substring(0, contentIdx).trimEnd()
    val afterAndContent = stripped.substring(contentIdx)
    val systemPrompt = replaceInstructionPlaceholders(before, targetTokens, additionalContext, locale).trim()
    val userContent = replaceInstructionPlaceholders(afterAndContent, targetTokens, additionalContext, locale)
        .replace("{content}", content)
        .trim()
    return RollingCompressionPromptParts(systemPrompt = systemPrompt, userContent = userContent)
}

fun applyCompressPromptPlaceholders(
    template: String,
    content: String,
    targetTokens: Int,
    additionalContext: String = "",
    locale: String,
): String {
    val hasContent = template.contains("{content}")
    var result = replaceInstructionPlaceholders(template, targetTokens, additionalContext, locale)
    result = result.replace("{content}", content)
    if (!hasContent && content.isNotBlank()) {
        result = buildString {
            val trimmed = result.trimEnd()
            if (trimmed.isNotEmpty()) {
                appendLine(trimmed)
                appendLine()
            }
            if (additionalContext.isNotBlank() && !template.contains("{additional_context}")) {
                appendLine("Additional instructions from user: $additionalContext")
                appendLine()
            }
            appendLine("<conversation>")
            appendLine(content)
            append("</conversation>")
        }
    }
    return result
}

/**
 * 压缩指令，作为一条 user 消息追加在对话末尾，模型直接总结上方的对话历史。
 * 摘要会替代之前的全部历史，按固定的结构输出，避免遗漏继续对话需要的信息。
 *
 * 这是**上游「自动压缩历史」链路**（`ChatRequestFactory.generateCompressionSummary` /
 * `ChatService` 的 context checkpoint）用的提示词，与上面的滚动压缩四栏档案是两件事：
 * 那条链路会把历史整段换成一个 checkpoint 消息，这条只是给「按对话的滚动摘要」写档案。
 *
 * [midTurn] 表示压缩发生在一轮回复的中途：压缩完模型只凭摘要接着干活，摘要得写清楚做到哪了。
 */
internal fun buildCompressPrompt(
    additionalPrompt: String,
    locale: String,
    midTurn: Boolean = false,
): String = buildString {
    appendLine(
        """
        Stop the current task and write a structured summary of the conversation so far. The summary will replace the conversation history as the context for continuing it, so anything not in the summary will be lost.

        Do not call any tools. Respond with the summary only, using exactly the following Markdown structure. Omit a section if there is nothing to put in it.

        [Summary of previous conversation]

        ## User Goals
        What the user wants to achieve, including how their requests evolved over the conversation.

        ## Key Context
        Facts, background, constraints, and preferences the user stated or that were established, including any earlier summary at the start of the conversation.

        ## Decisions and Conclusions
        Choices that were made, answers that were reached, and the reasons behind them.

        ## Tool Results and Artifacts
        Important details from tool calls and their results that are needed to continue: file paths, commands, code, data, links, and search findings. Quote exact values instead of describing them.

        ## Errors and Resolutions
        Problems that came up and how they were resolved, or that they remain unresolved.

        ## Open Items
        Unfinished tasks, open questions, and anything the user is waiting for.

        ## Current State
        What was being worked on right before this summary, and the next step if one is clear.

        Requirements:
        - Keep the section headings as given above, but write the content in the same language as the conversation; if unclear, use $locale
        - Be specific and concrete; prefer exact names and values over general descriptions
        - Do not add any explanation or commentary outside the summary
        """.trimIndent()
    )
    if (midTurn) {
        appendLine()
        appendLine(
            """
            This summary is being written in the middle of your work on the user's latest request, because the context is almost full. Right after it you will continue that work with only the summary as context, and the user will not see or answer anything in between. In "Current State", state exactly which steps are already done, which remain, and the very next action to take, so the work resumes without repeating finished steps.
            """.trimIndent()
        )
    }
    if (additionalPrompt.isNotBlank()) {
        appendLine()
        appendLine("Additional instructions from user: $additionalPrompt")
    }
}.trimEnd()
