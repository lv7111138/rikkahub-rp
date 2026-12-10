package me.rerere.rikkahub.ui.pages.extensions

import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.SelectiveLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 条目编辑器「模型 ↔ 表单」映射：酒馆 30+ 字段往返不丢。
 *
 * 这些字段全部来自 `PromptInjection.RegexInjection`（目标 `data/model/Assistant.kt:214-261`），
 * 界面只负责画控件，能不能存回来全靠 [WorldbookEntryForm] 的映射表。
 */
class WorldbookEntryFormTest {

    /** 每个字段都取一个与默认值不同的值，往返后应当逐字段相等。 */
    private fun fullEntry(): PromptInjection.RegexInjection = PromptInjection.RegexInjection(
        id = Uuid.random(),
        name = "艾莉丝·设定",
        enabled = false,
        priority = 37,
        position = InjectionPosition.EM_BOTTOM,
        content = "第一行内容\n第二行内容",
        injectDepth = 7,
        role = MessageRole.ASSISTANT,
        keywords = listOf("艾莉丝", "Alice"),
        secondaryKeys = listOf("学院", "魔女"),
        useRegex = true,
        caseSensitive = true,
        matchWholeWords = true,
        scanDepth = 9,
        constantActive = true,
        selective = true,
        selectiveLogic = SelectiveLogic.NOT_ALL,
        group = "角色",
        groupWeight = 42,
        groupOverride = true,
        probability = 63,
        sticky = 3,
        cooldown = 4,
        delay = 5,
        excludeRecursion = true,
        preventRecursion = true,
        delayUntilRecursion = 2,
        useProbability = false,
        inclusionGroup = "互斥组",
        useGroupScoring = true,
        vectorized = true,
        groupPriority = true,
        automationId = "automation-1",
        displayIndex = 11,
        displayPosition = 6,
        triggers = listOf("normal", "swipe"),
        matchPersonaDescription = true,
        matchCharacterDescription = true,
        matchCharacterPersonality = true,
        matchCharacterDepthPrompt = true,
        matchScenario = true,
        matchCreatorNotes = true,
        ignoreBudget = true,
    )

    @Test
    fun `模型 to 表单 to 模型 全等`() {
        val entry = fullEntry()
        assertEquals(entry, entry.toForm().toEntry())
    }

    @Test
    fun `表单 to 模型 to 表单 全等`() {
        val form = fullEntry().toForm()
        assertEquals(form, form.toEntry().toForm())
    }

    @Test
    fun `默认值也往返全等`() {
        val entry = PromptInjection.RegexInjection()
        val form = entry.toForm()
        assertEquals(entry, form.toEntry())
        // 默认扫描深度是 null（用全局默认），不能被写成 0
        assertNull(form.scanDepth)
        assertNull(form.toEntry().scanDepth)
    }

    @Test
    fun `id 在往返中保持`() {
        val id = Uuid.random()
        val entry = PromptInjection.RegexInjection(id = id, name = "x")
        assertEquals(id, entry.toForm().toEntry().id)
    }

    @Test
    fun `可空扫描深度 null 与具体值都能往返`() {
        val withNull = PromptInjection.RegexInjection(scanDepth = null)
        assertNull(withNull.toForm().toEntry().scanDepth)

        val withValue = PromptInjection.RegexInjection(scanDepth = 12)
        assertEquals(12, withValue.toForm().toEntry().scanDepth)
    }

    @Test
    fun `selectiveLogic 五种取值都能往返`() {
        SelectiveLogic.entries.forEach { logic ->
            val entry = PromptInjection.RegexInjection(selectiveLogic = logic, selective = true)
            assertEquals(logic, entry.toForm().toEntry().selectiveLogic)
        }
    }

    @Test
    fun `注入位置每一档都能往返`() {
        InjectionPosition.entries.forEach { position ->
            val entry = PromptInjection.RegexInjection(position = position)
            assertEquals(position, entry.toForm().toEntry().position)
        }
    }

    /**
     * 反向守卫：模型以后再加字段，而 [WorldbookEntryForm] 忘了跟上，这条会立刻红。
     * 两边是逐字段同名的 data class，所以直接比字段名集合。
     */
    @Test
    fun `表单字段集合与模型字段集合一致`() {
        fun fieldNames(cls: Class<*>): Set<String> = cls.declaredFields
            .map { it.name }
            .filterNot { it.startsWith("$") || it == "Companion" }
            .toSet()

        val modelFields = fieldNames(PromptInjection.RegexInjection::class.java)
        val formFields = fieldNames(WorldbookEntryForm::class.java)
        assertEquals(modelFields, formFields)
    }

    // ── 输入解析辅助 ──

    @Test
    fun `整数解析失败时回落到旧值`() {
        assertEquals(12, parseWorldbookIntOr("12", 7))
        assertEquals(7, parseWorldbookIntOr("", 7))
        assertEquals(7, parseWorldbookIntOr("-", 7))
        assertEquals(7, parseWorldbookIntOr("abc", 7))
        assertEquals(0, parseWorldbookIntOr("0", 7))
        assertEquals(-3, parseWorldbookIntOr("-3", 7))
    }

    @Test
    fun `可空整数解析 空串是 null`() {
        assertNull(parseWorldbookNullableInt(""))
        assertNull(parseWorldbookNullableInt("   "))
        assertNull(parseWorldbookNullableInt("x"))
        assertEquals(4, parseWorldbookNullableInt("4"))
        assertEquals("", formatWorldbookNullableInt(null))
        assertEquals("4", formatWorldbookNullableInt(4))
    }

    @Test
    fun `关键词列表吃半角全角逗号和换行`() {
        assertEquals(
            listOf("龙", "Dragon", "鳞"),
            parseWorldbookKeywordList("龙, Dragon，鳞\n"),
        )
        assertTrue(parseWorldbookKeywordList(" , ，\n ").isEmpty())
        assertEquals("龙, Dragon", formatWorldbookKeywordList(listOf("龙", "Dragon")))
    }

    @Test
    fun `概率夹在 0 到 100`() {
        assertEquals(0, clampWorldbookProbability(-5))
        assertEquals(100, clampWorldbookProbability(140))
        assertEquals(42, clampWorldbookProbability(42))
    }

    @Test
    fun `轮数不允许负数`() {
        assertEquals(0, clampWorldbookRound(-1))
        assertEquals(6, clampWorldbookRound(6))
    }
}
