package me.rerere.rikkahub.data.ai.context

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 滚动压缩诊断的单测：环形缓冲上限、判定分支（阈值跳过 / 滞后跳过 / 触发）都留下可读的一行。
 *
 * 日志本身用 `Log.i`（JVM 单测里被 `isReturnDefaultValues` 吃掉），断言只针对进程内环形缓冲。
 */
class RollingDiagnosticsTest {
    @Before
    fun resetFixedOverhead() = resetMeasuredFixedOverheadForTest()

    @Test
    fun `ring keeps only the newest eighty lines`() {
        repeat(100) { index -> RollingDiagnostics.record("ring", "line-$index") }

        val lines = RollingDiagnostics.dump().lines().takeLast(80)
        assertEquals(80, lines.size)
        assertTrue(lines.last().endsWith("line-99"))
        assertTrue(lines.first().endsWith("line-20"))
    }

    @Test
    fun `below threshold is recorded with the numbers used`() {
        val messages = conversation(count = 6) { "第${it}条：" + "内".repeat(20) }

        assertNull(createRollingContextPlan(messages, storedSummary = null, thresholdTokens = 150_000))

        val last = lastLine()
        assertTrue(last, last.contains("[plan]"))
        assertTrue(last, last.contains("skip:belowThreshold"))
        assertTrue(last, last.contains("threshold=150000"))
        assertTrue(last, last.contains("msgs=6"))
    }

    @Test
    fun `hysteresis skip is recorded when the compressible part is too thin`() {
        // 最后一条是 20 万 token 的用户消息：判定值远超阈值，但保留窗口只留它一条 →
        // 可压内容（前面几条小消息）不到阈值的十分之一，按滞后线跳过
        val big = "内".repeat(200_000)
        val messages = conversation(count = 4) { "第${it}条：" + "内".repeat(10) } +
            message(MessageRole.USER, big, 4)

        assertNull(createRollingContextPlan(messages, storedSummary = null, thresholdTokens = 150_000))

        val last = lastLine()
        assertTrue(last, last.contains("skip:hysteresis"))
        assertTrue(last, last.contains("need=15000"))
    }

    @Test
    fun `triggered plan is recorded with the keep budget and target summary`() {
        // 100 条 × 2004 token ≈ 200K，超过 150K 默认���值
        val messages = conversation(count = 100) { "第${it}条：" + "内".repeat(2_000) }

        val plan = createRollingContextPlan(messages, storedSummary = null, thresholdTokens = 150_000)

        assertTrue(plan != null)
        val last = lastLine()
        assertTrue(last, last.contains("PLAN TRIGGERED"))
        assertTrue(last, last.contains("threshold=150000"))
        // 150K 阈值：保留窗口预算封顶 75K，摘要目标 8000
        assertTrue(last, last.contains("keepBudget=75000"))
        assertTrue(last, last.contains("targetSummary=8000"))
    }

    @Test
    fun `dump never contains a null or blank record`() {
        RollingDiagnostics.record("probe", "")
        val last = lastLine()
        assertTrue(last, last.contains("[probe]"))
        assertFalse(last, last.contains("null"))
    }

    // ---- helpers ----

    private fun lastLine(): String = RollingDiagnostics.dump().lines().last { it.isNotBlank() }

    private fun conversation(count: Int, text: (Int) -> String): List<UIMessage> = List(count) { index ->
        val role = if (index % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT
        message(role, text(index), index)
    }

    private fun message(role: MessageRole, text: String, id: Int): UIMessage = UIMessage(
        id = Uuid.parse("00000000-0000-0000-0000-%012d".format(id)),
        role = role,
        parts = listOf(UIMessagePart.Text(text)),
    )
}
