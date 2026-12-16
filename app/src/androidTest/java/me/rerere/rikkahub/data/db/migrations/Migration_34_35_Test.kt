package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration_34_35_Test {
    // 本项目：上游 v34→v35（ConversationEntity.preview）已改至 Migration_42_43（v35 已被本分支 beat_plan 占用），
    // 为不删除上游测试文件，保留此文件名并改为校验 42→43 迁移与 preview 回填。
    private val testDb = "migration-42-43-test"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun fillsPreviewOfExistingConversations() {
        helper.createDatabase(testDb, 42).apply {
            listOf("normal", "broken", "empty").forEach { id ->
                execSQL(
                    "INSERT INTO ConversationEntity (id, assistant_id, title, nodes, create_at, update_at) " +
                        "VALUES (?, 'assistant', 'Test', '[]', 1000, 1000)",
                    arrayOf<Any?>(id),
                )
            }
            fun node(conversationId: String, index: Int, messages: String, selectIndex: Int = 0) = execSQL(
                "INSERT INTO message_node (id, conversation_id, node_index, messages, select_index) " +
                    "VALUES (?, ?, ?, ?, ?)",
                arrayOf<Any?>("$conversationId-$index", conversationId, index, messages, selectIndex),
            )
            // 最后一个节点有两个分支，选中的是第二个
            node("normal", 0, JsonInstant.encodeToString(listOf(UIMessage.user("你好"))))
            node(
                "normal",
                1,
                JsonInstant.encodeToString(listOf(UIMessage.assistant("旧回复"), UIMessage.assistant("**新**回复"))),
                selectIndex = 1,
            )
            // 最后一个节点解析不了时往前找，迁移本身不能失败
            node("broken", 0, JsonInstant.encodeToString(listOf(UIMessage.user("还能读到的消息"))))
            node("broken", 1, "[{not json")
            close()
        }

        // 同时校验迁移后的表结构与 43 的 schema 一致
        val db = helper.runMigrationsAndValidate(testDb, 43, true, Migration_42_43)
        val previews = db.query("SELECT id, preview FROM ConversationEntity").use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1)) }
        }
        assertEquals(mapOf("normal" to "新回复", "broken" to "还能读到的消息", "empty" to ""), previews)
        db.close()
    }
}
