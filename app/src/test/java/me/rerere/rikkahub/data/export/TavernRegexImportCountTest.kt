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

/**
 * 正则导入的「条数 + 关键字段」对照表。
 *
 * 目标仓库的正则解析器是 [TavernRegexScriptImporter]（对应源仓库
 * `data/export/ExportSerializer.kt` 里的 `SillyTavernRegexImporter.parse` / `parseFromPreset`），
 * 这里按源仓库的输入形状分别断言条目数，确认一份 JSON 里的脚本**一条都不丢、也不重复**。
 */
class TavernRegexImportCountTest {

    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private val twoScripts = """
        [
          {
            "scriptName": "状态栏",
            "findRegex": "<status>([\\s\\S]*?)<\\/status>",
            "replaceString": "［状态］${'$'}1",
            "placement": [2],
            "disabled": false,
            "markdownOnly": false,
            "promptOnly": false
          },
          {
            "scriptName": "对 AI 隐藏拼音",
            "findRegex": "<pinyin>([\\s\\S]*?)<\\/pinyin>",
            "replaceString": "",
            "placement": [1, 2],
            "disabled": true,
            "markdownOnly": false,
            "promptOnly": true
          }
        ]
    """.trimIndent()

    // ==================== 源仓库 parse 的输入形状：一段脚本数组 ====================

    @Test
    fun `raw script array keeps both scripts`() {
        val scripts = TavernRegexScriptImporter.parseScripts(Json.parseToJsonElement(twoScripts))
        assertEquals("脚本数组里 2 条都要进来", 2, scripts.size)

        val status = scripts.first { it.name == "状态栏" }
        assertEquals("<status>([\\s\\S]*?)<\\/status>", status.findRegex)
        assertEquals("［状态］\$1", status.replaceString)
        assertEquals(setOf(AssistantAffectScope.ASSISTANT), status.affectingScope)
        assertTrue(status.enabled)
        assertFalse("markdownOnly=false → 两层都生效", status.visualOnly)

        val hidden = scripts.first { it.name == "对 AI 隐藏拼音" }
        assertEquals(setOf(AssistantAffectScope.USER, AssistantAffectScope.ASSISTANT), hidden.affectingScope)
        assertFalse("disabled:true → 导入但保持关闭", hidden.enabled)
        assertFalse("promptOnly 在本项目没有单独开关位，退化为两层生效", hidden.visualOnly)
    }

    // ==================== 预设：extensions.regex_scripts ====================

    @Test
    fun `preset extensions regex_scripts are all imported`() {
        val preset = json(
            """
            {
              "name": "Reborn",
              "temperature": 0.9,
              "extensions": { "regex_scripts": $twoScripts }
            }
            """.trimIndent()
        )
        assertEquals("预设里的 2 条正则都要进来", 2, TavernRegexScriptImporter.parseFromJson(preset).size)

        val merged = TavernRegexScriptImporter.mergeInto(Assistant(name = "预设助手"), preset)
        assertEquals(2, merged.imported)
        assertEquals(2, merged.assistant.regexes.size)
    }

    // ==================== 角色卡：data.extensions.regex_scripts ====================

    @Test
    fun `card data extensions regex_scripts are imported`() {
        val card = json(
            """
            {
              "spec": "chara_card_v2",
              "data": {
                "name": "角色",
                "extensions": { "regex_scripts": $twoScripts }
              }
            }
            """.trimIndent()
        )
        val scripts = TavernRegexScriptImporter.parseFromJson(card)
        assertEquals(2, scripts.size)
        assertEquals("状态栏", scripts.first().name)
    }

    // ==================== 去重：同一份 JSON 里脚本出现在两处 ====================

    @Test
    fun `scripts present in two places are imported once`() {
        val duplicated = json(
            """
            {
              "regex_scripts": $twoScripts,
              "data": { "extensions": { "regex_scripts": $twoScripts } }
            }
            """.trimIndent()
        )
        assertEquals("顶层与 data 层重复的同一条脚本只留一条", 2, TavernRegexScriptImporter.parseFromJson(duplicated).size)
    }

    // ==================== 无效脚本不占条数 ====================

    @Test
    fun `invalid scripts are skipped`() {
        val broken = """
            [
              {"findRegex": "只有匹配式"},
              {"scriptName": "只有名字"},
              {"scriptName": "空匹配式", "findRegex": "   "},
              {"scriptName": "只作用于斜杠命令", "findRegex": "x", "placement": [3, 4, 5]},
              {"scriptName": "有效", "findRegex": "ok"}
            ]
        """.trimIndent()
        val scripts = TavernRegexScriptImporter.parseScripts(Json.parseToJsonElement(broken))
        assertEquals(1, scripts.size)
        assertEquals("有效", scripts.single().name)
    }

    @Test
    fun `non regex json imports nothing`() {
        assertEquals(0, TavernRegexScriptImporter.parseFromJson(json("""{"prompts":[]}""")).size)
        assertEquals(0, TavernRegexScriptImporter.parseFromJson(json("""{"entries":{}}""")).size)
        assertEquals(0, TavernRegexScriptImporter.mergeInto(Assistant(), json("""{"name":"角色"}""")).imported)
    }
}
