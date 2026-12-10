package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.AdvisorMessage
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdvisorTurnsTest {

    private fun user(t: String) = AdvisorMessage(role = "user", text = t)
    private fun advisor(t: String) = AdvisorMessage(role = "advisor", text = t)

    @Test
    fun emptyHistoryReturnsNull() {
        assertNull(lastAdvisorTurn(emptyList()))
    }

    @Test
    fun advisorOnlyHistoryHasNoQuestionToReplay() {
        assertNull(lastAdvisorTurn(listOf(advisor("你好"))))
    }

    @Test
    fun singleRoundExtractsEmptyPrefixAndQuestion() {
        val turn = lastAdvisorTurn(listOf(user("我想写雨夜重逢"), advisor("好，可以这样展开")))
        assertEquals(LastAdvisorTurn(emptyList(), "我想写雨夜重逢"), turn)
    }

    @Test
    fun multiRoundKeepsEarlierRoundsAndDropsTrailingReply() {
        val history = listOf(
            user("第一问"),
            advisor("第一答"),
            user("第二问，把冲突加重一点"),
            advisor("旧的第二答"),
        )
        val turn = lastAdvisorTurn(history)
        assertEquals(
            LastAdvisorTurn(
                before = listOf(user("第一问"), advisor("第一答")),
                question = "第二问，把冲突加重一点",
            ),
            turn,
        )
    }

    @Test
    fun trailingUserWithoutReplyStillSupported() {
        val history = listOf(
            user("第一问"),
            advisor("第一答"),
            user("还没回的那一问"),
        )
        val turn = lastAdvisorTurn(history)
        assertEquals(
            LastAdvisorTurn(
                before = listOf(user("第一问"), advisor("第一答")),
                question = "还没回的那一问",
            ),
            turn,
        )
    }

    @Test
    fun planRegenerationOnTrailingFailedUserMessageKeepsMessageAndReplays() {
        val history = listOf(user("第一问"), advisor("第一答"), user("刚报错的那句"))
        val plan = planAdvisorRegeneration(history, targetIndex = 2)!!

        assertEquals(history, plan.baseHistory)
        assertEquals(listOf(user("第一问"), advisor("第一答")), plan.requestHistory)
        assertEquals("刚报错的那句", plan.question)
        assertNull(plan.replaceAdvisorAt)

        val updated = applyAdvisorRegenerationResult(plan, "重试成功后的回复")
        assertEquals(4, updated.size)
        assertEquals("刚报错的那句", updated[2].text)
        assertEquals("重试成功后的回复", updated[3].text)
    }

    @Test
    fun planRegenerationOnEarlierUserMessageTruncatesLaterTurns() {
        val history = listOf(
            user("第一问"),
            advisor("第一答"),
            user("第二问"),
            advisor("第二答"),
        )
        val plan = planAdvisorRegeneration(history, targetIndex = 0)!!

        assertEquals(listOf(user("第一问")), plan.baseHistory)
        assertEquals(emptyList<AdvisorMessage>(), plan.requestHistory)
        assertEquals("第一问", plan.question)
        assertNull(plan.replaceAdvisorAt)

        val updated = applyAdvisorRegenerationResult(plan, "全新的第一答")
        assertEquals(listOf(user("第一问"), advisor("全新的第一答")), updated)
    }

    @Test
    fun planRegenerationOnAdvisorMessagePreservesVersionsAndAppendsBranch() {
        val history = listOf(
            user("第一问"),
            advisor("版本A"),
            user("第二问"),
            advisor("第二答"),
        )
        val plan = planAdvisorRegeneration(history, targetIndex = 1)!!

        // 重生成期间原列表保持完整，不丢失旧版本
        assertEquals(history, plan.baseHistory)
        assertEquals(emptyList<AdvisorMessage>(), plan.requestHistory)
        assertEquals("第一问", plan.question)
        assertEquals(1, plan.replaceAdvisorAt)

        val updated = applyAdvisorRegenerationResult(plan, "版本B")
        assertEquals(4, updated.size)
        assertEquals("版本B", updated[1].text)
        assertEquals(listOf("版本A", "版本B"), updated[1].allVersions())
        assertEquals(1, updated[1].activeVersionIndex())

        // 切回旧版本后 text 立即同步
        val switchedBack = selectAdvisorVersionAt(updated, index = 1, versionIndex = 0)
        assertEquals("版本A", switchedBack[1].text)
        assertEquals(0, switchedBack[1].activeVersionIndex())
    }

    @Test
    fun editAdvisorMessageUpdatesActiveVersionOnly() {
        val multiVersion = advisor("版本A").appendVersion("版本B")
        val history = listOf(user("问"), multiVersion)

        val edited = editAdvisorMessageAt(history, index = 1, newText = "  版本B（已改）  ")!!
        assertEquals("版本B（已改）", edited[1].text)
        assertEquals(listOf("版本A", "版本B（已改）"), edited[1].allVersions())

        assertNull(editAdvisorMessageAt(history, index = 1, newText = "   "))
    }

    @Test
    fun deleteAdvisorMessageRemovesOnlyTarget() {
        val history = listOf(user("一"), advisor("二"), user("三"))
        val after = deleteAdvisorMessageAt(history, 1)
        assertEquals(listOf(user("一"), user("三")), after)
    }

    @Test
    fun legacyAdvisorMessageJsonDeserializesWithoutVersionFields() {
        val legacyJson = """[{"role":"user","text":"旧问题"},{"role":"advisor","text":"旧回复"}]"""
        val parsed = JsonInstant.decodeFromString<List<AdvisorMessage>>(legacyJson)
        assertEquals(2, parsed.size)
        assertEquals("旧回复", parsed[1].text)
        assertEquals(listOf("旧回复"), parsed[1].allVersions())
        assertEquals(0, parsed[1].activeVersionIndex())
    }
}
