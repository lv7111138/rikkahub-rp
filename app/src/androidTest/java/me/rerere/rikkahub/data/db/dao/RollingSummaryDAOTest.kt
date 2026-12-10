package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 摘要管理页用的两条单列 SQL：列出 `rolling_summary != ''` 的会话、按 id 清空。
 *
 * 只动这一列：清空以后标题、时间、消息都还在（页面靠这个特性说「只清摘要，不动原文」）。
 */
@RunWith(AndroidJUnit4::class)
class RollingSummaryDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var dao: ConversationDAO

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).openHelperFactory(RequerySQLiteOpenHelperFactory()).build()
        dao = database.conversationDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun onlyConversationsWithASummaryAreListedNewestFirst() = runBlocking {
        dao.insert(conversation(id = "a", title = "有摘要", summary = SUMMARY_JSON, updateAt = 1_000L))
        dao.insert(conversation(id = "b", title = "没有摘要", summary = "", updateAt = 3_000L))
        dao.insert(conversation(id = "c", title = "老一点的有摘要", summary = SUMMARY_JSON, updateAt = 500L))

        val rows = dao.observeRollingSummaries().first()

        assertEquals(listOf("a", "c"), rows.map { it.id })
        assertEquals("有摘要", rows.first().title)
        assertEquals(1_000L, rows.first().updateAt)
        assertEquals(SUMMARY_JSON, rows.first().rollingSummary)
    }

    @Test
    fun clearingOneSummaryKeepsTheRestOfTheRow() = runBlocking {
        dao.insert(conversation(id = "a", title = "有摘要", summary = SUMMARY_JSON, updateAt = 1_000L))
        dao.insert(conversation(id = "b", title = "另一个", summary = SUMMARY_JSON, updateAt = 2_000L))

        dao.clearRollingSummary("a")

        assertEquals("", dao.getRollingSummary("a"))
        // 另一条不受影响
        assertEquals(SUMMARY_JSON, dao.getRollingSummary("b"))
        // 清空只动摘要列，剩下这一行还在（标题没变）
        val rows = dao.observeRollingSummaries().first()
        assertEquals(listOf("b"), rows.map { it.id })
        assertEquals("另一个", rows.first().title)
    }

    private fun conversation(id: String, title: String, summary: String, updateAt: Long) = ConversationEntity(
        id = id,
        assistantId = ASSISTANT_ID,
        title = title,
        nodes = "[]",
        createAt = 1L,
        updateAt = updateAt,
        chatSuggestions = "[]",
        isPinned = false,
        rollingSummary = summary,
    )

    private companion object {
        const val ASSISTANT_ID = "0950e2dc-9bd5-4801-afa3-aa887aa36b4e"
        const val SUMMARY_JSON = """{"content":"摘要正文","sourceMessageIds":["m1"],"updatedAtMillis":1,"compressionCount":1}"""
    }
}
