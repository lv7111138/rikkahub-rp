package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_36_37"

/**
 * 新增 `drama_scene` 表：小剧场留档（见 `DramaSceneEntity`）。
 *
 * 只做新增表 + 索引，不动上游既有表。表结构必须和 schema 37 里 Room 生成的
 * createSql 逐字一致（建表 SQL 见 [CREATE_DRAMA_SCENE_TABLE]）。
 */
val Migration_36_37 = object : Migration(36, 37) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 36 to 37 (drama scene)")
        DatabaseMigrationTracker.onMigrationStart(36, 37)
        db.beginTransaction()
        try {
            db.execSQL(CREATE_DRAMA_SCENE_TABLE)
            db.execSQL(CREATE_DRAMA_SCENE_CONVERSATION_INDEX)
            db.execSQL(CREATE_DRAMA_SCENE_CREATED_AT_INDEX)
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 36 to 37 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

internal const val CREATE_DRAMA_SCENE_TABLE =
    "CREATE TABLE IF NOT EXISTS `drama_scene` (" +
        "`id` TEXT NOT NULL, " +
        "`conversation_id` TEXT NOT NULL, " +
        "`type` TEXT NOT NULL, " +
        "`title` TEXT NOT NULL, " +
        "`payload` TEXT NOT NULL, " +
        "`created_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`))"

internal const val CREATE_DRAMA_SCENE_CONVERSATION_INDEX =
    "CREATE INDEX IF NOT EXISTS `index_drama_scene_conversation_id` " +
        "ON `drama_scene` (`conversation_id`)"

internal const val CREATE_DRAMA_SCENE_CREATED_AT_INDEX =
    "CREATE INDEX IF NOT EXISTS `index_drama_scene_created_at` " +
        "ON `drama_scene` (`created_at`)"
