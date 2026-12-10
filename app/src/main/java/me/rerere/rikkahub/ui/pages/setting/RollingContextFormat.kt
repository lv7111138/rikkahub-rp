package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.data.repository.RollingContextRepository
import me.rerere.rikkahub.data.repository.RollingSummaryRow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SUMMARY_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

private val WHITESPACE = Regex("\\s+")

/** 摘要管理页的一行（解码后的显示形态；坏 JSON / 空摘要的行会被丢掉，不会出现在列表里） */
data class RollingSummaryEntry(
    val id: String,
    val title: String,
    val content: String,
    val charCount: Int,
    val updatedAt: Long,
)

/**
 * 库里的一行 → 可显示的条目。
 *
 * 摘要列存的是 [me.rerere.rikkahub.data.ai.context.RollingContextSummary] 的 JSON：
 * 解码失败或内容为空（旧数据空串 / 产出为空）按「没有摘要」处理，返回 null 让页面跳过这一行。
 */
internal fun RollingSummaryRow.toEntry(): RollingSummaryEntry? {
    val summary = RollingContextRepository.decode(rollingSummary) ?: return null
    return RollingSummaryEntry(
        id = id,
        title = title.ifBlank { "(未命名会话)" },
        content = summary.content,
        charCount = summary.content.length,
        updatedAt = if (summary.updatedAtMillis > 0L) summary.updatedAtMillis else updateAt,
    )
}

/** 摘要字数（带千分位）：1234 → "1,234 字" */
internal fun formatSummaryCharCount(count: Int): String = String.format(Locale.ROOT, "%,d 字", count)

/** 摘要更新时间，按本地时区的 `yyyy-MM-dd HH:mm` 显示；没有时间戳（0）显示 `-` */
internal fun formatSummaryUpdatedAt(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (millis <= 0L) return "-"
    return SUMMARY_TIME_FORMATTER.format(Instant.ofEpochMilli(millis).atZone(zone))
}

/** 列表里的一行预览：换行/连续空白压成单个空格，超长按 [limit] 截断加省略号 */
internal fun summaryPreview(text: String, limit: Int = 60): String {
    val flat = text.replace(WHITESPACE, " ").trim()
    if (flat.length <= limit) return flat
    return flat.take(limit).trimEnd() + "…"
}

