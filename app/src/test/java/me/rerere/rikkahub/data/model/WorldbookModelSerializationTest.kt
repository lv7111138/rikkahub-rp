package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 世界书 / 正则模型的序列化契约（从扩展规范搬字段之后的老数据安全性）。
 *
 * 三件事必须成立：
 * 1. **老 JSON 能读**：没有新字段的旧数据反序列化后拿默认值，行为与移植前一致；
 * 2. **新字段往返一致**：写出去再读回来，30 个扩展字段一个不丢；
 * 3. **坏值不崩**：`selectiveLogic` 写成数字/乱码、`delayUntilRecursion` 写成 true/字符串，
 *    都按宽容规则收敛，绝不抛异常（一张卡不该因为一个字段的写法把整次导入弄挂）。
 */
class WorldbookModelSerializationTest {

    private val json = JsonInstant

    // ==================== 老数据：缺字段 → 默认值 ====================

    @Test
    fun `old regex injection json without new fields uses defaults`() {
        val old = """
            {
              "type": "regex",
              "name": "旧条目",
              "content": "旧内容",
              "keywords": ["旧词"],
              "scanDepth": 4
            }
        """.trimIndent()

        val entry = Json.decodeFromString<PromptInjection>(old) as PromptInjection.RegexInjection

        assertEquals("旧条目", entry.name)
        assertEquals("旧内容", entry.content)
        assertEquals(listOf("旧词"), entry.keywords)
        assertEquals(4, entry.scanDepth)

        // 扩展规范那 30 个字段：老数据一个都没有，必须全部落默认值
        assertEquals(emptyList<String>(), entry.secondaryKeys)
        assertFalse(entry.matchWholeWords)
        assertFalse(entry.selective)
        assertEquals(SelectiveLogic.AND_ANY, entry.selectiveLogic)
        assertEquals("", entry.group)
        assertEquals(100, entry.groupWeight)
        assertFalse(entry.groupOverride)
        assertEquals(100, entry.probability)
        assertEquals(0, entry.sticky)
        assertEquals(0, entry.cooldown)
        assertEquals(0, entry.delay)
        assertFalse(entry.excludeRecursion)
        assertFalse(entry.preventRecursion)
        assertEquals(0, entry.delayUntilRecursion)
        assertTrue("useProbability 默认 true = 不掷点，老行为不变", entry.useProbability)
        assertEquals("", entry.inclusionGroup)
        assertFalse(entry.useGroupScoring)
        assertFalse(entry.vectorized)
        assertFalse(entry.groupPriority)
        assertEquals("", entry.automationId)
        assertEquals(0, entry.displayIndex)
        assertEquals(0, entry.displayPosition)
        assertEquals(emptyList<String>(), entry.triggers)
        assertFalse(entry.matchPersonaDescription)
        assertFalse(entry.matchCharacterDescription)
        assertFalse(entry.matchCharacterPersonality)
        assertFalse(entry.matchCharacterDepthPrompt)
        assertFalse(entry.matchScenario)
        assertFalse(entry.matchCreatorNotes)
        assertFalse(entry.ignoreBudget)
    }

    @Test
    fun `old lorebook json without isCharacterBook defaults to false`() {
        val old = """{"name":"旧书","entries":[]}"""
        val book = json.decodeFromString<Lorebook>(old)
        assertEquals("旧书", book.name)
        assertFalse(book.isCharacterBook)
    }

    @Test
    fun `old assistant regex json without promptOnly and depth keeps old behavior`() {
        // AssistantRegex.id 没有默认值，所以先编出当前格式，再原地删掉这一轮新增的三个字段，
        // 精确模拟"老 JSON 里根本没有这些 key"
        val base = json.encodeToJsonElement(
            AssistantRegex.serializer(),
            AssistantRegex(id = Uuid.random(), name = "旧正则", findRegex = "a", replaceString = "b"),
        ).jsonObject
        val old = JsonObject(base.filterKeys { it !in setOf("promptOnly", "minDepth", "maxDepth") })
        assertFalse("测试前提：老 JSON 里确实没有新字段", "promptOnly" in old)

        val regex = json.decodeFromJsonElement(AssistantRegex.serializer(), old)
        assertEquals("旧正则", regex.name)
        assertFalse("老数据 visualOnly 默认 false", regex.visualOnly)
        assertFalse("老数据没有 promptOnly → 不是只改提示词", regex.promptOnly)
        assertEquals(0, regex.minDepth)
        assertEquals(0, regex.maxDepth)
    }

    // ==================== 新字段：往返一致 ====================

