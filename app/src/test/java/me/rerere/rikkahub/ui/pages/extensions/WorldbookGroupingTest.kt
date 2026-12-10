package me.rerere.rikkahub.ui.pages.extensions

import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 世界书条目的分组 / 排序 / 批量操作。
 *
 * 这些都对应界面上的真实操作：分组折叠列表、上移下移、整组启用禁用、整组删除、
 * 分组设置对话框里的"应用到 N 个条目"。
 */
class WorldbookGroupingTest {

    private fun entry(
        name: String,
        group: String = "",
        enabled: Boolean = true,
        keywords: List<String> = listOf(name),
    ) = PromptInjection.RegexInjection(
        id = Uuid.random(),
        name = name,
        group = group,
        enabled = enabled,
        keywords = keywords,
    )

    // ── 分组切分 ──

    @Test
    fun `分组按首次出现顺序且散条目单独列出`() {
        val a = entry("A", group = "角色")
        val b = entry("B")
        val c = entry("C", group = "地点")
        val d = entry("D", group = "角色")

        val grouped = groupWorldbookEntries(listOf(a, b, c, d))

        assertEquals(listOf("角色", "地点"), grouped.groups.map { it.name })
        assertEquals(listOf(a, d), grouped.groups[0].entries)
        assertEquals(listOf(c), grouped.groups[1].entries)
        assertEquals(listOf(b), grouped.ungrouped)
        assertEquals(4, grouped.totalCount)
        assertFalse(grouped.isEmpty)
    }

    @Test
    fun `组名首尾空格被忽略 空白组名算未分组`() {
        val a = entry("A", group = "  角色  ")
        val b = entry("B", group = " ")
        val c = entry("C", group = "角色")

        val grouped = groupWorldbookEntries(listOf(a, b, c))

        assertEquals(1, grouped.groups.size)
        assertEquals("角色", grouped.groups[0].name)
        assertEquals(listOf(a, c), grouped.groups[0].entries)
        assertEquals(listOf(b), grouped.ungrouped)
    }

    @Test
    fun `空书分组为空`() {
        val grouped = groupWorldbookEntries(emptyList())
        assertTrue(grouped.isEmpty)
        assertEquals(0, grouped.totalCount)
    }

    @Test
    fun `已有组名去重且保持顺序`() {
        val entries = listOf(
            entry("A", group = "角色"),
            entry("B", group = "地点"),
            entry("C", group = " 角色 "),
            entry("D"),
        )
        assertEquals(listOf("角色", "地点"), existingWorldbookGroupNames(entries))
    }

    // ── 单条增删改 ──

    @Test
    fun `按 id 替换不影响其他条目`() {
        val a = entry("A")
        val b = entry("B")
        val renamed = b.copy(name = "B2")

        val result = replaceWorldbookEntry(listOf(a, b), renamed)

        assertEquals(listOf(a, renamed), result)
        assertEquals(2, result.size)
    }

    @Test
    fun `替换不存在的 id 原样返回`() {
        val a = entry("A")
        val result = replaceWorldbookEntry(listOf(a), entry("X"))
        assertEquals(listOf(a), result)
    }

    @Test
    fun `upsert 存在则替换 不存在则追加`() {
        val a = entry("A")
        val b = entry("B")

        val appended = upsertWorldbookEntry(listOf(a), b)
        assertEquals(listOf(a, b), appended)

        val replaced = upsertWorldbookEntry(listOf(a, b), b.copy(name = "B2"))
        assertEquals(2, replaced.size)
        assertEquals("B2", replaced[1].name)
    }

    // ── 排序 ──

    @Test
    fun `整表移动条目`() {
        val a = entry("A")
        val b = entry("B")
        val c = entry("C")
        assertEquals(listOf(b, a, c), moveWorldbookEntry(listOf(a, b, c), 0, 1))
        assertEquals(listOf(b, c, a), moveWorldbookEntry(listOf(a, b, c), 0, 2))
    }

