package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_37_38"

/**
 * 新增 `history_fragment` 表：滚动压缩原文碎片（见 `HistoryFragmentEntity`）。
 *
 * 只做新增表 + 索引，不动上游既有表。外键跟着会话级联删除，删对话不会留下孤儿碎片。
 * 表结构必须和 schema 38 里 Room 生成的 createSql 逐字一致（建表 SQL 见
 * [CREATE_HISTORY_FRAGMENT_TABLE]，`Migration_37_38_Test` 逐字对账）。
 *
 * **`message_embedding` 保留不删**：那是上一版（消息级、单一余弦 top-k）的召回表。
 * 新实现改用碎片级 `history_fragment`，旧表从此只读不写、也没有任何代码查询它；
 * 但它是 v34~v37 用户盘上已有的数据表，删表在迁移里不可逆——真要清理得等用户
 * 明确同意后再单独做一次迁移。这里只保留（Room 的 entity 声明仍在，
 * 老库升级不会被当成意外表，新装库也会照旧建出来）。
 */
val Migration_37_38 = object : Migration(37, 38) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 37 to 38 (history fragments)")
        DatabaseMigrationTracker.onMigrationStart(37, 38)
        db.beginTransaction()
        try {
            db.execSQL(CREATE_HISTORY_FRAGMENT_TABLE)
            db.execSQL(CREATE_HISTORY_FRAGMENT_CONVERSATION_INDEX)
            db.execSQL(CREATE_HISTORY_FRAGMENT_MESSAGE_INDEX)
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 37 to 38 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

internal const val CREATE_HISTORY_FRAGMENT_TABLE =
    "CREATE TABLE IF NOT EXISTS `history_fragment` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`conversation_id` TEXT NOT NULL, " +
        "`message_id` TEXT NOT NULL, " +
        "`seq` INTEGER NOT NULL, " +
        "`content` TEXT NOT NULL, " +
        "`embedding` BLOB, " +
        "`embedding_model_id` TEXT, " +
        "`embedding_dimension` INTEGER, " +
        "`created_at` INTEGER NOT NULL DEFAULT 0, " +
        "FOREIGN KEY(`conversation_id`) REFERENCES `ConversationEntity`(`id`) " +
        "ON UPDATE NO ACTION ON DELETE CASCADE )"

internal const val CREATE_HISTORY_FRAGMENT_CONVERSATION_INDEX =
    "CREATE INDEX IF NOT EXISTS `index_history_fragment_conversation_id` " +
        "ON `history_fragment` (`conversation_id`)"

internal const val CREATE_HISTORY_FRAGMENT_MESSAGE_INDEX =
    "CREATE INDEX IF NOT EXISTS `index_history_fragment_conversation_id_message_id` " +
        "ON `history_fragment` (`conversation_id`, `message_id`)"
