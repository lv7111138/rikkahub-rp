package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryOutlineTest {

    private fun outline(vararg titles: String, currentIndex: Int = 0, coreHook: String = "核心梗") =
        StoryOutline(
            coreHook = coreHook,
            items = titles.mapIndexed { idx, title ->
                OutlinePlot(
                    id = "p${idx + 1}",
                    title = title,
                    conflict = "$title 的矛盾",
                    goal = "$title 的收获",
                )
            },
            currentIndex = currentIndex,
        )

    @Test
    fun `items before active index are DONE, active is ACTIVE, after are PLANNED`() {
        val o = outline("一", "二", "三", "四", currentIndex = 2)
        assertEquals(2, o.activeIndex)
        assertEquals(2, o.completedCount)
        assertEquals("三", o.current?.title)
        assertEquals(OutlinePlotStatus.DONE, o.statusOf(0))
        assertEquals(OutlinePlotStatus.DONE, o.statusOf(1))
        assertEquals(OutlinePlotStatus.ACTIVE, o.statusOf(2))
        assertEquals(OutlinePlotStatus.PLANNED, o.statusOf(3))
        assertEquals("第 3 / 4 情节", o.progressLabel)
    }

    @Test
    fun `selectCurrent and advanceToNext move the active pointer cleanly`() {
        val o = outline("一", "二", "三", currentIndex = 0)
        assertTrue(o.hasNext)

        val step1 = o.advanceToNext()
        assertEquals(1, step1.activeIndex)
        assertEquals(OutlinePlotStatus.DONE, step1.statusOf(0))
        assertEquals(OutlinePlotStatus.ACTIVE, step1.statusOf(1))

        val step2 = step1.advanceToNext()
        assertEquals(2, step2.activeIndex)
        assertFalse(step2.hasNext)
        // 末条再调 advanceToNext 保持原地，不越界
        assertEquals(2, step2.advanceToNext().activeIndex)

        // 手动回跳到第 1 条
        val back = step2.selectCurrent(0)
        assertEquals(0, back.activeIndex)
        assertEquals(OutlinePlotStatus.ACTIVE, back.statusOf(0))
        assertEquals(OutlinePlotStatus.PLANNED, back.statusOf(1))
    }

    @Test
    fun `moveItem reorders items while keeping currentIndex as progress boundary`() {
        val o = outline("一", "二", "三", "四", currentIndex = 1)
        // 未写区内调序（三、四互换）：进行中仍为「二」
        val swappedPlanned = o.moveItem(3, 2)
        assertEquals(listOf("一", "二", "四", "三"), swappedPlanned.items.map { it.title })
        assertEquals(1, swappedPlanned.activeIndex)
        assertEquals("二", swappedPlanned.current?.title)

        // 把未写情节拖到进行中位置（索引 1）：它立即顶替成为新的进行中情节
        val pulledIn = o.moveItem(3, 1)
        assertEquals(listOf("一", "四", "二", "三"), pulledIn.items.map { it.title })
        assertEquals(1, pulledIn.activeIndex)
        assertEquals("四", pulledIn.current?.title)
    }

    @Test
    fun `addItem updateItem and removeItem keep ids and cursor consistent`() {
        val empty = StoryOutline(coreHook = "靠听见物品心声捡漏")
        assertNull(empty.current)
        assertFalse(empty.isEmpty)

        val added = empty.addItem(OutlinePlot(id = "a", title = "旧货市场", conflict = "被摊主做局", goal = "拿到残玉"))
            .addItem(OutlinePlot(id = "b", title = "鉴宝大会", conflict = "世家打压", goal = "一战成名"))
            .selectCurrent(1)

        val updated = added.updateItem(1, "鉴宝风云", "世家联手封杀", "拿下首席鉴宝师名额")
        assertEquals("b", updated.items[1].id)
        assertEquals("鉴宝风云", updated.items[1].title)

        // 删除进行中前面的已完成项：游标左移一位，仍指向「鉴宝风云」
        val removedDone = updated.removeItem(0)
        assertEquals(1, removedDone.items.size)
        assertEquals(0, removedDone.activeIndex)
        assertEquals("鉴宝风云", removedDone.current?.title)
    }

    @Test
    fun `story outline round trips through json`() {
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val original = outline("初露锋芒", "反客为主", currentIndex = 1, coreHook = "全城只有主角能看见隐藏词条")
        val decoded = json.decodeFromString<StoryOutline>(json.encodeToString(original))
        assertEquals(original, decoded)
    }
}
