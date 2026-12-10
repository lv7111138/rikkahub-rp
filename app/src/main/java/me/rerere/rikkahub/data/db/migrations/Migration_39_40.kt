package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_39_40"

/**
 * `beat_plan_store` 加两列：`story_history` / `forge_history`（见 `BeatPlanStoreEntity`）。
 *
 * 起因：剧情助手与工坊都是多轮对话，但历史只存在 ViewModel 内存里——关掉弹层、
 * 或者中途去干别的再回来，对话就没了。参谋那份之前已经落库（v39），这两份照做。
 *
 * 只加列不改表：老行读出来是空串，等于「没有记录」，不会影响已有的拍列表与参谋历史。
 */
val Migration_39_40 = object : Migration(39, 40) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 39 to 40 (story/forge history)")
        DatabaseMigrationTracker.onMigrationStart(39, 40)
        db.beginTransaction()
        try {
            if (!db.hasColumn("beat_plan_store", "story_history")) {
                db.execSQL(ADD_STORY_HISTORY)
            }
            if (!db.hasColumn("beat_plan_store", "forge_history")) {
                db.execSQL(ADD_FORGE_HISTORY)
            }
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 39 to 40 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

internal const val ADD_STORY_HISTORY =
    "ALTER TABLE `beat_plan_store` ADD COLUMN `story_history` TEXT NOT NULL DEFAULT ''"

internal const val ADD_FORGE_HISTORY =
    "ALTER TABLE `beat_plan_store` ADD COLUMN `forge_history` TEXT NOT NULL DEFAULT ''"
