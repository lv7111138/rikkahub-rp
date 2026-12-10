package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_32_33"

/**
 * 新增 `conversationentity.rolling_summary`：按对话的滚动压缩摘要（JSON，见 `RollingContextSummary`）。
 *
 * 只做新增列，不改上游既有列。旧数据默认空串 = 没有摘要，读取侧按「无摘要」处理，
 * 因此升级后的第一次请求和启动路径都不会因为这一列出问题。
 */
val Migration_32_33 = object : Migration(32, 33) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 32 to 33 (rolling context summary)")
        DatabaseMigrationTracker.onMigrationStart(32, 33)
        db.beginTransaction()
        try {
            db.ensureRollingSummaryColumn()
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 32 to 33 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

/** 与 `ConversationEntity.rollingSummary` 的 `defaultValue = ""` 对齐（schema 33 里是 `TEXT NOT NULL DEFAULT ''`） */
internal const val ADD_ROLLING_SUMMARY_COLUMN =
    "ALTER TABLE `ConversationEntity` ADD COLUMN `rolling_summary` TEXT NOT NULL DEFAULT ''"
