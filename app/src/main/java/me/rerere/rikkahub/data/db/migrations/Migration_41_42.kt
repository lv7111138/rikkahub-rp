package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_41_42"

/**
 * 本项目：`beat_plan_store` 加两列：`outline` / `outline_history`（见 `BeatPlanStoreEntity`）。
 *
 * 用于独立持久化故事大纲（核心梗 + 有序情节列表 + 当前进行中游标）与大纲参谋的多轮对话历史，
 * 不改动任何上游数据表；老行读出来是空串，等价于「尚无大纲 / 尚无大纲参谋记录」。
 */
val Migration_41_42 = object : Migration(41, 42) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 41 to 42 (story outline + outline advisor history)")
        DatabaseMigrationTracker.onMigrationStart(41, 42)
        db.beginTransaction()
        try {
            if (!db.hasColumn("beat_plan_store", "outline")) {
                db.execSQL(ADD_OUTLINE)
            }
            if (!db.hasColumn("beat_plan_store", "outline_history")) {
                db.execSQL(ADD_OUTLINE_HISTORY)
            }
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 41 to 42 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

internal const val ADD_OUTLINE =
    "ALTER TABLE `beat_plan_store` ADD COLUMN `outline` TEXT NOT NULL DEFAULT ''"

internal const val ADD_OUTLINE_HISTORY =
    "ALTER TABLE `beat_plan_store` ADD COLUMN `outline_history` TEXT NOT NULL DEFAULT ''"
