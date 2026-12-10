package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_33_34"

/**
 * 新增 `message_embedding` 表：向量召回的原文分块（见 `MessageEmbeddingEntity`）。
 *
 * 只做新增表 + 索引，不动上游既有表。外键跟着会话级联删除，删对话不会留下孤儿向量。
 * 表结构必须和 schema 34 里 Room 生成的 createSql 逐字一致（建表 SQL 见 [CREATE_MESSAGE_EMBEDDING_TABLE]）。
 */
val Migration_33_34 = object : Migration(33, 34) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 33 to 34 (message embeddings)")
        DatabaseMigrationTracker.onMigrationStart(33, 34)
        db.beginTransaction()
        try {
            // 本项目：兼容原版 RikkaHub v33（跳过了本分支 32→33），幂等补齐 rolling_summary
            db.ensureRollingSummaryColumn()
            db.ensureMessageEmbeddingTable()
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 33 to 34 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

internal const val CREATE_MESSAGE_EMBEDDING_TABLE =
    "CREATE TABLE IF NOT EXISTS `message_embedding` (" +
        "`conversation_id` TEXT NOT NULL, " +
        "`message_id` TEXT NOT NULL, " +
        "`chunk_index` INTEGER NOT NULL, " +
        "`content` TEXT NOT NULL, " +
        "`embedding` TEXT NOT NULL, " +
        "`embedding_model` TEXT NOT NULL, " +
        "`created_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`conversation_id`, `message_id`, `chunk_index`), " +
        "FOREIGN KEY(`conversation_id`) REFERENCES `ConversationEntity`(`id`) " +
        "ON UPDATE NO ACTION ON DELETE CASCADE )"

internal const val CREATE_MESSAGE_EMBEDDING_INDEX =
    "CREATE INDEX IF NOT EXISTS `index_message_embedding_conversation_id` " +
        "ON `message_embedding` (`conversation_id`)"
