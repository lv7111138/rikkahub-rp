package me.rerere.rikkahub.data.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantRegex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 酒馆正则的两套 JSON 映射（`TavernRegexJson.kt`）。
 *
 * 验收点：
 * 1. 每一个字段（含 `promptOnly` / `minDepth` / `maxDepth` / 作用域集合）双向都不丢；
 * 2. 官方 `regex_scripts` 导出的文件能被本项目导入器再读回来（能被酒馆再导入的前提）；
 * 3. 认不出的输入给空列表而不是崩溃。
 */
class TavernRegexJsonTest {

    private fun regex(
        name: String = "状态栏",
        findRegex: String = "<status>([\\s\\S]*?)<\\/status>",
        replaceString: String = "【状态】$1",
        scopes: Set<AssistantAffectScope> = setOf(
            AssistantAffectScope.USER,
            AssistantAffectScope.ASSISTANT,
        ),
        enabled: Boolean = true,
        visualOnly: Boolean = false,
        promptOnly: Boolean = true,
        minDepth: Int = 2,
        maxDepth: Int = 6,
    ) = AssistantRegex(
        id = Uuid.random(),
        name = name,
        enabled = enabled,
        findRegex = findRegex,
        replaceString = replaceString,
        affectingScope = scopes,
        visualOnly = visualOnly,
        promptOnly = promptOnly,
        minDepth = minDepth,
        maxDepth = maxDepth,
    )

    // ==================== 字段往返 ====================

    @Test
    fun `tavern helper json keeps every field`() {
        val source = regex()
        val json = source.toTavernRegexJson()
        val back = jsonToAssistantRegex(json)

        assertEquals(source.name, back.name)
        assertEquals(source.findRegex, back.findRegex)
        assertEquals(source.replaceString, back.replaceString)
        assertEquals(source.enabled, back.enabled)
        assertEquals(source.affectingScope, back.affectingScope)
        assertEquals("仅提示词要保住", true, back.promptOnly)
        assertEquals("仅提示词时不是仅显示", false, back.visualOnly)
        assertEquals(2, back.minDepth)
        assertEquals(6, back.maxDepth)
        assertEquals(source.id, back.id)
    }

    @Test
    fun `tavern helper json keeps scope subsets`() {
        val userOnly = regex(scopes = setOf(AssistantAffectScope.USER))
        assertEquals(
            setOf(AssistantAffectScope.USER),
            jsonToAssistantRegex(userOnly.toTavernRegexJson()).affectingScope
        )

        val assistantOnly = regex(scopes = setOf(AssistantAffectScope.ASSISTANT))
        assertEquals(
            setOf(AssistantAffectScope.ASSISTANT),
            jsonToAssistantRegex(assistantOnly.toTavernRegexJson()).affectingScope,
        )
    }

    @Test
    fun `tavern helper json keeps the three layer states`() {
        // 两层都生效
        val both = jsonToAssistantRegex(regex(visualOnly = false, promptOnly = false).toTavernRegexJson())
        assertFalse(both.visualOnly)
        assertFalse(both.promptOnly)

        // 仅显示
        val display = jsonToAssistantRegex(regex(visualOnly = true, promptOnly = false).toTavernRegexJson())
        assertTrue(display.visualOnly)
        assertFalse(display.promptOnly)

        // 仅提示词
        val prompt = jsonToAssistantRegex(regex(visualOnly = false, promptOnly = true).toTavernRegexJson())
        assertTrue(prompt.promptOnly)
        assertFalse(prompt.visualOnly)
    }

    @Test
    fun `zero depth is written as null and read back as zero`() {
        val json = regex(minDepth = 0, maxDepth = 0).toTavernRegexJson()
        assertTrue("0 深度写成 null（酒馆导出格式一致）", json["min_depth"]!!.toString() == "null")
        val back = jsonToAssistantRegex(json)
        assertEquals(0, back.minDepth)
        assertEquals(0, back.maxDepth)
    }

    @Test
    fun `tavern helper round trip through text keeps the list`() {
        val regexes = listOf(regex(), regex(name = "去掉拼音", promptOnly = false, visualOnly = false))
        val text = tavernRegexesToJson(regexes).toString()
        val element = Json.parseToJsonElement(text)
        val back = jsonToAssistantRegexes(element)

        assertEquals(regexes.size, back.size)
        assertEquals(regexes.map { it.name }, back.map { it.name })
        assertEquals(regexes.map { it.minDepth }, back.map { it.minDepth })
    }

    // ==================== 官方 regex_scripts（导出 → 再导入） ====================