    @Test
    fun `new regex injection fields survive a round trip`() {
        val entry = PromptInjection.RegexInjection(
            id = Uuid.random(),
            name = "全字段",
            enabled = false,
            priority = 42,
            position = InjectionPosition.EM_BOTTOM,
            content = "内容",
            injectDepth = 6,
            role = me.rerere.ai.core.MessageRole.ASSISTANT,
            keywords = listOf("甲"),
            secondaryKeys = listOf("乙", "丙"),
            useRegex = true,
            caseSensitive = true,
            matchWholeWords = true,
            scanDepth = 9,
            constantActive = true,
            selective = true,
            selectiveLogic = SelectiveLogic.NOT_ALL,
            group = "队伍",
            groupWeight = 37,
            groupOverride = true,
            probability = 65,
            sticky = 3,
            cooldown = 4,
            delay = 2,
            excludeRecursion = true,
            preventRecursion = true,
            delayUntilRecursion = 2,
            useProbability = false,
            inclusionGroup = "包含组",
            useGroupScoring = true,
            vectorized = true,
            groupPriority = true,
            automationId = "auto-1",
            displayIndex = 7,
            displayPosition = 5,
            triggers = listOf("swipe"),
            matchPersonaDescription = true,
            matchCharacterDescription = true,
            matchCharacterPersonality = true,
            matchCharacterDepthPrompt = true,
            matchScenario = true,
            matchCreatorNotes = true,
            ignoreBudget = true,
        )

        val text = json.encodeToString(PromptInjection.serializer(), entry)
        val back = json.decodeFromString<PromptInjection>(text) as PromptInjection.RegexInjection

        assertEquals(entry, back)
        // 逐个点名，防止"整体相等但某个字段被序列化器吞掉"
        assertEquals(SelectiveLogic.NOT_ALL, back.selectiveLogic)
        assertEquals(2, back.delayUntilRecursion)
        assertEquals(listOf("乙", "丙"), back.secondaryKeys)
        assertEquals(InjectionPosition.EM_BOTTOM, back.position)
        assertEquals(true, back.ignoreBudget)
    }

    @Test
    fun `isCharacterBook survives a round trip`() {
        val book = Lorebook(
            id = Uuid.random(),
            name = "卡内书",
            description = "描述",
            enabled = true,
            entries = listOf(PromptInjection.RegexInjection(name = "条目")),
            isCharacterBook = true,
        )
        val text = json.encodeToString(Lorebook.serializer(), book)
        val back = json.decodeFromString<Lorebook>(text)
        assertEquals(book, back)
        assertTrue(back.isCharacterBook)
    }

    @Test
    fun `regex depth fields survive a round trip`() {
        val regex = AssistantRegex(
            id = Uuid.random(),
            name = "深度",
            findRegex = "a",
            replaceString = "b",
            affectingScope = setOf(AssistantAffectScope.ASSISTANT),
            visualOnly = true,
            promptOnly = true,
            minDepth = 2,
            maxDepth = 5,
        )
        val back = json.decodeFromString<AssistantRegex>(json.encodeToString(AssistantRegex.serializer(), regex))
        assertEquals(regex, back)
        assertEquals(2, back.minDepth)
        assertEquals(5, back.maxDepth)
        assertTrue(back.promptOnly)
    }

    // ==================== 坏值：宽容解析，不崩 ====================

    @Test
    fun `numeric selectiveLogic is accepted`() {
        // 酒馆 JSON 里 selectiveLogic 常常是数字：0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL
        fun parse(value: String) = json.decodeFromString<PromptInjection>(
            """{"type":"regex","name":"x","selectiveLogic":"$value"}"""
        ) as PromptInjection.RegexInjection

        assertEquals(SelectiveLogic.AND_ANY, parse("0").selectiveLogic)
        assertEquals(SelectiveLogic.NOT_ALL, parse("1").selectiveLogic)
        assertEquals(SelectiveLogic.NOT_ANY, parse("2").selectiveLogic)
        assertEquals(SelectiveLogic.AND_ALL, parse("3").selectiveLogic)
    }

    @Test
    fun `unknown selectiveLogic falls back to and_any`() {
        fun parse(value: String) = json.decodeFromString<PromptInjection>(
            """{"type":"regex","name":"x","selectiveLogic":$value}"""
        ) as PromptInjection.RegexInjection

        assertEquals(SelectiveLogic.AND_ANY, parse("\"完全不认识\"").selectiveLogic)
        assertEquals(SelectiveLogic.AND_ANY, parse("99").selectiveLogic)
        assertEquals(SelectiveLogic.AND_ANY, parse("null").selectiveLogic)
        // 名字写法也要认
        assertEquals(SelectiveLogic.AND_ALL, parse("\"and_all\"").selectiveLogic)
    }

    @Test
    fun `delayUntilRecursion accepts bool number and string`() {
        fun parse(value: String) = json.decodeFromString<PromptInjection>(
            """{"type":"regex","name":"x","delayUntilRecursion":$value}"""
        ) as PromptInjection.RegexInjection

        assertEquals("true → 第 1 级", 1, parse("true").delayUntilRecursion)
        assertEquals("false → 关闭", 0, parse("false").delayUntilRecursion)
        assertEquals(3, parse("3").delayUntilRecursion)
        assertEquals("字符串数字", 2, parse("\"2\"").delayUntilRecursion)
        assertEquals("认不出 → 关闭", 0, parse("\"乱写\"").delayUntilRecursion)
    }

    @Test
    fun `unknown extra keys are ignored`() {
        val text = """
            {
              "type": "regex",
              "name": "多字段",
              "keywords": ["a"],
              "someFutureField": {"nested": true}
            }
        """.trimIndent()
        val entry = json.decodeFromString<PromptInjection>(text) as PromptInjection.RegexInjection
        assertEquals("多字段", entry.name)
        assertEquals(100, entry.probability)
    }

    @Test
    fun `missing scanDepth means follow global depth`() {
        val entry = json.decodeFromString<PromptInjection>(
            """{"type":"regex","name":"x"}"""
        ) as PromptInjection.RegexInjection
        assertNull("null = 用全局默认深度（官方 world_info_depth）", entry.scanDepth)
    }
}