    @Test
    fun `整表移动越界原样返回`() {
        val entries = listOf(entry("A"), entry("B"))
        assertEquals(entries, moveWorldbookEntry(entries, -1, 0))
        assertEquals(entries, moveWorldbookEntry(entries, 0, 99))
        assertEquals(entries, moveWorldbookEntry(entries, 5, 0))
        assertEquals(entries, moveWorldbookEntry(entries, 0, 0))
    }

    @Test
    fun `组内移动跳过其他组的条目`() {
        // 交错顺序：角色A、地点X、角色B
        val a1 = entry("A1", group = "角色")
        val x = entry("X", group = "地点")
        val a2 = entry("A2", group = "角色")
        val entries = listOf(a1, x, a2)

        val down = moveWorldbookEntryWithinGroup(entries, a1.id, 1)
        assertEquals(listOf(a2, x, a1), down)

        val up = moveWorldbookEntryWithinGroup(entries, a2.id, -1)
        assertEquals(listOf(a2, x, a1), up)
    }

    @Test
    fun `组内移动到边界时不动且按钮置灰`() {
        val a1 = entry("A1", group = "角色")
        val a2 = entry("A2", group = "角色")
        val entries = listOf(a1, a2)

        assertFalse(canMoveWorldbookEntryWithinGroup(entries, a1.id, -1))
        assertTrue(canMoveWorldbookEntryWithinGroup(entries, a1.id, 1))
        assertTrue(canMoveWorldbookEntryWithinGroup(entries, a2.id, -1))
        assertFalse(canMoveWorldbookEntryWithinGroup(entries, a2.id, 1))

        assertEquals(entries, moveWorldbookEntryWithinGroup(entries, a1.id, -1))
        assertEquals(entries, moveWorldbookEntryWithinGroup(entries, a2.id, 1))
    }

    @Test
    fun `组内移动 只有一个成员的组不动`() {
        val solo = entry("S", group = "只有一个")
        val other = entry("O", group = "角色")
        val entries = listOf(solo, other)

        assertFalse(canMoveWorldbookEntryWithinGroup(entries, solo.id, 1))
        assertEquals(entries, moveWorldbookEntryWithinGroup(entries, solo.id, 1))
    }

    @Test
    fun `未分组条目彼此之间可以上下移`() {
        val u1 = entry("U1")
        val u2 = entry("U2")
        val entries = listOf(u1, u2)
        assertEquals(listOf(u2, u1), moveWorldbookEntryWithinGroup(entries, u1.id, 1))
    }

    // ── 批量操作 ──

    @Test
    fun `按 id 批量启用禁用`() {
        val a = entry("A")
        val b = entry("B")
        val entries = listOf(a, b)

        val disabled = setWorldbookEntryEnabled(entries, setOf(a.id), false)
        assertFalse(disabled[0].enabled)
        assertTrue(disabled[1].enabled)

        assertTrue(setWorldbookEntryEnabled(disabled, setOf(a.id), true)[0].enabled)
    }

    @Test
    fun `整组启用禁用只动本组`() {
        val a1 = entry("A1", group = "角色")
        val a2 = entry("A2", group = "角色")
        val other = entry("O", group = "地点")
        val entries = listOf(a1, a2, other)

        val disabled = setWorldbookGroupEnabled(entries, "角色", false)
        assertFalse(disabled[0].enabled)
        assertFalse(disabled[1].enabled)
        assertTrue(disabled[2].enabled)

        assertTrue(setWorldbookGroupEnabled(disabled, "角色", true).all { it.enabled })
    }

    @Test
    fun `整组删除只删本组`() {
        val a1 = entry("A1", group = "角色")
        val a2 = entry("A2", group = "角色")
        val other = entry("O", group = "地点")
        val ungrouped = entry("U")

        val result = removeWorldbookGroup(listOf(a1, a2, other, ungrouped), "角色")

        assertEquals(listOf(other, ungrouped), result)
    }

    // ── 分组设置（模板批量应用） ──

