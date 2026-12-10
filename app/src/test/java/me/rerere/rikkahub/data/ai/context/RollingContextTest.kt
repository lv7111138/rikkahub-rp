package me.rerere.rikkahub.data.ai.context

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_COMPRESS_PROMPT
import me.rerere.rikkahub.data.ai.prompts.applyCompressPromptPlaceholders
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 滚动压缩的纯逻辑单测：摘要续压、覆盖对齐、注入形状、阈值与设置默认值。
 * 不碰 Android/网络，全部可以直接在 JVM 上跑。
 */
class RollingContextTest {
    // 「固定开销反推」是进程级缓存：不清理的话前一个用例反推出的大开销会撑爆后一个用例的保留窗口
    @Before
    fun resetFixedOverhead() = resetMeasuredFixedOverheadForTest()

    // ---- 摘要在下一段继续压缩，而不是重新开一份 ----

    @Test
    fun `summary continues onto the next segment instead of restarting`() {
        val first = conversation(count = 30)
        val firstPlan = requireNotNull(createRollingContextPlan(first, null, THRESHOLD)) {
            "长对话应该触发第一次压缩"
        }
        assertNull(firstPlan.previousSummary)
        assertTrue(firstPlan.messagesToSummarize.isNotEmpty())

        val firstSummary = newRollingContextSummary(
            previous = null,
            generated = "第一段摘要：主角叫阿澈，正在找失落的火种。",
            sourceMessageIds = firstPlan.sourceMessageIds,
            nowMillis = 1_000L,
        )
        assertEquals(1, firstSummary.compressionCount)

        // 对话又长了一截：末尾追加新消息，旧覆盖范围不变
        val longer = first + conversation(count = 20, offset = 30)
        val secondPlan = requireNotNull(createRollingContextPlan(longer, firstSummary, THRESHOLD)) {
            "超过阈值应该再压一次"
        }

        // 续压：旧摘要作为 previous 带进新计划，覆盖范围在旧范围之后继续扩大
        assertNotNull(secondPlan.previousSummary)
        assertEquals("第一段摘要：主角叫阿澈，正在找失落的火种。", secondPlan.previousSummary?.content)
        assertTrue(
            "新的覆盖范围必须包含旧的覆盖范围",
            secondPlan.sourceMessageIds.take(firstPlan.sourceMessageIds.size) == firstPlan.sourceMessageIds,
        )
        assertTrue(secondPlan.sourceMessageIds.size > firstPlan.sourceMessageIds.size)

        // 新计划只压「还没压过」的那一段，不会把旧消息再发一遍给摘要模型
        assertEquals(
            firstPlan.sourceMessageIds.size + secondPlan.messagesToSummarize.size,
            secondPlan.sourceMessageIds.size,
        )

        // 提示词来自设置项（四栏档案），续压素材带着旧摘要 + 「整体合并重写」标记，
        // {target_tokens} 被替换成这次的目标 token
        val prompt = applyCompressPromptPlaceholders(
            template = DEFAULT_COMPRESS_PROMPT,
            content = secondPlan.toMergeCompressionContent(),
            targetTokens = 8_000,
            locale = "简体中文",
        )
        assertTrue(prompt.contains("第一段摘要：主角叫阿澈"))
        assertTrue(prompt.contains("[Previous summary — integrate it with the new conversation below into ONE complete summary]"))
        assertTrue(prompt.contains("[user]"))
        assertTrue(prompt.contains("[assistant]"))
        assertTrue(prompt.contains("Aim for roughly 8000 tokens"))
        assertFalse(prompt.contains("{target_tokens}"))
        assertFalse(prompt.contains("{content}"))

        // 合并后的摘要记录次数 +1，内容换成模型的新输出
        val merged = newRollingContextSummary(
            previous = firstSummary,
            generated = "第二段摘要：火种在旧塔里。",
            sourceMessageIds = secondPlan.sourceMessageIds,
            nowMillis = 2_000L,
        )
        assertEquals(2, merged.compressionCount)
        assertEquals("第二段摘要：火种在旧塔里。", merged.content)
        assertEquals(secondPlan.sourceMessageIds, merged.sourceMessageIds)
    }

