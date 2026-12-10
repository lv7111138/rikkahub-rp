package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_38_39"

/**
 * 新增 `beat_plan_store` 表：拍列表与参谋历史的独立存储（见 `BeatPlanStoreEntity`）。
 *
 * 起因：这两份数据原先写在 `conversationentity.beat_plan` / `beat_advisor_history` 两个列上，
 * 用 `UPDATE ... WHERE id = ?` 写。会话行还没插入时那条 UPDATE 影响 0 行，
 * 数据只留在内存里——切走助手再切回、或重启应用就丢了。
 *
 * 迁移时把老列里的内容搬进新表，老用户的拍列表与参谋记录不会因为升级而消失；
 * 老列保留（不再写入），避免降级安装时丢数据。
 */
val Migration_38_39 = object : Migration(38, 39) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 38 to 39 (beat plan store)")
        DatabaseMigrationTracker.onMigrationStart(38, 39)
        db.beginTransaction()
        try {
            db.execSQL(CREATE_BEAT_PLAN_STORE_TABLE)
            db.execSQL(COPY_OLD_BEAT_PLAN)
            db.execSQL(COPY_OLD_ADVISOR_HISTORY)
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 38 to 39 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

internal const val CREATE_BEAT_PLAN_STORE_TABLE =
    "CREATE TABLE IF NOT EXISTS `beat_plan_store` (" +
        "`conversation_id` TEXT NOT NULL, " +
        "`plan` TEXT NOT NULL DEFAULT '', " +
        "`advisor_history` TEXT NOT NULL DEFAULT '', " +
        "`updated_at` INTEGER NOT NULL DEFAULT 0, " +
        "PRIMARY KEY(`conversation_id`))"

/** 旧列里有内容的会话搬进新表（空串的跳过，新表里没有行就等于"没有计划"）。 */
internal const val COPY_OLD_BEAT_PLAN =
    "INSERT OR REPLACE INTO `beat_plan_store` (`conversation_id`, `plan`, `advisor_history`, `updated_at`) " +
        "SELECT `id`, `beat_plan`, '', 0 FROM `conversationentity` " +
        "WHERE `beat_plan` IS NOT NULL AND `beat_plan` != ''"

internal const val COPY_OLD_ADVISOR_HISTORY =
    "UPDATE `beat_plan_store` SET `advisor_history` = (" +
        "SELECT `beat_advisor_history` FROM `conversationentity` " +
        "WHERE `conversationentity`.`id` = `beat_plan_store`.`conversation_id`) " +
        "WHERE EXISTS (" +
        "SELECT 1 FROM `conversationentity` " +
        "WHERE `conversationentity`.`id` = `beat_plan_store`.`conversation_id` " +
        "AND `beat_advisor_history` IS NOT NULL AND `beat_advisor_history` != '')"
