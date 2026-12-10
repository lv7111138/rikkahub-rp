package me.rerere.rikkahub.data.export

import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.SelectiveLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 世界书导入导出往返一致性。
 *
 * 界面侧的导出按钮走 [LorebookSerializer.exportToJson]，导入按钮走
 * `rememberTavernLorebookImporter` → 最终也是 [LorebookSerializer.importFromJson]。
 * 这里直接锁这两端：导出的 JSON 再导回来，30+ 字段必须逐字段相同；
 * 酒馆格式（`SillyTavernEntry` 的字段名）导入也必须把每个字段落到模型上。
 */
class LorebookSerializerRoundTripTest {

    private fun fullEntry(name: String) = PromptInjection.RegexInjection(
        id = Uuid.random(),
        name = name,
        enabled = false,
        priority = 61,
        position = InjectionPosition.AT_DEPTH,
        content = "内容 $name",
        injectDepth = 6,
        role = MessageRole.ASSISTANT,
        keywords = listOf("$name-key1", "$name-key2"),
        secondaryKeys = listOf("$name-sec1"),
        useRegex = true,
        caseSensitive = true,
        matchWholeWords = true,
        scanDepth = 8,
        constantActive = false,
        selective = true,
        selectiveLogic = SelectiveLogic.NOT_ANY,
        group = "组$name",
        groupWeight = 31,
        groupOverride = true,
        probability = 27,
        sticky = 2,
        cooldown = 3,
        delay = 4,
        excludeRecursion = true,
        preventRecursion = true,
        delayUntilRecursion = 3,
        useProbability = true,
        inclusionGroup = "互斥$name",
        useGroupScoring = true,
        vectorized = true,
        groupPriority = true,
        automationId = "auto-$name",
        displayIndex = 13,
        displayPosition = 4,
        triggers = listOf("normal", "regenerate"),
        matchPersonaDescription = true,
        matchCharacterDescription = true,
        matchCharacterPersonality = true,
        matchCharacterDepthPrompt = true,
        matchScenario = true,
        matchCreatorNotes = true,
        ignoreBudget = true,
    )

    @Test
    fun `本项目格式导出再导入 条目字段逐字段相同`() {
        val book = Lorebook(
            name = "测试世界书",
            description = "描述",
            enabled = false,
            isCharacterBook = true,
            entries = listOf(fullEntry("甲"), fullEntry("乙")),
        )

        val json = LorebookSerializer.exportToJson(book)
        val imported = LorebookSerializer.importFromJson(json, "导出文件名")

        assertEquals(book.name, imported.name)
        assertEquals(book.description, imported.description)
        assertEquals(book.enabled, imported.enabled)
        assertEquals(book.isCharacterBook, imported.isCharacterBook)
        assertEquals(book.entries.size, imported.entries.size)

        book.entries.zip(imported.entries).forEach { (original, restored) ->
            // 导入会给条目换新 id（避免多次导入撞 id），其余字段必须一模一样
            assertNotEquals(original.id, restored.id)
            assertEquals(original, restored.copy(id = original.id))
        }
    }

    @Test
    fun `导出 JSON 里条目字段名与模型一致 不依赖默认值补齐`() {
        val book = Lorebook(name = "书", entries = listOf(fullEntry("甲")))
        val json = LorebookSerializer.exportToJson(book)

        // encodeDefaults = true：所有字段都写出来，导入方（含酒馆侧对照）能看到完整字段
        listOf(
            "keywords", "secondaryKeys", "useRegex", "caseSensitive", "matchWholeWords",
            "scanDepth", "constantActive", "selective", "selectiveLogic", "group",
            "groupWeight", "groupOverride", "probability", "sticky", "cooldown", "delay",
            "excludeRecursion", "preventRecursion", "delayUntilRecursion", "useProbability",
            "inclusionGroup", "useGroupScoring", "vectorized", "groupPriority", "automationId",
            "displayIndex", "displayPosition", "triggers", "matchPersonaDescription",
            "matchCharacterDescription", "matchCharacterPersonality", "matchCharacterDepthPrompt",
            "matchScenario", "matchCreatorNotes", "ignoreBudget",
        ).forEach { key ->
            assertTrue("导出 JSON 缺少字段 $key", json.contains("\"$key\""))
        }
    }

    @Test
    fun `空白书导出再导入仍是空书`() {
        val book = Lorebook(name = "空书")
        val imported = LorebookSerializer.importFromJson(LorebookSerializer.exportToJson(book))
        assertEquals(0, imported.entries.size)
        assertEquals("空书", imported.name)
    }

