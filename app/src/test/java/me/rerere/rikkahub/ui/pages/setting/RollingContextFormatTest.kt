package me.rerere.rikkahub.ui.pages.setting

import java.time.Instant
import java.time.ZoneId
import me.rerere.rikkahub.data.ai.context.RollingContextSummary
import me.rerere.rikkahub.data.repository.RollingSummaryRow
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 滚动摘要管理页的纯逻辑测试：库里的 JSON → 列表条目、字数额、时间、预览、阈值文案。
 * DAO 的两条 SQL 由 androidTest 里的 Room in-memory 测试覆盖（RollingSummaryDAOTest）。
 */
class RollingContextFormatTest {
    @Test
    fun `token budget keeps the K suffix`() {
        assertEquals("4K", formatTokenBudget(4_000))
        assertEquals("32K", formatTokenBudget(32_000))
        // 上限现在是 512K：不能显示成一长串数字
        assertEquals("512K", formatTokenBudget(512_000))
        assertEquals("14.5K", formatTokenBudget(14_500))
        assertEquals("999", formatTokenBudget(999))
    }

    @Test
    fun `summary char count is grouped`() {
        assertEquals("1,234 字", formatSummaryCharCount(1_234))
        assertEquals("0 字", formatSummaryCharCount(0))
    }

    @Test
    fun `updated time is formatted in the given zone`() {
        val millis = Instant.parse("2026-11-13T08:11:00Z").toEpochMilli()

        assertEquals("2026-11-13 08:11", formatSummaryUpdatedAt(millis, ZoneId.of("UTC")))
        assertEquals("-", formatSummaryUpdatedAt(0L, ZoneId.of("UTC")))
    }

    @Test
    fun `preview flattens whitespace and truncates`() {
        assertEquals("第一段 第二段", summaryPreview(" 第一段\n\n第二段 "))
        assertEquals("abcdef…", summaryPreview("abcdefghij", limit = 6))
    }

    @Test
    fun `rows decode into list entries`() {
        val row = row(content = "摘要正文", updatedAtMillis = 1_700_000_000_000L)

        val entry = requireNotNull(row.toEntry())

        assertEquals("c1", entry.id)
        assertEquals("会话一", entry.title)
        assertEquals("摘要正文", entry.content)
        assertEquals(4, entry.charCount)
        // 摘要自己的更新时间优先
        assertEquals(1_700_000_000_000L, entry.updatedAt)
    }

    @Test
    fun `entry falls back to the conversation timestamp without a summary time`() {
        val entry = row(content = "正文", updatedAtMillis = 0L).toEntry()

        assertEquals(row(content = "正文", updatedAtMillis = 0L).updateAt, entry?.updatedAt)
    }

    @Test
    fun `blank title is shown as unnamed`() {
        val entry = row(content = "正文", title = " ").toEntry()

        assertEquals("(未命名会话)", entry?.title)
    }

    @Test
    fun `broken or empty summaries are skipped`() {
        assertNull(row(raw = "{not json").toEntry())
        assertNull(row(raw = "").toEntry())
        // 解码成功但内容为空（旧数据 / 产出为空）也当成没有摘要
        assertNull(row(content = "  ").toEntry())
    }
}

private fun row(
    content: String = "摘要正文",
    title: String = "会话一",
    raw: String? = null,
    updatedAtMillis: Long = 0L,
) = RollingSummaryRow(
    id = "c1",
    title = title,
    rollingSummary = raw ?: summaryJson(content = content, updatedAtMillis = updatedAtMillis),
    updateAt = 1_699_000_000_000L,
)

private fun summaryJson(content: String, updatedAtMillis: Long): String =
    JsonInstant.encodeToString(
        RollingContextSummary(
            content = content,
            sourceMessageIds = listOf("m1", "m2"),
            updatedAtMillis = updatedAtMillis,
            compressionCount = 1,
        )
    )
