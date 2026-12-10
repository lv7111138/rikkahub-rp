package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_34_35"

/**
 * 新增 `conversationentity.beat_plan`：拍列表（`BeatPlan` 的 JSON，见 `data/model/BeatPlan.kt`）。
 *
 * 只做新增列，不改上游既有列。旧数据默认空串 = 没有计划，
 * 读取侧按「没有计划」处理，注入侧因此不会给老对话塞任何指令。
 */
val Migration_34_35 = object : Migration(34, 35) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 34 to 35 (beat plan)")
        DatabaseMigrationTracker.onMigrationStart(34, 35)
        db.beginTransaction()
        try {
            // 本项目：兼容原版 RikkaHub 3.3.0（DB v34，跳过了本分支 32→33 与 33→34）
            db.ensureRollingSummaryColumn()
            db.ensureMessageEmbeddingTable()
            db.ensureBeatPlanColumn()
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 34 to 35 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

/** 与 `ConversationEntity.beatPlan` 的 `defaultValue = ""` 对齐（schema 35 里是 `TEXT NOT NULL DEFAULT ''`） */
internal const val ADD_BEAT_PLAN_COLUMN =
    "ALTER TABLE `ConversationEntity` ADD COLUMN `beat_plan` TEXT NOT NULL DEFAULT ''"
