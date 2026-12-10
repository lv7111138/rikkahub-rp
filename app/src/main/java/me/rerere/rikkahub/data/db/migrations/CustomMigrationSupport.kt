package me.rerere.rikkahub.data.db.migrations

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 本项目：自定义迁移的幂等与原版 RikkaHub 兼容工具。
 *
 * 背景：本分支在合并上游 RikkaHub 3.3.0（DB v33/v34）前已将 v33/v34 分别用于
 * `ConversationEntity.rolling_summary` 与 `message_embedding` 表，并将上游 v33/v34 变更
 * 合入 `Migration_40_41`。当用户导入原版 RikkaHub 3.3.0 导出的备份（或从原版覆盖升级）时，
 * Room 读到的 `user_version` 为 33 或 34，会跳过本分支的 32→33（与 33→34）。
 *
 * 因此 33→34 / 34→35 / 35→36 在执行自身变更前，会幂等补齐被跳过的自定义列与表；
 * 40→41 本身已幂等处理上游索引与 `workspaces.storage_mounts`，从而使原版 ≤3.2.0、3.3.0（v33/v34）
 * 以及本分支各历史版本都能平滑迁移到最新版并通过 Room Schema 校验。
 */
internal fun SupportSQLiteDatabase.hasColumn(table: String, column: String): Boolean {
    query("PRAGMA table_info(`$table`)").use { cursor ->
        val nameIdx = cursor.getColumnIndex("name")
        while (cursor.moveToNext()) {
            if (nameIdx >= 0 && cursor.getString(nameIdx).equals(column, ignoreCase = true)) {
                return true
            }
        }
    }
    return false
}

internal fun SupportSQLiteDatabase.ensureRollingSummaryColumn() {
    if (!hasColumn("ConversationEntity", "rolling_summary")) {
        execSQL(ADD_ROLLING_SUMMARY_COLUMN)
    }
}

internal fun SupportSQLiteDatabase.ensureMessageEmbeddingTable() {
    execSQL(CREATE_MESSAGE_EMBEDDING_TABLE)
    execSQL(CREATE_MESSAGE_EMBEDDING_INDEX)
}

internal fun SupportSQLiteDatabase.ensureBeatPlanColumn() {
    if (!hasColumn("ConversationEntity", "beat_plan")) {
        execSQL(ADD_BEAT_PLAN_COLUMN)
    }
}

internal fun SupportSQLiteDatabase.ensureBeatAdvisorHistoryColumn() {
    if (!hasColumn("ConversationEntity", "beat_advisor_history")) {
        execSQL(ADD_BEAT_ADVISOR_HISTORY_COLUMN)
    }
}