    @Test
    fun `模板应用到整组 保留 id 与触发词 只改共同字段`() {
        val a1 = entry("A1", group = "角色", keywords = listOf("剑士"))
        val a2 = entry("A2", group = "角色", keywords = listOf("法师"))
        val other = entry("O", group = "地点", keywords = listOf("森林"))
        val entries = listOf(a1, a2, other)

        val template = PromptInjection.RegexInjection(
            name = "模板名",
            priority = 77,
            injectDepth = 3,
            probability = 55,
            sticky = 2,
            group = "不该被用到的组名",
            automationId = "auto",
        )

        val result = applyWorldbookGroupTemplate(entries, "角色", "角色组", template)

        // 组内两条：共同字段来自模板，id / 触发词 / 名字保留
        assertEquals("角色组", result[0].group)
        assertEquals("角色组", result[1].group)
        assertEquals(a1.id, result[0].id)
        assertEquals(a2.id, result[1].id)
        assertEquals(listOf("剑士"), result[0].keywords)
        assertEquals(listOf("法师"), result[1].keywords)
        assertEquals("A1", result[0].name)
        assertEquals(77, result[0].priority)
        assertEquals(3, result[1].injectDepth)
        assertEquals(55, result[1].probability)
        assertEquals(2, result[0].sticky)
        assertEquals("auto", result[0].automationId)

        // 组外条目一点都不动
        assertEquals(other, result[2])
    }

    @Test
    fun `模板应用时把组名留空等于移出分组`() {
        val a1 = entry("A1", group = "角色")
        val entries = listOf(a1)

        val result = applyWorldbookGroupTemplate(
            entries = entries,
            sourceGroup = "角色",
            newGroupName = "   ",
            template = a1,
        )

        assertEquals("", result[0].group)
        assertTrue(groupWorldbookEntries(result).groups.isEmpty())
        assertEquals(1, groupWorldbookEntries(result).ungrouped.size)
    }

    @Test
    fun `模板应用后两组同名会按原顺序合并`() {
        val a = entry("A", group = "角色")
        val b = entry("B", group = "地点")
        val entries = listOf(a, b)

        val result = applyWorldbookGroupTemplate(entries, "地点", "角色", b)

        val grouped = groupWorldbookEntries(result)
        assertEquals(1, grouped.groups.size)
        assertEquals(listOf("A", "B"), grouped.groups[0].entries.map { it.name })
    }

    @Test
    fun `已有世界书即时持久化条目时保留未确认的书级元数据`() {
        val e1 = entry("旧条目")
        val e1Updated = e1.copy(name = "新条目", content = "修改后的正文")
        val stored = Lorebook(id = Uuid.random(), name = "原书名", description = "原描述", enabled = true, entries = listOf(e1))
        val other = Lorebook(id = Uuid.random(), name = "另一本书", entries = emptyList())

        val draft = stored.copy(name = "未确认的新书名", enabled = false, entries = listOf(e1Updated))
        val persisted = persistWorldbookEntries(listOf(stored, other), draft)

        assertEquals(2, persisted.size)
        assertEquals("原书名", persisted[0].name)
        assertEquals("原描述", persisted[0].description)
        assertTrue(persisted[0].enabled)
        assertEquals(listOf(e1Updated), persisted[0].entries)
        assertEquals(other, persisted[1])
    }

    @Test
    fun `新建世界书确认条目时直接落库且再次编辑不重复追加`() {
        val existing = Lorebook(id = Uuid.random(), name = "已有世界书")
        val e1 = entry("条目1")
        val newBook = Lorebook(id = Uuid.random(), name = "新建世界书", entries = listOf(e1))

        val afterFirst = persistWorldbookEntries(listOf(existing), newBook)
        assertEquals(2, afterFirst.size)
        assertEquals(newBook, afterFirst[1])

        val e2 = entry("条目2")
        val afterSecond = persistWorldbookEntries(afterFirst, newBook.copy(entries = listOf(e1, e2)))
        assertEquals(2, afterSecond.size)
        assertEquals(listOf(e1, e2), afterSecond[1].entries)
    }
}
