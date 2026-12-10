package me.rerere.rikkahub.data.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TavernRegexScriptImporterTest {

    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    // ---- 带正则的预设：正则被导入 ----

    @Test
    fun `preset with regex scripts imports them into the assistant`() {
        val preset = json(
            """
            {
              "name": "Reborn",
              "temperature": 0.9,
              "extensions": {
                "regex_scripts": [
                  {
                    "scriptName": "状态栏",
                    "findRegex": "<status>([\\s\\S]*?)<\\/status>",
                    "replaceString": "［状态］${'$'}1",
                    "placement": [2],
                    "markdownOnly": false,
                    "promptOnly": false
                  },
                  {
                    "scriptName": "对 AI 隐藏拼音",
                    "findRegex": "<pinyin>([\\s\\S]*?)<\\/pinyin>",
                    "replaceString": "",
                    "placement": [1, 2],
                    "promptOnly": true
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val result = TavernRegexScriptImporter.mergeInto(Assistant(name = "预设助手"), preset)

        assertEquals("应提示导入了 2 条", 2, result.imported)
        assertEquals(2, result.assistant.regexes.size)
        assertEquals("预设助手", result.assistant.name)

        val status = result.assistant.regexes.first { it.name == "状态栏" }
        assertEquals("<status>([\\s\\S]*?)<\\/status>", status.findRegex)
        assertEquals(setOf(AssistantAffectScope.ASSISTANT), status.affectingScope)
        assertTrue(status.enabled)
        assertFalse(status.visualOnly)

        val hidden = result.assistant.regexes.first { it.name == "对 AI 隐藏拼音" }
        assertEquals(setOf(AssistantAffectScope.USER, AssistantAffectScope.ASSISTANT), hidden.affectingScope)
    }

    @Test
    fun `character card keeps its own prompt and gains the card regexes`() {
        val card = json(
            """
            {
              "spec": "chara_card_v3",
              "data": {
                "name": "测试角色",
                "description": "角色设定",
                "extensions": {
                  "regex_scripts": [
                    {
                      "scriptName": "前端卡",
                      "findRegex": "<card>([\\s\\S]*)",
                      "replaceString": "<html></html>"
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        )

        val base = Assistant(name = "测试角色", systemPrompt = "角色设定")
        val result = TavernRegexScriptImporter.mergeInto(base, card)

        assertEquals(1, result.imported)
        assertEquals(1, result.assistant.regexes.size)
        assertEquals("测试角色", result.assistant.name)
        assertEquals("角色设定", result.assistant.systemPrompt)
    }

    @Test
    fun `top level regex scripts array is supported too`() {
        val raw = json(
            """
            {
              "regex_scripts": [
                { "scriptName": "顶部脚本", "findRegex": "abc", "replaceString": "xyz" }
              ]
            }
            """.trimIndent()
        )

        val result = TavernRegexScriptImporter.mergeInto(Assistant(name = "助手"), raw)
        assertEquals(1, result.imported)
        assertEquals("顶部脚本", result.assistant.regexes.single().name)
    }

    // ---- 不带正则的旧预设：行为不变 ----

    @Test
    fun `preset without regex scripts keeps the assistant untouched`() {
        val preset = json(
            """
            {
              "name": "老预设",
              "main_prompt": "你是助手",
              "extensions": { "talkativeness": "0.5" }
            }
            """.trimIndent()
        )

        val base = Assistant(name = "老助手", systemPrompt = "你是助手")
        val result = TavernRegexScriptImporter.mergeInto(base, preset)

        assertEquals("没有正则时不该提示导入", 0, result.imported)
        assertTrue(result.assistant.regexes.isEmpty())
        assertEquals(base, result.assistant)
    }

    @Test
    fun `empty regex script array is a no-op`() {
        val preset = json("""{ "extensions": { "regex_scripts": [] } }""")
        val base = Assistant(name = "助手")

        val result = TavernRegexScriptImporter.mergeInto(base, preset)

        assertEquals(0, result.imported)
        assertEquals(base, result.assistant)
    }

    // ---- 字段映射 ----

    @Test
    fun `placement decides the affected scopes`() {
        val raw = json(
            """
            {
              "regex_scripts": [
                { "scriptName": "无 placement", "findRegex": "a" },
                { "scriptName": "仅用户", "findRegex": "b", "placement": [1] },
                { "scriptName": "仅输出", "findRegex": "c", "placement": [2] }
              ]
            }
            """.trimIndent()
        )

        val regexes = TavernRegexScriptImporter.parseFromJson(raw).associateBy { it.name }

        assertEquals(
            setOf(AssistantAffectScope.USER, AssistantAffectScope.ASSISTANT),
            regexes.getValue("无 placement").affectingScope,
        )
        assertEquals(setOf(AssistantAffectScope.USER), regexes.getValue("仅用户").affectingScope)
        assertEquals(setOf(AssistantAffectScope.ASSISTANT), regexes.getValue("仅输出").affectingScope)
    }

    @Test
    fun `scripts only bound to slash command or world info are skipped`() {
        val raw = json(
            """
            {
              "regex_scripts": [
                { "scriptName": "Slash 命令", "findRegex": "a", "placement": [3] },
                { "scriptName": "世界信息", "findRegex": "b", "placement": [4] },
                { "scriptName": "推理", "findRegex": "c", "placement": [5] }
              ]
            }
            """.trimIndent()
        )

        assertTrue(TavernRegexScriptImporter.parseFromJson(raw).isEmpty())
    }

    @Test
    fun `markdownOnly and promptOnly keep the three layers apart`() {
        val raw = json(
            """
            {
              "regex_scripts": [
                { "scriptName": "仅显示", "findRegex": "a", "markdownOnly": true },
                { "scriptName": "仅提示词", "findRegex": "b", "promptOnly": true },
                { "scriptName": "两层", "findRegex": "c" },
                { "scriptName": "有深度", "findRegex": "d", "minDepth": 2, "maxDepth": 5 }
              ]
            }
            """.trimIndent()
        )

        val regexes = TavernRegexScriptImporter.parseFromJson(raw).associateBy { it.name }

        assertTrue("仅显示 → visualOnly", regexes.getValue("仅显示").visualOnly)
        assertFalse(regexes.getValue("仅显示").promptOnly)
        // 模型补了 promptOnly 之后，「仅提示词」不再退化成"两层生效"
        assertTrue("仅提示词 → promptOnly", regexes.getValue("仅提示词").promptOnly)
        assertFalse(regexes.getValue("仅提示词").visualOnly)
        assertFalse(regexes.getValue("两层").visualOnly)
        assertFalse(regexes.getValue("两层").promptOnly)
        // 深度过滤也一并落地
        assertEquals(2, regexes.getValue("有深度").minDepth)
        assertEquals(5, regexes.getValue("有深度").maxDepth)
        assertEquals("没写深度的脚本按 0 = 不设限", 0, regexes.getValue("两层").minDepth)
    }

    @Test
    fun `disabled script is imported but stays off`() {
        val raw = json(
            """
            {
              "regex_scripts": [
                { "scriptName": "停用的", "findRegex": "a", "disabled": true }
              ]
            }
            """.trimIndent()
        )

        val regex = TavernRegexScriptImporter.parseFromJson(raw).single()
        assertFalse(regex.enabled)
    }

    // ---- 去重与容错 ----

    @Test
    fun `same script in both data and top level is imported once`() {
        val card = json(
            """
            {
              "regex_scripts": [
                { "scriptName": "同一条", "findRegex": "a", "replaceString": "b" }
              ],
              "data": {
                "extensions": {
                  "regex_scripts": [
                    { "scriptName": "同一条", "findRegex": "a", "replaceString": "b" }
                  ]
                }
              }
            }
            """.trimIndent()
        )

        assertEquals(1, TavernRegexScriptImporter.parseFromJson(card).size)
    }

    @Test
    fun `merging twice does not duplicate imported regexes`() {
        val preset = json(
            """
            {
              "extensions": {
                "regex_scripts": [
                  { "scriptName": "状态栏", "findRegex": "<s>", "replaceString": "" }
                ]
              }
            }
            """.trimIndent()
        )

        val first = TavernRegexScriptImporter.mergeInto(Assistant(name = "助手"), preset)
        assertEquals(1, first.imported)

        val second = TavernRegexScriptImporter.mergeInto(first.assistant, preset)
        assertEquals("重复导入不应叠加", 0, second.imported)
        assertEquals(1, second.assistant.regexes.size)
    }

    @Test
    fun `junk scripts are skipped without throwing`() {
        val raw = json(
            """
            {
              "regex_scripts": [
                "不是对象",
                42,
                { "findRegex": "缺少名字" },
                { "scriptName": "缺少匹配式" },
                { "scriptName": "匹配式为空", "findRegex": "   " },
                { "scriptName": "正常", "findRegex": "ok" }
              ]
            }
            """.trimIndent()
        )

        val parsed = TavernRegexScriptImporter.parseFromJson(raw)
        assertEquals(1, parsed.size)
        assertEquals("正常", parsed.single().name)
    }

    @Test
    fun `regex scripts container of a wrong type is ignored`() {
        val raw = json("""{ "extensions": { "regex_scripts": "不是数组" } }""")

        assertTrue(TavernRegexScriptImporter.parseFromJson(raw).isEmpty())
        assertEquals(0, TavernRegexScriptImporter.mergeInto(Assistant(name = "助手"), raw).imported)
    }
}