    @Test
    fun `buildSegmentText preserves full middle conversation beyond 48k chars without dropping days`() {
        val early = message(MessageRole.USER, "第1天清晨事件：" + "甲".repeat(36_000), id = 1)
        val middle = message(MessageRole.ASSISTANT, "第2天整天重要剧情：拿到了关键合同与钥匙。" + "乙".repeat(20_000), id = 2)
        val late = message(MessageRole.USER, "第3天夜晚事件：" + "丙".repeat(25_000), id = 3)

        val segment = buildSegmentText(listOf(early, middle, late))
        assertTrue("总字符应超过原 48000 上限并完整保留", segment.length > 80_000)
        assertTrue(segment.contains("第1天清晨事件"))
        assertTrue("中段第2天整天剧情必须完整发给压缩模型", segment.contains("第2天整天重要剧情：拿到了关键合同与钥匙。"))
        assertTrue(segment.contains("第3天夜晚事件"))
        assertFalse(segment.contains("中间省略"))
    }

    @Test
    fun `model returning nothing keeps the previous summary`() {
        assertEquals("旧摘要", mergeRollingSummaryContent("旧摘要", "   "))
        assertEquals("新摘要", mergeRollingSummaryContent("旧摘要", " 新摘要 "))
    }

    // ---- 覆盖范围按最长公共前缀对账 ----

    @Test
    fun `coverage survives a regenerated tail`() {
        val messages = conversation(count = 6)
        val summary = RollingContextSummary(
            content = "摘要",
            sourceMessageIds = messages.take(4).map { it.id.toString() },
        )
        assertEquals(4, summary.coveredMessageCount(messages))

        // 重新生成最后一条：前缀没动，覆盖仍然完整
        val regenerated = messages.take(5) + message(MessageRole.ASSISTANT, "重新生成的回复", id = 99)
        assertEquals(4, summary.coveredMessageCount(regenerated))

        // 编辑中间某条：只保留编辑点之前的覆盖
        val edited = listOf(messages[0], messages[1], message(MessageRole.USER, "被改过的消息", id = 100)) +
            messages.drop(3)
        assertEquals(2, summary.coveredMessageCount(edited))
    }

    @Test
    fun `stale summary does not count as coverage`() {
        val messages = conversation(count = 6)
        val stale = RollingContextSummary(content = "旧摘要", sourceMessageIds = listOf("not-a-message"))
        assertEquals(0, stale.coveredMessageCount(messages))

        // 覆盖为 0 时摘要不参与计算，也不能当成 previousSummary 续压
        val plan = createRollingContextPlan(messages + conversation(count = 30, offset = 6), stale, THRESHOLD)
        assertNotNull(plan)
        assertNull(plan?.previousSummary)
    }

    // ---- 阈值 / 保留窗口 ----

    @Test
    fun `short conversation is never compacted`() {
        assertNull(createRollingContextPlan(conversation(count = 6, chars = 20), null, THRESHOLD))
        assertNull(createRollingContextPlan(conversation(count = 4), null, THRESHOLD))
    }

