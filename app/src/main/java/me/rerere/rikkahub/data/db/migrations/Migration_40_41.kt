package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_40_41"

/**
 * 本项目：合入上游 v33（message_node 复合索引）与 v34（workspaces.storage_mounts）到 v41。
 *
 * 本分支 v33/v34 已被滚动压缩与向量召回占用，因此将上游这两项变更合并到 40 → 41，
 * 幂等检查列与索引，确保老版本与新安装都能平滑升级。
 */
val Migration_40_41 = object : Migration(40, 41) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 40 to 41 (message_node index + workspaces.storage_mounts)")
        DatabaseMigrationTracker.onMigrationStart(40, 41)
        try {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_message_node_conversation_id_node_index` " +
                    "ON `message_node` (`conversation_id`, `node_index`)"
            )
            db.execSQL("DROP INDEX IF EXISTS `index_message_node_conversation_id`")

            if (!db.hasColumn("workspaces", "storage_mounts")) {
                db.execSQL(
                    "ALTER TABLE `workspaces` ADD COLUMN `storage_mounts` TEXT NOT NULL DEFAULT '[]'"
                )
            }
            Log.i(TAG, "migrate: migrate from 40 to 41 success")
        } finally {
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}
