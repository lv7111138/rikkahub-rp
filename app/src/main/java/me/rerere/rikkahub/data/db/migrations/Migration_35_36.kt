package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_35_36"

/**
 * 新增 `conversationentity.beat_advisor_history`：参谋会话历史
 * （`List<AdvisorMessage>` 的 JSON，见 `data/model/BeatPlan.kt`）。
 *
 * 单独一列、单独一个迁移：参谋历史与拍列表生命周期不同（清历史不该动拍列表），
 * 拆开也让每个迁移只做一件事，对账更简单。
 */
val Migration_35_36 = object : Migration(35, 36) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 35 to 36 (beat advisor history)")
        DatabaseMigrationTracker.onMigrationStart(35, 36)
        db.beginTransaction()
        try {
            db.ensureRollingSummaryColumn()
            db.ensureMessageEmbeddingTable()
            db.ensureBeatPlanColumn()
            db.ensureBeatAdvisorHistoryColumn()
            db.setTransactionSuccessful()
            Log.i(TAG, "migrate: migrate from 35 to 36 success")
        } finally {
            db.endTransaction()
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

/** 与 `ConversationEntity.beatAdvisorHistory` 的 `defaultValue = ""` 对齐（schema 36 里是 `TEXT NOT NULL DEFAULT ''`） */
internal const val ADD_BEAT_ADVISOR_HISTORY_COLUMN =
    "ALTER TABLE `ConversationEntity` ADD COLUMN `beat_advisor_history` TEXT NOT NULL DEFAULT ''"
