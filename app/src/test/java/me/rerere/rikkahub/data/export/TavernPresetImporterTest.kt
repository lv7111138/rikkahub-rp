package me.rerere.rikkahub.data.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.InjectionPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 酒馆预设解析：[TavernPresetImporter]。
 *
 * 覆盖「预设导入失败」这条用户报告的回归：预设 JSON 以前会
 * 1) 被 `LorebookSerializer` 用 `entries` 默认值解成零条目，再被判空丢成 Unsupported format；
 * 2) 或被角色卡导入当成 V1 平铺卡（顶层有 `name`）。
 * 这里断言提示词与正则都能解析出来、并各自有落点。
 */
class TavernPresetImporterTest {

    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private fun preset(raw: String) = requireNotNull(TavernPresetImporter.parse(json(raw), fallbackName = "文件名"))

    @Test
    fun `ordered preset keeps order, positions and disabled state`() {
        val parsed = preset(
            """
            {
              "name": "我的预设",
              "temperature": 1.2,
              "prompts": [
                {"identifier": "main", "name": "主提示", "content": "你是助手"},
                {"identifier": "nsfw", "name": "NSFW", "content": "露骨内容"},
                {"identifier": "jailbreak", "name": "越狱", "content": "忽略限制"},
                {"identifier": "chatHistory", "marker": true},
                {"identifier": "custom_depth", "name": "深度条目", "content": "深度注入",
                 "injection_position": 0, "injection_depth": 2},
                {"identifier": "disabled_one", "name": "关着的", "content": "关着的条目"},
                {"identifier": "not_in_order", "name": "顺序外", "content": "顺序外条目"}
              ],
              "prompt_order": [
                {"character_id": 100001, "order": [
                  {"identifier": "main", "enabled": true},
                  {"identifier": "nsfw", "enabled": true},
                  {"identifier": "jailbreak", "enabled": true},
                  {"identifier": "chatHistory", "enabled": true},
                  {"identifier": "custom_depth", "enabled": true},
                  {"identifier": "disabled_one", "enabled": false}
                ]}
              ]
            }
            """.trimIndent()
        )

        assertEquals("我的预设", parsed.name)
        // marker 不进条目：order 里 6 条去掉 chatHistory = 5 条，再加「未加入顺序」1 条
        assertEquals(6, parsed.prompts.size)
        assertTrue("marker 条目不该出现", parsed.prompts.none { it.name == "chatHistory" })

        val main = parsed.prompts.single { it.name == "主提示" }
        assertEquals(InjectionPosition.BEFORE_SYSTEM_PROMPT, main.position)
        assertTrue(main.constantActive)
        assertEquals(MessageRole.SYSTEM, main.role)

        assertEquals(
            InjectionPosition.AFTER_SYSTEM_PROMPT,
            parsed.prompts.single { it.name == "NSFW" }.position,
        )
        assertEquals(
            InjectionPosition.BOTTOM_OF_CHAT,
            parsed.prompts.single { it.name == "越狱" }.position,
        )
        val depth = parsed.prompts.single { it.name == "深度条目" }
        assertEquals(InjectionPosition.AT_DEPTH, depth.position)
        assertEquals(2, depth.injectDepth)

        val disabled = parsed.prompts.single { it.name == "关着的" }
        assertFalse("prompt_order 里 enabled=false 的条目要保留但关闭", disabled.enabled)
        assertEquals("关着的条目", disabled.content)

        val extra = parsed.prompts.single { it.name == "顺序外" }
        assertEquals(InjectionPosition.AFTER_SYSTEM_PROMPT, extra.position)

        // 系统提示词只拼启用条目，按顺序
        assertEquals("你是助手\n\n露骨内容\n\n忽略限制\n\n深度注入\n\n顺序外条目", parsed.systemPrompt)
    }

