package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_43_44"

/**
 * 本项目：合入上游 v36（`workspaces` 表新增云沙箱列 `sandbox_config` / `sandbox_id`）到 v44。
 *
 * 本分支 v36 已被参谋会话历史（`beat_advisor_history`）占用，因此将上游 35→36 变更移至 43→44，
 * 幂等检查列存在性，兼容老自定义版本与原版 RikkaHub 3.5.0（DB v36）直接升级。
 */
val Migration_43_44 = object : Migration(43, 44) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 43 to 44 (workspaces sandbox columns)")
        DatabaseMigrationTracker.onMigrationStart(43, 44)
        try {
            if (!db.hasColumn("workspaces", "sandbox_config")) {
                db.execSQL("ALTER TABLE `workspaces` ADD COLUMN `sandbox_config` TEXT")
            }
            if (!db.hasColumn("workspaces", "sandbox_id")) {
                db.execSQL("ALTER TABLE `workspaces` ADD COLUMN `sandbox_id` TEXT")
            }
            Log.i(TAG, "migrate: migrate from 43 to 44 success")
        } finally {
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}
