package me.rerere.rikkahub.data.ai.context

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_COMPRESS_PROMPT
import me.rerere.rikkahub.data.ai.prompts.applyCompressPromptPlaceholders
import me.rerere.rikkahub.data.ai.prompts.buildRollingCompressionPromptParts
import me.rerere.rikkahub.data.ai.prompts.editableCompressPrompt
import me.rerere.rikkahub.data.ai.prompts.upgradeLegacyCompressPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 滚动压缩提示词的单测：四栏档案结构、`{target_tokens}` 等占位符替换、用户自定义提示词生效。
 */
class RollingCompressPromptTest {
    @Test
    fun `default prompt keeps the four section dossier and all eleven rules`() {
        // 四栏档案（规则 1）
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("- Core Progression:"))
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("- Side Threads:"))
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("- Confirmed States:"))
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("- Open Questions:"))
        // 11 条规则一条不少
        (1..11).forEach { rule ->
            assertTrue("缺少规则 $rule", DEFAULT_COMPRESS_PROMPT.contains("$rule. "))
        }
        // 四个占位符都在
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("{locale}"))
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("{target_tokens}"))
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("{additional_context}"))
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("{content}"))
        // 规则 11：超限时不删事件/不跳整天，而是逐步把更早期事件简写成单行里程碑，绝不裁剪重要状态/未解决
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("Never delete historical events or skip an entire day/period"))
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("progressively abbreviate earlier events into brief single-line milestones"))
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("NEVER trimming Confirmed States or Open Questions"))
        // 素材包裹标签
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("<conversation>"))
        assertTrue(DEFAULT_COMPRESS_PROMPT.contains("</conversation>"))
    }

    @Test
    fun `placeholders are replaced with the target tokens and the material`() {
        val prompt = applyCompressPromptPlaceholders(
            template = DEFAULT_COMPRESS_PROMPT,
            content = "[user] 阿澈推开了旧塔的门",
            targetTokens = 8_000,
            additionalContext = "别写心理描写",
            locale = "简体中文",
        )

        assertTrue(prompt.contains("Aim for roughly 8000 tokens"))
        assertTrue(prompt.contains("Write the output in 简体中文"))
        assertTrue(prompt.contains("Additional instructions from user: 别写心理描写"))
        assertTrue(prompt.contains("[user] 阿澈推开了旧塔的门"))
        listOf("{target_tokens}", "{locale}", "{additional_context}", "{content}").forEach { placeholder ->
            assertFalse("占位符没被替换：$placeholder", prompt.contains(placeholder))
        }
    }

    @Test
    fun `empty additional context leaves no dangling instruction line`() {
        val prompt = applyCompressPromptPlaceholders(
            template = DEFAULT_COMPRESS_PROMPT,
            content = "素材",
            targetTokens = 512,
            additionalContext = "",
            locale = "English",
        )

        assertFalse(prompt.contains("Additional instructions from user:"))
        assertTrue(prompt.contains("Aim for roughly 512 tokens"))
    }

    @Test
    fun `user edited compress prompt takes effect`() {
        // settings.compressPrompt 是用户可改的：换成自己的模板后，产出的提示词就是自己的
        val custom = "把对话压成三行：\n目标 {target_tokens} tokens\n===\n{content}\n==="
        val prompt = applyCompressPromptPlaceholders(
            template = custom,
            content = "第一段",
            targetTokens = 2_048,
            locale = "简体中文",
        )

        assertEquals("把对话压成三行：\n目标 2048 tokens\n===\n第一段\n===", prompt)
        assertFalse(prompt.contains("<conversation>"))
    }

    @Test
    fun `editableCompressPrompt hides fixed footer and buildRollingCompressionPromptParts splits system and user`() {
        val editable = editableCompressPrompt(DEFAULT_COMPRESS_PROMPT)
        assertFalse(editable.contains("{additional_context}"))
        assertFalse(editable.contains("{content}"))
        assertFalse(editable.contains("<conversation>"))
        assertTrue(editable.contains("11. Never delete historical events"))

        // 即使保存的是已经去掉尾部的提示词，再次调用依然幂等，且自动补回 <conversation>{content}</conversation>
        assertEquals(editable, editableCompressPrompt(editable))

        val partsFromStripped = buildRollingCompressionPromptParts(
            template = editable,
            content = "[user] 第一句\n[assistant] 第一答",
            targetTokens = 4_000,
            locale = "简体中文",
        )
        assertTrue(partsFromStripped.systemPrompt.contains("conversation continuity archivist"))
        assertTrue(partsFromStripped.systemPrompt.contains("Aim for roughly 4000 tokens"))
        assertTrue(partsFromStripped.systemPrompt.contains("Write the output in 简体中文"))
        assertFalse(partsFromStripped.systemPrompt.contains("<conversation>"))
        assertTrue(partsFromStripped.userContent.startsWith("<conversation>"))
        assertTrue(partsFromStripped.userContent.contains("[user] 第一句"))
        assertTrue(partsFromStripped.userContent.endsWith("</conversation>"))

        // applyCompressPromptPlaceholders 对去掉 {content} 的模板也会自动补齐对话素材
        val applied = applyCompressPromptPlaceholders(
            template = editable,
            content = "[user] 测试",
            targetTokens = 2_000,
            locale = "简体中文",
        )
        assertTrue(applied.contains("<conversation>\n[user] 测试\n</conversation>"))
    }

    @Test
    fun `first compaction material has no merge marker and merge material does`() {
        val first = plan(previousSummary = null)
        val firstContent = first.toCompressionContent()
        assertFalse(firstContent.contains("[Previous summary"))
        assertFalse(firstContent.contains("[Existing summary"))
        assertTrue(firstContent.contains("[user] 第一问"))
        assertTrue(firstContent.contains("[assistant] 第一答"))

        val summary = RollingContextSummary(content = "旧摘要正文", sourceMessageIds = listOf("a"), updatedAtMillis = 1)
        val mergeContent = plan(previousSummary = summary).toMergeCompressionContent()
        // 规则 9 认的标记头 + 旧摘要正文，旧栏头不会因为拼接而重复
        assertTrue(mergeContent.contains("[Previous summary — integrate it with the new conversation below into ONE complete summary]"))
        assertTrue(mergeContent.contains("旧摘要正文"))
        assertFalse(mergeContent.contains("[Existing summary"))

        // 边缘态（覆盖 > 0 但正文为空）：退化成「仅供参考」标记，规则 8 生效
        val emptySummary = RollingContextSummary(content = " ", sourceMessageIds = listOf("a"), updatedAtMillis = 1)
        val edge = plan(previousSummary = emptySummary).toCompressionContent()
        assertFalse(edge.contains("[Existing summary"))
        assertFalse(edge.contains("[Previous summary"))
    }

    @Test
    fun `legacy untouched compress prompt upgrades while user custom prompt stays intact`() {
        val custom = "用户自定义压缩规则"
        assertEquals(custom, upgradeLegacyCompressPrompt(custom))
        val oldArchivist = """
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
        assertEquals(DEFAULT_COMPRESS_PROMPT, upgradeLegacyCompressPrompt(oldArchivist))
        assertEquals(DEFAULT_COMPRESS_PROMPT, upgradeLegacyCompressPrompt(editableCompressPrompt(oldArchivist)))
    }

    private fun plan(previousSummary: RollingContextSummary?): RollingContextPlan = RollingContextPlan(
        previousSummary = previousSummary,
        messagesToSummarize = listOf(
            message(MessageRole.USER, "第一问", 1),
            message(MessageRole.ASSISTANT, "第一答", 2),
        ),
        sourceMessageIds = listOf("1", "2"),
        coveredCount = 0,
        targetTokens = 8_000,
    )

    private fun message(role: MessageRole, text: String, id: Int): UIMessage = UIMessage(
        id = Uuid.parse("00000000-0000-0000-0000-%012d".format(id)),
        role = role,
        parts = listOf(UIMessagePart.Text(text)),
    )
}