    @Test
    fun `compaction range always ends right before a user turn`() {
        // 位置 27 是 assistant：不往回缩的话，保留窗口会从助手消息开始，请求前缀就坏了
        val messages = buildList {
            add(message(MessageRole.ASSISTANT, "开场白"))
            repeat(30) { index ->
                val role = if (index % 2 == 0) MessageRole.ASSISTANT else MessageRole.USER
                add(message(role, "内容".repeat(900)))
            }
        }
        val plan = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD))
        val next = messages.getOrNull(plan.sourceMessageIds.size)
        assertEquals(MessageRole.USER, next?.role)
        // 覆盖条数与摘要范围一致，且确实是往回缩过的
        assertEquals(plan.sourceMessageIds.size, plan.messagesToSummarize.size)
        assertEquals(24, plan.sourceMessageIds.size)
    }

    @Test
    fun `threshold is used as-is when positive and falls back only for unset`() {
        // 扩展规范口径：>0 原样采用（此前移植侧 >=4000 才采用，1~3999 会被静默换成默认值）
        assertEquals(DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS, effectiveRollingContextThreshold(0))
        assertEquals(DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS, effectiveRollingContextThreshold(-1))
        assertEquals(1, effectiveRollingContextThreshold(1))
        assertEquals(3_999, effectiveRollingContextThreshold(3_999))
        assertEquals(4_000, effectiveRollingContextThreshold(4_000))
        assertEquals(150_000, effectiveRollingContextThreshold(150_000))
        assertEquals(48_000, effectiveRollingContextThreshold(48_000))
    }

    // ---- 注入形状 ----

    @Test
    fun `summary block uses de-fingerprinted session_context_notes tag and priority wording`() {
        val summary = RollingContextSummary(content = "主角叫阿澈。", sourceMessageIds = listOf("a"), updatedAtMillis = 1)
        val block = buildRollingContextBlock(summary)

        assertEquals("session_context_notes", ROLLING_CONTEXT_TAG)
        assertTrue(block.contains("<$ROLLING_CONTEXT_TAG>"))
        assertTrue(block.trimEnd().endsWith("</$ROLLING_CONTEXT_TAG>"))
        // 去指纹化改写：不含 character card / rolling_context_summary 等预设特征词，保留优先级语义
        assertFalse(block.contains("character card", ignoreCase = true))
        assertFalse(block.contains("rolling_context_summary"))
        assertTrue(block.contains("以纪要为准"))
        assertTrue(block.contains("主角叫阿澈。"))
        assertFalse(block.contains("已覆盖最早的"))
        assertFalse(block.contains("{locale}"))
    }

    @Test
    fun `summary block lands on the tail of the first system message`() {
        val messages = listOf(
            UIMessage.system("你是助手"),
            UIMessage.user("第一问"),
            UIMessage.assistant("第一答"),
            UIMessage.system("第二条系统消息"),
            UIMessage.user("现在怎么办"),
        )
        val block = buildRollingContextBlock(
            RollingContextSummary(content = "摘要正文", sourceMessageIds = listOf("a"), updatedAtMillis = 1),
        )

        val injected = messages.appendRollingContextSummary(block)

        // 条数与顺序不变：摘要并进第一条 system，而不是新增一条中段 system 块
        assertEquals(messages.size, injected.size)
        assertEquals(MessageRole.SYSTEM, injected[0].role)
        assertTrue(injected[0].toText().startsWith("你是助手"))
        assertTrue(injected[0].toText().endsWith(block))
        // 其它消息逐字节不变（前缀缓存照常命中），最后一条用户消息也不带摘要
        assertEquals(messages[1], injected[1])
        assertEquals(messages[2], injected[2])
        assertEquals(messages[3], injected[3])
        assertEquals(messages[4], injected[4])
        assertFalse(injected[4].toText().contains(ROLLING_CONTEXT_TAG))
    }

    @Test
    fun `summary block falls back to a fresh system message without any system`() {
        val messages = listOf(UIMessage.user("只有用户"))
        val block = buildRollingContextBlock(
            RollingContextSummary(content = "摘要", sourceMessageIds = listOf("a"), updatedAtMillis = 1),
        )

        val injected = messages.appendRollingContextSummary(block)

        assertEquals(2, injected.size)
        assertEquals(MessageRole.SYSTEM, injected[0].role)
        assertEquals(block.trim(), injected[0].toText())
        assertEquals(messages[0], injected[1])
        // 没有块时原样返回
        assertEquals(messages, messages.appendRollingContextSummary(null))
        assertEquals(messages, messages.appendRollingContextSummary("  "))
    }

    @Test
    fun `recall block inserts as synthetic system message at depth 4 before recent turns`() {
        val messages = listOf(
            UIMessage.system("你是助手"),
            UIMessage.user("第一问"),
            UIMessage.assistant("第一答"),
            UIMessage.user("第二问"),
            UIMessage.assistant("第二答"),
            UIMessage.user("第三问"),
            UIMessage.assistant("第三答"),
            UIMessage.user("现在怎么办"),
        )
        val block = "<recalled_turn_excerpts>\n原文片段\n</recalled_turn_excerpts>"

        val injected = messages.insertHistoryRecallAtDepth(block)

        assertEquals(messages.size + 1, injected.size)
        // 倒数第 4 条（第二答）之前插入，前面 4 条逐字节不变以保前缀缓存，后面垫着最近 4 条对话
        assertEquals(messages.take(4), injected.take(4))
        assertEquals(MessageRole.SYSTEM, injected[4].role)
        assertTrue(injected[4].isSynthetic)
        assertEquals(block, injected[4].toText())
        assertEquals(messages.drop(4), injected.drop(5))
    }

    @Test
    fun `recall block clamps after leading system messages when dialogue is shorter than depth`() {
        val messages = listOf(
            UIMessage.system("你是助手"),
            UIMessage.system("世界书头"),
            UIMessage.user("第一问"),
            UIMessage.user("第二问"),
        )
        val block = "<recalled_turn_excerpts>\n原文\n</recalled_turn_excerpts>"

        val injected = messages.insertHistoryRecallAtDepth(block)

        assertEquals(5, injected.size)
        assertEquals(messages[0], injected[0])
        assertEquals(messages[1], injected[1])
        assertEquals(MessageRole.SYSTEM, injected[2].role)
        assertEquals(block, injected[2].toText())
        assertEquals(messages[2], injected[3])
        assertEquals(messages[3], injected[4])
    }

    @Test
    fun `recall injection skips blank input and avoids splitting tool turn`() {
        val base = listOf(UIMessage.system("系统"), UIMessage.user("只有用户"))
        assertEquals(base, base.insertHistoryRecallAtDepth(null))
        assertEquals(base, base.insertHistoryRecallAtDepth("  "))

        val toolAssistant = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Tool(toolCallId = "c1", toolName = "t", input = "{}", output = emptyList())),
        )
        val withTools = listOf(
            UIMessage.system("系统"),
            UIMessage.user("问1"),
            toolAssistant,
            UIMessage(role = MessageRole.TOOL, parts = emptyList()),
            UIMessage.user("问2"),
        )
        val block = "<recalled_turn_excerpts>\n原文\n</recalled_turn_excerpts>"
        val injected = withTools.insertHistoryRecallAtDepth(block, depth = 3)
        // depth=3 原指在 toolAssistant 之前（会拆开 问1 -> toolAssistant），应回退到 问1 之前
        assertEquals(withTools[0], injected[0])
        assertEquals(block, injected[1].toText())
        assertEquals(withTools.drop(1), injected.drop(2))
    }

    // ---- 设置默认值（旧数据没有这些键） ----

    @Test
    fun `settings default to compression on and keep old data readable`() {
        val defaults = DisplaySetting()
        assertTrue(defaults.enableRollingContextSummary)
        assertEquals(DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS, defaults.rollingContextThresholdTokens)

        // 升级前盘上的 JSON 没有这两个键：必须按默认值解码，不能让 PreferencesStore 崩
        val old = JsonInstant.decodeFromString<DisplaySetting>("""{"userNickname":"me","showTokenUsage":false}""")
        assertEquals("me", old.userNickname)
        assertFalse(old.showTokenUsage)
        assertTrue(old.enableRollingContextSummary)
        assertEquals(DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS, old.rollingContextThresholdTokens)

        // 新值的往返
        val roundTrip = JsonInstant.decodeFromString<DisplaySetting>(
            JsonInstant.encodeToString(
                defaults.copy(enableRollingContextSummary = false, rollingContextThresholdTokens = 64_000)
            )
        )
        assertFalse(roundTrip.enableRollingContextSummary)
        assertEquals(64_000, roundTrip.rollingContextThresholdTokens)
    }

    @Test
    fun `reportedPromptTokens uses lastUsage instead of multi-step cumulative usage`() {
        val multiStepAssistant = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("已通过 game_content 输出正文")),
            // 累计 usage = 85K + 86K = 171K，实际最后一步上下文仅 86K
            usage = TokenUsage(promptTokens = 171_000, completionTokens = 2_000),
            lastUsage = TokenUsage(promptTokens = 86_000, completionTokens = 1_000),
        )
        assertEquals(86_000, multiStepAssistant.reportedPromptTokens())

        val messages = conversation(count = 20, chars = 4_000) + multiStepAssistant
        val summary = RollingContextSummary(
            content = "前情摘要",
            sourceMessageIds = messages.take(10).map { it.id.toString() },
            updatedAtMillis = 1_000L,
        )
        // 若误读累计 usage(171K) 会超过 150K 阈值触发重压；读 lastUsage(86K) 则不会触发
        assertNull(createRollingContextPlan(messages, summary, thresholdTokens = 150_000))
    }

    @Test
    fun `stale pre-compression message usage in keep window does not re-trigger compaction`() {
        val tz = TimeZone.currentSystemDefault()
        val beforeCompactionTime = Instant.fromEpochMilliseconds(1_000_000L).toLocalDateTime(tz)
        val compactionSavedAt = 2_000_000L
        val afterCompactionTime = Instant.fromEpochMilliseconds(3_000_000L).toLocalDateTime(tz)

        val msgs = List(14) { index ->
            val role = if (index % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT
            UIMessage(
                id = Uuid.parse("00000000-0000-0000-0000-%012d".format(index)),
                role = role,
                parts = listOf(UIMessagePart.Text("第${index}条：" + "内".repeat(1_000))),
                createdAt = beforeCompactionTime,
                // 保留窗口里最后一条旧助手消息带着压缩前实报的 160K
                lastUsage = if (index == 13) TokenUsage(promptTokens = 160_000, completionTokens = 500) else null,
            )
        }
        val summary = RollingContextSummary(
            content = "压缩后的摘要",
            sourceMessageIds = msgs.take(8).map { it.id.toString() },
            updatedAtMillis = compactionSavedAt,
        )

        // 刚压缩完尚未有新请求实报：不应读压缩前旧消息的 160K，应回落估算且远低于 150K
        assertNull(lastProviderPromptTokens(msgs, summary))
        assertNull(createRollingContextPlan(msgs, summary, thresholdTokens = 150_000))

        // 压缩后发起的新一轮请求实报 85K：正常采用 85K，仍低于 150K，不触发
        val afterTurn = msgs + listOf(
            UIMessage(
                id = Uuid.parse("00000000-0000-0000-0000-%012d".format(14)),
                role = MessageRole.USER,
                parts = listOf(UIMessagePart.Text("新提问")),
                createdAt = afterCompactionTime,
            ),
            UIMessage(
                id = Uuid.parse("00000000-0000-0000-0000-%012d".format(15)),
                role = MessageRole.ASSISTANT,
                parts = listOf(UIMessagePart.Text("新回复")),
                createdAt = afterCompactionTime,
                lastUsage = TokenUsage(promptTokens = 85_000, completionTokens = 400),
            ),
        )
        assertEquals(85_000, lastProviderPromptTokens(afterTurn, summary))
        assertNull(createRollingContextPlan(afterTurn, summary, thresholdTokens = 150_000))
    }

    // ---- helpers ----

    private fun conversation(count: Int, offset: Int = 0, chars: Int = 2_000): List<UIMessage> = buildList {
        repeat(count) { index ->
            val role = if (index % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT
            add(message(role, "第${offset + index}条：" + "内容".repeat(chars / 2), id = offset + index))
        }
    }

    private fun message(role: MessageRole, text: String, id: Int = 0): UIMessage = UIMessage(
        id = Uuid.parse("00000000-0000-0000-0000-%012d".format(id)),
        role = role,
        parts = listOf(UIMessagePart.Text(text)),
    )

    private companion object {
        const val THRESHOLD = 32_000
    }
}
