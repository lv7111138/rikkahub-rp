package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker
import me.rerere.rikkahub.data.model.conversationPreview
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.replaceLoneSurrogates
import me.rerere.rikkahub.utils.splitSqliteMergedSurrogates

private const val TAG = "Migration_42_43"

// 往前最多看几个节点找有文字的消息；再往前还找不到就留空，下次保存会话时会重新计算
private const val LOOKBACK_NODES = 8

/**
 * 本项目：合入上游 v35（`ConversationEntity.preview` 最后一条消息摘要列与回填逻辑）到 v43。
 *
 * 本分支 v35 已被拍列表（`beat_plan`）占用，因此将上游 34→35 变更移至 42→43：
 * 1. 幂等检查并补齐 `preview` 列（以及原版 RikkaHub 3.4.0 v35 直接升级时可能缺失的自定义列/表）。
 * 2. 仅对 `preview = ''` 的会话按 `(conversation_id, node_index)` 倒序回填摘要，避免覆盖已有摘要。
 */
val Migration_42_43 = object : Migration(42, 43) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 42 to 43 (conversation preview)")
        DatabaseMigrationTracker.onMigrationStart(42, 43)
        try {
            // 本项目：兼容原版 RikkaHub 3.4.0（DB v35）直接升级路径，幂等确保自定义列与表存在
            db.ensureRollingSummaryColumn()
            db.ensureMessageEmbeddingTable()
            db.ensureBeatPlanColumn()
            db.ensureBeatAdvisorHistoryColumn()

            if (!db.hasColumn("ConversationEntity", "preview")) {
                db.execSQL("ALTER TABLE `ConversationEntity` ADD COLUMN `preview` TEXT NOT NULL DEFAULT ''")
            }

            val ids = db.query("SELECT id FROM ConversationEntity WHERE preview = ''").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            var filled = 0
            ids.forEach { id ->
                val preview = runCatching { previewOf(db, id) }
                    .onFailure { Log.w(TAG, "migrate: skip conversation $id", it) }
                    .getOrNull()
                    .orEmpty()
                if (preview.isNotEmpty()) {
                    db.execSQL("UPDATE ConversationEntity SET preview = ? WHERE id = ?", arrayOf(preview, id))
                    filled++
                }
            }
            Log.i(TAG, "migrate: migrate from 42 to 43 success ($filled/${ids.size} previews)")
        } finally {
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }

    private fun previewOf(db: SupportSQLiteDatabase, conversationId: String): String {
        // 最新的节点在前，每个节点取当前选中的那条消息
        val messages = db.query(
            "SELECT messages, select_index FROM message_node WHERE conversation_id = ? " +
                "ORDER BY node_index DESC LIMIT $LOOKBACK_NODES",
            arrayOf(conversationId),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    decodeMessages(cursor.getString(0))?.getOrNull(cursor.getInt(1))?.let(::add)
                }
            }
        }
        return conversationPreview(messages.asSequence()).replaceLoneSurrogates()
    }

    private fun decodeMessages(json: String): List<UIMessage>? =
        runCatching { JsonInstant.decodeFromString<List<UIMessage>>(json) }.getOrNull()
            // 旧版本写入的落单代理字符可能吞掉了引号或反斜杠，还原后再试一次
            ?: runCatching { JsonInstant.decodeFromString<List<UIMessage>>(json.splitSqliteMergedSurrogates()) }
                .getOrNull()
}
