package me.rerere.rikkahub.data.ai.context

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 手动压缩的纯逻辑单测。
 *
 * 核心不变量：**手动压缩与阈值压缩只差"什么时候压"**——
 * 计划函数同一个（多一个 `manual` 开关）、执行同一个 `RollingContextManager.compact`。
 * 所以这里断言的是计划函数的三态（默认 / manual / force）与结果映射，
 * 不再有"手动自己发请求"那一套可以测的东西。
 */
class ManualCompressionTest {
    // ---- 阈值闸与滞后闸：manual 放开，force 也放开，默认不放 ----

    @Test
    fun `below threshold only manual produces a plan and force keeps its own semantics`() {
        val messages = conversation(count = 10, charsPerMessage = 400)

        // 默认：低于阈值，不压
        assertNull(createRollingContextPlan(messages, null, THRESHOLD))
        // manual：跳过「未到阈值」与「可压内容太少」，提前压一次
        val manual = createRollingContextPlan(messages, null, THRESHOLD, manual = true)
        assertNotNull("手动压缩必须能压短对话", manual)
        // force 是「整段压光」语义（保留窗口预算 0）：再短的对话也会把能压的全压掉
        val forced = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD, force = true))
        assertEquals("force 不留保留窗口预算，能压的全压", messages.size, forced.messagesToSummarize.size)
        assertTrue(manual!!.messagesToSummarize.size < forced.messagesToSummarize.size)
    }

    @Test
    fun `manual keeps the adaptive window capped by half of the working context`() {
        val messages = conversation(count = 10, charsPerMessage = 400)
        val manual = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD, manual = true))

        // 判定值与计划里一致：无实报时 = 固定开销下限 + 本地估算
        val workingTokens = estimateActiveContextTokens(messages, storedSummary = null)
        // 扩展规范公式：min(阈值 − 固定开销 − 摘要目标, 阈值/2)，手动再按「当前上下文一半」封顶
        val defaultBudget = rollingContextKeepTokenBudget(THRESHOLD, workingTokens, manual = false)
        val manualBudget = rollingContextKeepTokenBudget(THRESHOLD, workingTokens, manual = true)
        val defaultKept = messages.recentWindowCount(tokenBudget = defaultBudget)
        val manualKept = messages.size - manual.sourceMessageIds.size

        // 手动不是把整段压光：保留窗口按「当前上下文一半」封顶，比默认预算留得少但仍在
        assertTrue("手动压缩仍要留最近的原文", manualKept >= MIN_RECENT_MESSAGE_COUNT)
        assertTrue("手动保留窗口不能超过默认预算的窗口", manualKept <= defaultKept)
        assertTrue("一半上下文封顶要真的把窗口压小", manualKept < defaultKept)
        assertEquals(manualKept, messages.recentWindowCount(tokenBudget = manualBudget))
        // 摘要是从第 0 条开始的前缀，覆盖范围 = 保留窗口之前的全部
        assertEquals(messages.size - manualKept, manual.sourceMessageIds.size)
        assertEquals(manual.messagesToSummarize.size, manual.newlyCompressedCount())
        // 摘要范围停在用户轮起点之后：请求不会从助手消息开始
        assertEquals(MessageRole.USER, messages[manual.sourceMessageIds.size].role)
    }

    @Test
    fun `manual and automatic build the exact same plan once the threshold is reached`() {
        // 超过阈值时，手动那份额外封顶（working/2）一定大于阈值预算 → 不生效，两条入口得到同一个计划
        val messages = conversation(count = 30, charsPerMessage = 2_000)

        val automatic = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD))
        val manual = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD, manual = true))

        assertEquals(automatic.sourceMessageIds, manual.sourceMessageIds)
        assertEquals(automatic.messagesToSummarize.size, manual.messagesToSummarize.size)
        assertEquals(automatic.coveredCount, manual.coveredCount)
        assertEquals(automatic.targetTokens, manual.targetTokens)
        // force 与自动计划不同：它把保留窗口压到 0（整段压光），覆盖范围一定更大
        val forced = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD, force = true))
        assertTrue(forced.sourceMessageIds.size > automatic.sourceMessageIds.size)
    }

    @Test
    fun `manual continues an existing summary instead of restarting it`() {
        val first = conversation(count = 30, charsPerMessage = 2_000)
        val firstPlan = requireNotNull(createRollingContextPlan(first, null, THRESHOLD, manual = true))
        val summary = newRollingContextSummary(
            previous = null,
            generated = "第一段摘要",
            sourceMessageIds = firstPlan.sourceMessageIds,
            nowMillis = 1L,
        )

        val longer = first + conversation(count = 10, offset = 30, charsPerMessage = 2_000)
        val nextPlan = requireNotNull(createRollingContextPlan(longer, summary, THRESHOLD, manual = true))

        // 续压：旧摘要作为 previous 带进计划，覆盖范围在旧范围之后继续扩大
        assertEquals("第一段摘要", nextPlan.previousSummary?.content)
        assertTrue(nextPlan.sourceMessageIds.take(firstPlan.sourceMessageIds.size) == firstPlan.sourceMessageIds)
        // 这次压进去的只有新的一段
        assertEquals(nextPlan.messagesToSummarize.size, nextPlan.newlyCompressedCount())
    }

    // ---- 压缩后前缀条数：摘要覆盖到第几条 ----

    @Test
    fun `compressed prefix count grows with each compaction`() {
        val messages = conversation(count = 30, charsPerMessage = 2_000)
        val firstPlan = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD))
        val summary = newRollingContextSummary(
            previous = null,
            generated = "摘要",
            sourceMessageIds = firstPlan.sourceMessageIds,
            nowMillis = 1L,
        )
        // 压完以后摘要覆盖的前缀条数 = 计划覆盖的条数（LCP 对账）
        assertEquals(firstPlan.sourceMessageIds.size, summary.coveredMessageCount(messages))

        // 对话又长了一截：续压后覆盖范围继续往上加，前缀键一起变长
        val longer = messages + conversation(count = 20, offset = 30, charsPerMessage = 2_000)
        assertEquals(firstPlan.sourceMessageIds.size, summary.coveredMessageCount(longer))
        val next = requireNotNull(createRollingContextPlan(longer, summary, THRESHOLD))
        assertEquals(firstPlan.sourceMessageIds.size + next.messagesToSummarize.size, next.sourceMessageIds.size)

        // 中间被改动过（重新生成）：覆盖停在改动点之前，剩下的会重新压
        val edited = messages.toMutableList().also { it[2] = it[2].copy(id = Uuid.random()) }
        assertEquals(2, summary.coveredMessageCount(edited))
    }

    // ---- 压缩进行中会话被改动：落库前的对账（源 refreshRollingContextSummary 里同一道闸） ----

    @Test
    fun `plan stays applicable while the covered prefix is untouched`() {
        val messages = conversation(count = 10, charsPerMessage = 400)
        val plan = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD, manual = true))

        assertTrue(plan.isStillApplicableTo(messages))
        // 末尾追加新消息不影响前缀：压缩期间用户只是继续聊，不算会话变过
        assertTrue(plan.isStillApplicableTo(messages + conversation(count = 4, offset = 10, charsPerMessage = 400)))
    }

    @Test
    fun `plan becomes stale when the branch diverges inside the covered prefix`() {
        val messages = conversation(count = 10, charsPerMessage = 400)
        val plan = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD, manual = true))

        // 重新生成覆盖范围内的第一条：分支整体换掉，旧的 sourceMessageIds 指向不存在的消息
        val edited = messages.toMutableList().also { it[0] = it[0].copy(id = Uuid.random()) }
        assertFalse(plan.isStillApplicableTo(edited))
    }

    @Test
    fun `plan becomes stale when the conversation got shorter`() {
        val messages = conversation(count = 10, charsPerMessage = 400)
        val plan = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD, manual = true))

        assertFalse(plan.isStillApplicableTo(messages.take(plan.sourceMessageIds.size - 1)))
    }

    @Test
    fun `save guard accepts an untouched conversation and rejects a changed one`() {
        val messages = conversation(count = 10, charsPerMessage = 400)
        val plan = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD, manual = true))

        // 没变：通过 —— compact 里这是「可以 save」的前提
        requireCompressionStillApplicable(plan, latestStoredSummary = null, latestMessages = messages)

        // 分支变了：抛出 → compact 在 save 之前退出，摘要不落库、不建索引
        val edited = messages.toMutableList().also { it[0] = it[0].copy(id = Uuid.random()) }
        val error = assertThrows(IllegalStateException::class.java) {
            requireCompressionStillApplicable(plan, latestStoredSummary = null, latestMessages = edited)
        }
        assertEquals("Conversation changed while compression was running", error.message)

        // 另一次压缩先把摘要落了库：同样不允许覆盖
        assertThrows(IllegalStateException::class.java) {
            requireCompressionStillApplicable(
                plan = plan,
                latestStoredSummary = RollingContextSummary(content = "别的摘要", sourceMessageIds = listOf("x")),
                latestMessages = messages,
            )
        }
    }

    @Test
    fun `save guard accepts a continuation of the same summary`() {
        val messages = conversation(count = 30, charsPerMessage = 2_000)
        val firstPlan = requireNotNull(createRollingContextPlan(messages, null, THRESHOLD))
        val summary = newRollingContextSummary(
            previous = null,
            generated = "第一段摘要",
            sourceMessageIds = firstPlan.sourceMessageIds,
            nowMillis = 1L,
        )
        val longer = messages + conversation(count = 26, offset = 30, charsPerMessage = 2_000)
        val nextPlan = requireNotNull(createRollingContextPlan(longer, summary, THRESHOLD))

        // 续压：最新摘要就是计划里那份 previous，前缀也没变 → 允许落库
        requireCompressionStillApplicable(nextPlan, latestStoredSummary = summary, latestMessages = longer)
    }

    // ---- 结果映射：共用压缩的结果 → UI 状态 ----

    @Test
    fun `outcomes map to the five manual compression states`() {
        val plan = RollingContextPlan(
            previousSummary = null,
            messagesToSummarize = emptyList(),
            sourceMessageIds = List(30) { "id-$it" },
            coveredCount = 10,
        )
        val summary = RollingContextSummary(content = "摘要", sourceMessageIds = plan.sourceMessageIds)

        val compressed = RollingContextCompaction.Compacted(plan, summary).toManualOutcome()
        assertEquals(ManualCompressionResult.COMPRESSED, compressed.result)
        assertEquals(20, compressed.newlyCompressed)
        assertEquals(30, compressed.coveredCount)

        assertEquals(
            ManualCompressionResult.NOTHING_TO_COMPRESS,
            RollingContextCompaction.NothingToCompress.toManualOutcome().result,
        )
        assertEquals(
            ManualCompressionResult.DISABLED,
            RollingContextCompaction.Disabled.toManualOutcome().result,
        )
        assertEquals(
            ManualCompressionResult.BUSY,
            RollingContextCompaction.Busy.toManualOutcome().result,
        )
    }

    @Test
    fun `plan without fresh messages reports zero instead of a negative count`() {
        val plan = RollingContextPlan(
            previousSummary = null,
            messagesToSummarize = emptyList(),
            sourceMessageIds = List(10) { "id-$it" },
            coveredCount = 12,
        )
        assertEquals(0, plan.newlyCompressedCount())
    }

    @Test
    fun `summary lines carry the numbers users see`() {
        val compressed = ManualCompressionOutcome(ManualCompressionResult.COMPRESSED, newlyCompressed = 20, coveredCount = 30)
        assertTrue(manualCompressionMessage(compressed).contains("20"))
        assertTrue(manualCompressionMessage(compressed).contains("30"))
        assertTrue(
            manualCompressionMessage(ManualCompressionOutcome(ManualCompressionResult.NOTHING_TO_COMPRESS))
                .contains("没有可压缩"),
        )
        assertTrue(
            manualCompressionMessage(
                ManualCompressionOutcome(ManualCompressionResult.FAILED, failureReason = "网络超时"),
            ).contains("网络超时"),
        )
        assertTrue(
            manualCompressionMessage(ManualCompressionOutcome(ManualCompressionResult.DISABLED)).contains("滚动压缩"),
        )
        assertTrue(
            manualCompressionMessage(ManualCompressionOutcome(ManualCompressionResult.BUSY)).contains("正在"),
        )

        val oversized = ManualCompressionOutcome(
            result = ManualCompressionResult.COMPRESSED,
            newlyCompressed = 10,
            coveredCount = 40,
            summaryTokens = 9_200,
        )
        val oversizedMsg = manualCompressionMessage(oversized)
        assertTrue(oversizedMsg.contains("9200"))
        assertTrue(oversizedMsg.contains("8000"))
    }

    // ---- 开关闸：两条入口共用同一个判定 ----

    @Test
    fun `threshold helper is the single on off gate`() {
        assertNull(automaticRollingContextThreshold(enabled = false, configuredThresholdTokens = THRESHOLD))
        assertEquals(
            THRESHOLD,
            automaticRollingContextThreshold(enabled = true, configuredThresholdTokens = THRESHOLD),
        )
        // 未配置（0）回退默认值，和 effectiveRollingContextThreshold 一致
        assertEquals(
            DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS,
            automaticRollingContextThreshold(enabled = true, configuredThresholdTokens = 0),
        )
        assertFalse(
            automaticRollingContextThreshold(enabled = true, configuredThresholdTokens = 0) == null,
        )
    }

    // ---- helpers ----

    private fun conversation(count: Int, offset: Int = 0, charsPerMessage: Int): List<UIMessage> =
        List(count) { index ->
            val role = if (index % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT
            UIMessage(
                id = Uuid.parse("00000000-0000-0000-0000-%012d".format(offset + index)),
                role = role,
                parts = listOf(UIMessagePart.Text("第${offset + index}条：" + "内".repeat(charsPerMessage))),
            )
        }

    private companion object {
        const val THRESHOLD = 32_000
    }
}