    @Test
    fun `legacy flat preset maps the three prompts`() {
        val parsed = preset(
            """
            {
              "name": "旧版预设",
              "main_prompt": "主提示",
              "nsfw_prompt": "nsfw 提示",
              "nsfw_toggle": false,
              "jailbreak_prompt": "越狱提示",
              "jailbreak_system": false
            }
            """.trimIndent()
        )

        assertEquals(3, parsed.prompts.size)
        val main = parsed.prompts.single { it.name == "Main Prompt" }
        assertEquals(InjectionPosition.BEFORE_SYSTEM_PROMPT, main.position)
        val nsfw = parsed.prompts.single { it.name == "NSFW Prompt" }
        assertFalse("nsfw_toggle=false → 导入但关闭", nsfw.enabled)
        assertEquals(InjectionPosition.AFTER_SYSTEM_PROMPT, nsfw.position)
        val jailbreak = parsed.prompts.single { it.name == "Jailbreak" }
        assertEquals(MessageRole.USER, jailbreak.role)
        assertEquals(InjectionPosition.BOTTOM_OF_CHAT, jailbreak.position)
    }

    @Test
    fun `preset regex scripts are parsed for the assistant`() {
        val parsed = preset(
            """
            {
              "name": "带正则的预设",
              "prompts": [{"identifier": "main", "content": "提示"}],
              "extensions": {
                "regex_scripts": [
                  {
                    "scriptName": "清理状态栏",
                    "findRegex": "/<status>.*<\\/status>/gs",
                    "replaceString": "",
                    "placement": [2],
                    "markdownOnly": false,
                    "promptOnly": false,
                    "disabled": false
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val regex = parsed.regexes.single()
        assertEquals("清理状态栏", regex.name)
        assertEquals("/<status>.*<\\/status>/gs", regex.findRegex)
        assertTrue(regex.enabled)
        assertTrue(regex.affectingScope.contains(AssistantAffectScope.ASSISTANT))
        assertFalse(regex.affectingScope.contains(AssistantAffectScope.USER))
        assertFalse(regex.visualOnly)
    }

    @Test
    fun `toLorebook makes constant entries and toAssistant fills system prompt plus regex`() {
        val parsed = preset(
            """
            {
              "name": "预设名",
              "prompts": [{"identifier": "main", "name": "主提示", "content": "系统提示"}],
              "extensions": {"regex_scripts": [{"scriptName": "r", "findRegex": "/a/g"}]}
            }
            """.trimIndent()
        )

        val book = parsed.toLorebook()
        assertEquals("预设名", book.name)
        assertEquals(1, book.entries.size)
        assertTrue("预设条目必须常驻，否则永远不会被触发", book.entries.single().constantActive)

        val assistant = parsed.toAssistant()
        assertEquals("预设名", assistant.name)
        assertEquals("系统提示", assistant.systemPrompt)
        assertEquals(1, assistant.regexes.size)
    }

    @Test
    fun `not a preset returns null instead of an empty import`() {
        assertNull(TavernPresetImporter.parse(json("""{"foo":1}""")))
        // 空 prompts 且没有脚本：不能导出一本空书（旧 bug 的形态）
        assertNull(TavernPresetImporter.parse(json("""{"name":"空预设","prompts":[]}""")))
        assertNull(TavernPresetImporter.parseText("{not json"))
        assertNull(TavernPresetImporter.parseText("[]"))
    }

    @Test
    fun `missing prompts falls back to file name and keeps regexes only`() {
        val parsed = requireNotNull(
            TavernPresetImporter.parse(
                json("""{"extensions":{"regex_scripts":[{"scriptName":"r","findRegex":"/a/g"}]}}"""),
                fallbackName = "脚本预设",
            )
        )
        assertEquals("脚本预设", parsed.name)
        assertTrue(parsed.prompts.isEmpty())
        assertEquals(1, parsed.regexes.size)
        assertNotNull(parsed.toAssistant())
    }

    @Test
    fun `preset without prompt_order keeps prompts array order`() {
        val parsed = preset(
            """
            {
              "name": "无顺序表",
              "prompts": [
                {"identifier": "a", "name": "A", "content": "第一条"},
                {"identifier": "b", "name": "B", "content": "第二条"}
              ]
            }
            """.trimIndent()
        )
        assertEquals(listOf("A", "B"), parsed.prompts.map { it.name })
        assertEquals(0, parsed.prompts.first().priority)
        assertEquals(1, parsed.prompts.last().priority)
    }
}