    /**
     * 酒馆世界书格式（字段名对齐 [SillyTavernEntry]）→ 模型。
     * 每个字段都给一个非默认值，确认没有哪一项在半路被丢掉。
     */
    @Test
    fun `酒馆格式导入把全部扩展字段落到模型`() {
        val json = """
            {
              "entries": {
                "0": {
                  "uid": 0,
                  "key": ["龙", "Dragon"],
                  "keysecondary": ["鳞", "火焰"],
                  "content": "巨龙设定正文",
                  "comment": "巨龙",
                  "constant": false,
                  "selective": false,
                  "selectiveLogic": 3,
                  "position": 4,
                  "order": 55,
                  "disable": false,
                  "depth": 7,
                  "scanDepth": 9,
                  "caseSensitive": true,
                  "matchWholeWords": true,
                  "useRegex": true,
                  "probability": 42,
                  "useProbability": true,
                  "group": "生物",
                  "groupWeight": 66,
                  "groupOverride": true,
                  "inclusionGroup": "互斥",
                  "useGroupScoring": true,
                  "sticky": 2,
                  "cooldown": 3,
                  "delay": 4,
                  "excludeRecursion": true,
                  "preventRecursion": true,
                  "delayUntilRecursion": 2,
                  "triggers": ["normal", "continue"],
                  "displayIndex": 5,
                  "displayPosition": 6,
                  "automationId": "autoX",
                  "vectorized": true,
                  "matchPersonaDescription": true,
                  "matchCharacterDescription": true,
                  "matchCharacterPersonality": true,
                  "matchCharacterDepthPrompt": true,
                  "matchScenario": true,
                  "matchCreatorNotes": true,
                  "ignoreBudget": true
                }
              }
            }
        """.trimIndent()

        val book = LorebookSerializer.importFromJson(json, "酒馆世界书")
        assertEquals(1, book.entries.size)

        val entry = book.entries.first()
        assertEquals("巨龙", entry.name)
        assertEquals(true, entry.enabled)
        assertEquals(55, entry.priority)
        assertEquals(InjectionPosition.AT_DEPTH, entry.position)
        assertEquals(7, entry.injectDepth)
        assertEquals("巨龙设定正文", entry.content)
        assertEquals(listOf("龙", "Dragon"), entry.keywords)
        assertEquals(listOf("鳞", "火焰"), entry.secondaryKeys)
        assertEquals(false, entry.selective)
        assertEquals(SelectiveLogic.AND_ALL, entry.selectiveLogic)
        assertEquals(true, entry.useRegex)
        assertEquals(true, entry.caseSensitive)
        assertEquals(true, entry.matchWholeWords)
        assertEquals(9, entry.scanDepth)
        assertEquals(42, entry.probability)
        assertEquals(true, entry.useProbability)
        assertEquals("生物", entry.group)
        assertEquals(66, entry.groupWeight)
        assertEquals(true, entry.groupOverride)
        assertEquals("互斥", entry.inclusionGroup)
        assertEquals(true, entry.useGroupScoring)
        assertEquals(2, entry.sticky)
        assertEquals(3, entry.cooldown)
        assertEquals(4, entry.delay)
        assertEquals(true, entry.excludeRecursion)
        assertEquals(true, entry.preventRecursion)
        assertEquals(2, entry.delayUntilRecursion)
        assertEquals(listOf("normal", "continue"), entry.triggers)
        assertEquals(5, entry.displayIndex)
        assertEquals(6, entry.displayPosition)
        assertEquals("autoX", entry.automationId)
        assertEquals(true, entry.vectorized)
        assertEquals(true, entry.matchPersonaDescription)
        assertEquals(true, entry.matchCharacterDescription)
        assertEquals(true, entry.matchCharacterPersonality)
        assertEquals(true, entry.matchCharacterDepthPrompt)
        assertEquals(true, entry.matchScenario)
        assertEquals(true, entry.matchCreatorNotes)
        assertEquals(true, entry.ignoreBudget)
    }

    /** 只有 minimum 字段的老酒馆世界书也要能进：其余字段走模型默认值。 */
    @Test
    fun `极简酒馆条目走默认值`() {
        val json = """{"entries":{"0":{"key":["龙"],"content":"正文","comment":"龙"}}}"""
        val entry = LorebookSerializer.importFromJson(json, "老世界书").entries.first()

        assertEquals("龙", entry.name)
        assertEquals(listOf("龙"), entry.keywords)
        assertEquals(true, entry.enabled)
        assertEquals(InjectionPosition.BEFORE_CHARACTER, entry.position)
        assertEquals(100, entry.priority)
        assertEquals(4, entry.injectDepth)
        assertEquals(100, entry.probability)
        assertEquals(false, entry.selective)
        assertEquals(SelectiveLogic.AND_ANY, entry.selectiveLogic)
        assertEquals(false, entry.constantActive)
        assertEquals(0, entry.sticky)
        assertEquals(0, entry.cooldown)
        assertEquals(0, entry.delay)
        assertEquals(false, entry.excludeRecursion)
        assertEquals(false, entry.preventRecursion)
        assertEquals(0, entry.delayUntilRecursion)
        assertEquals(100, entry.groupWeight)
        // 酒馆没给 useProbability / probability 时按"不掷骰"处理（必中）
        assertEquals(false, entry.useProbability)
        assertEquals("", entry.group)
        assertEquals(emptyList<String>(), entry.triggers)
    }
}