    @Test
    fun `official export can be imported again`() {
        val regexes = listOf(
            regex(visualOnly = false, promptOnly = false, minDepth = 0, maxDepth = 0),
            regex(name = "只显示", visualOnly = true, promptOnly = false, minDepth = 1, maxDepth = 3),
            regex(name = "只提示词", visualOnly = false, promptOnly = true, scopes = setOf(AssistantAffectScope.ASSISTANT)),
            regex(name = "关掉的", enabled = false, scopes = setOf(AssistantAffectScope.USER)),
        )

        val exported = serializeTavernRegexScripts(regexes)
        val imported = parseTavernRegexScriptsJson(exported)

        assertEquals(regexes.size, imported.size)
        regexes.zip(imported).forEach { (source, back) ->
            assertEquals(source.name, back.name)
            assertEquals(source.findRegex, back.findRegex)
            assertEquals(source.replaceString, back.replaceString)
            assertEquals(source.enabled, back.enabled)
            assertEquals(source.affectingScope, back.affectingScope)
            assertEquals(source.visualOnly, back.visualOnly)
            assertEquals(source.promptOnly, back.promptOnly)
            assertEquals(source.minDepth, back.minDepth)
            assertEquals(source.maxDepth, back.maxDepth)
        }
    }

    @Test
    fun `official export uses the keys sillytavern reads`() {
        val json = regex(visualOnly = true, promptOnly = false, enabled = false, minDepth = 1, maxDepth = 2)
            .toSillyTavernRegexJson()

        assertEquals("状态栏", json["scriptName"]!!.jsonPrimitive.content)
        assertEquals(setOf("1", "2"), json["placement"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet())
        assertTrue(json["disabled"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(json["markdownOnly"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("false", json["promptOnly"]!!.jsonPrimitive.content)
        assertEquals("1", json["minDepth"]!!.jsonPrimitive.content)
        assertEquals("2", json["maxDepth"]!!.jsonPrimitive.content)
        // 官方导入要求 findRegex 非空，替换串原样保留（可能是整段 HTML）
        assertTrue(json["findRegex"]!!.jsonPrimitive.content.isNotEmpty())
    }

    @Test
    fun `both layer flags export as prompt only`() {
        val json = regex(visualOnly = true, promptOnly = true).toSillyTavernRegexJson()
        assertEquals("false", json["markdownOnly"]!!.jsonPrimitive.content)
        assertEquals("true", json["promptOnly"]!!.jsonPrimitive.content)
    }

    // ==================== 导入不同来源的文件 ====================

    @Test
    fun `preset with extensions regex scripts imports`() {
        val preset = """
            {
              "name": "Reborn",
              "extensions": {
                "regex_scripts": [
                  {
                    "scriptName": "状态栏",
                    "findRegex": "<status>([\\s\\S]*?)</status>",
                    "replaceString": "【状态】${'$'}1",
                    "placement": [2],
                    "markdownOnly": false,
                    "promptOnly": true,
                    "minDepth": 1,
                    "maxDepth": 4
                  }
                ]
              }
            }
        """.trimIndent()

        val imported = parseTavernRegexScriptsJson(preset)
        assertEquals(1, imported.size)
        val back = imported.single()
        assertEquals(setOf(AssistantAffectScope.ASSISTANT), back.affectingScope)
        assertTrue(back.promptOnly)
        assertEquals(1, back.minDepth)
        assertEquals(4, back.maxDepth)
    }

    @Test
    fun `single script object is accepted`() {
        val single = """
            {"scriptName":"单条","findRegex":"abc","replaceString":"x","placement":[1]}
        """.trimIndent()
        val imported = parseTavernRegexScriptsJson(single)
        assertEquals(1, imported.size)
        assertEquals(setOf(AssistantAffectScope.USER), imported.single().affectingScope)
    }

    @Test
    fun `garbage input returns an empty list instead of throwing`() {
        assertTrue(parseTavernRegexScriptsJson("not json at all").isEmpty())
        assertTrue(parseTavernRegexScriptsJson("""{"foo":1}""").isEmpty())
        assertTrue(parseTavernRegexScriptsJson("[]").isEmpty())
        // findRegex 为空串的脚本按无效跳过
        assertTrue(parseTavernRegexScriptsJson("""[{"scriptName":"x","findRegex":""}]""").isEmpty())
    }

    @Test
    fun `unknown fields are ignored`() {
        val json = """{"scriptName":"x","findRegex":"a","replaceString":"b","placement":[1,2],"custom":"y"}"""
        val imported = parseTavernRegexScriptsJson(json).single()
        assertEquals("x", imported.name)
        assertEquals("b", imported.replaceString)
        assertEquals(setOf(AssistantAffectScope.USER, AssistantAffectScope.ASSISTANT), imported.affectingScope)
    }
}
