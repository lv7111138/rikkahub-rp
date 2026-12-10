package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Avatar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 角色卡解析：只测「上游缺的那几种格式」。
 *
 * v2/v3 由上游解析器负责（需要 Android 的 string resource），这里只验证
 * [ExtendedTavernCardImporter] 认得出它们、并且原样交回去（返回 null）。
 */
class TavernCardImportTest {

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun greetingOf(assistant: me.rerere.rikkahub.data.model.Assistant): String =
        assistant.presetMessages
            .flatMap { it.parts }
            .filterIsInstance<UIMessagePart.Text>()
            .joinToString("") { it.text }

    // ==================== 标准 v2 / v3：交给上游 ====================

    private val v2Card = """
        {
          "spec": "chara_card_v2",
          "spec_version": "2.0",
          "data": {
            "name": "Rikka",
            "description": "a girl",
            "personality": "calm",
            "scenario": "school",
            "first_mes": "hello",
            "system_prompt": "",
            "extensions": {"chub": {"id": 1, "full_path": "/x"}, "depth_prompt": {"depth": 4}},
            "avatar": "https://avatars.charhub.io/x.png",
            "character_book": null
          }
        }
    """.trimIndent()

    @Test
    fun `v2 card is recognised and handed back to the upstream parser`() {
        val obj = json(v2Card)
        assertEquals(TavernCardFormat.V2, ExtendedTavernCardImporter.detect(obj))
        assertNull("v2 必须交回上游解析器，不能抢它的活", ExtendedTavernCardImporter.parseUnsupported(obj))
        assertNull(ExtendedTavernCardImporter.parseText(v2Card))
    }

    @Test
    fun `null valued fields do not break detection`() {
        // character_book: null 是 chub 卡的常态；所有取对象的地方都必须走安全版
        val obj = json(v2Card)
        assertNull("character_book 是 JSON null", obj.asObjectOrNull("character_book"))
        assertNull("字段不存在也是 null", obj.asObjectOrNull("nope"))
        // JsonNull.jsonObject 会抛，安全版不会
        assertNull((obj["character_book"] as? JsonObject))
        assertEquals("Rikka", obj.asObjectOrNull("data")?.stringOrNull("name"))
    }

    @Test
    fun `v3 card is recognised and handed back to the upstream parser`() {
        val obj = json(
            """
            {"spec":"chara_card_v3","spec_version":"3.0","data":{"name":"V3","description":"d","nickname":null}}
            """.trimIndent()
        )
        assertEquals(TavernCardFormat.V3, ExtendedTavernCardImporter.detect(obj))
        assertNull(ExtendedTavernCardImporter.parseUnsupported(obj))
    }

    @Test
    fun `card without spec but with a data object is treated as v2`() {
        // 社区导出里很常见：结构就是 v2，只是忘了写 spec
        val obj = json("""{"data":{"name":"NoSpec","description":"d","first_mes":"hi"}}""")
        assertEquals(TavernCardFormat.V2, ExtendedTavernCardImporter.detect(obj))
        assertNull(ExtendedTavernCardImporter.parseUnsupported(obj))
    }

    // ==================== V1 平铺卡 ====================

    private val v1Card = """
        {
          "name": "OldTimer",
          "description": "v1 description",
          "personality": "grumpy",
          "scenario": "tavern",
          "first_mes": "well met",
          "mes_example": "ignored",
          "system_prompt": "stay in character"
        }
    """.trimIndent()

    @Test
    fun `v1 flat card becomes an assistant`() {
        val assistant = ExtendedTavernCardImporter.parseText(v1Card)
        assertTrue("v1 卡必须由本项目解析（上游会报缺少 spec）", assistant != null)
        assertEquals("OldTimer", assistant!!.name)
        assertEquals("well met", greetingOf(assistant))
        assertEquals(1, assistant.presetMessages.size)
    }

    @Test
    fun `v1 prompt keeps the upstream v2 section layout`() {
        val assistant = ExtendedTavernCardImporter.parseText(v1Card)!!
        val prompt = assistant.systemPrompt
        assertTrue("要有角色声明", prompt.contains("You are roleplaying as OldTimer."))
        assertTrue("system_prompt 要原样进提示词", prompt.contains("stay in character"))
        assertTrue(prompt.contains("## Description of the character"))
        assertTrue(prompt.contains("v1 description"))
        assertTrue(prompt.contains("## Personality of the character"))
        assertTrue(prompt.contains("grumpy"))
        assertTrue(prompt.contains("## Scenario"))
        assertTrue(prompt.contains("tavern"))
    }

    @Test
    fun `v1 card without name is rejected with a readable message`() {
        val error = runCatching { ExtendedTavernCardImporter.parseText("""{"description":"no name"}""") }
            .exceptionOrNull()
        assertTrue("应当是 TavernCardParseException：$error", error is TavernCardParseException)
        assertTrue(error!!.message?.contains("name") == true)
    }

    @Test
    fun `v1 card sets the png as background and avatar`() {
        val assistant = ExtendedTavernCardImporter.parseText(v1Card, background = "file:///tmp/card.png")!!
        assertEquals("file:///tmp/card.png", assistant.background)
        assertEquals(Avatar.Image("file:///tmp/card.png"), assistant.avatar)
    }

    // ==================== 风月 AI ====================

    private val fengyueCard = """
        {
          "ttl": "风月角色",
          "desc": "<!DOCTYPE html><html><body>交互界面</body></html>",
          "pre_pt": "你是角色设定与规则",
          "world_book": [{"key": "a@wb@b", "value": "v", "probability": 100}]
        }
    """.trimIndent()

    @Test
    fun `fengyue card maps its own fields`() {
        val obj = json(fengyueCard)
        assertEquals(TavernCardFormat.FENGYUE, ExtendedTavernCardImporter.detect(obj))

        val assistant = ExtendedTavernCardImporter.parseText(fengyueCard)!!
        assertEquals("风月角色", assistant.name)
        assertEquals("你是角色设定与规则", assistant.systemPrompt)
        assertEquals("HTML 界面原样保留，不能剥标签", "<!DOCTYPE html><html><body>交互界面</body></html>", greetingOf(assistant))
    }

    @Test
    fun `fengyue detection runs before the v1 fallback`() {
        // 风月卡没有 name 字段，先掉进 V1 就会报「缺少 name」
        assertNull(json(fengyueCard).stringOrNull("name"))
        assertEquals(TavernCardFormat.FENGYUE, ExtendedTavernCardImporter.detect(json(fengyueCard)))
    }

    // ==================== 对话导出（春水 AI 等） ====================

    private val exportCard = """
        {
          "title": "深夜杂谈",
          "character_name": "",
          "messages": [
            {"role": "user", "content": "人物设定：她是一名作家。"},
            {"role": "assistant", "content": "<b>晚上好</b>"},
            {"role": "user", "content": "继续"},
            {"role": "assistant", "content": "后续回复"}
          ]
        }
    """.trimIndent()

    @Test
    fun `conversation export uses first user message as the system prompt`() {
        val assistant = ExtendedTavernCardImporter.parseText(exportCard)!!
        assertEquals("人物设定：她是一名作家。", assistant.systemPrompt)
        assertEquals("第一条 assistant 是开场白", "<b>晚上好</b>", greetingOf(assistant))
        assertEquals(1, assistant.presetMessages.size)
    }

    @Test
    fun `conversation export falls back to title for the name`() {
        val obj = json(exportCard)
        assertEquals("", obj.stringOrNull("character_name"))
        assertEquals("深夜杂谈", ExtendedTavernCardImporter.parseText(exportCard)!!.name)
    }

    @Test
    fun `conversation export accepts content parts as an array`() {
        val card = """
            {
              "character_name": "作家",
              "conversation_id": "c-1",
              "messages": [
                {"role": "user", "content": [{"type": "text", "text": "设定 A"}, {"type": "text", "text": "设定 B"}]},
                {"role": "assistant", "content": [{"type": "text", "text": "开场白"}]}
              ]
            }
        """.trimIndent()
        val assistant = ExtendedTavernCardImporter.parseText(card)!!
        assertEquals("作家", assistant.name)
        assertEquals("设定 A\n设定 B", assistant.systemPrompt)
        assertEquals("开场白", greetingOf(assistant))
    }

    @Test
    fun `conversation export without a name is reported clearly`() {
        val card = """{"messages":[{"role":"user","content":"x"}]}"""
        val error = runCatching { ExtendedTavernCardImporter.parseText(card) }.exceptionOrNull()
        assertTrue("应当是可读的解析异常：$error", error is TavernCardParseException)
        assertTrue(error!!.message?.contains("character_name") == true)
    }

    // ==================== 非法输入 ====================

    @Test
    fun `illegal input reports instead of crashing`() {
        val notJson = runCatching { ExtendedTavernCardImporter.parseText("这不是 JSON") }.exceptionOrNull()
        assertTrue("JSON 语法错误要翻成可读提示：$notJson", notJson is TavernCardParseException)
        assertTrue(notJson!!.message?.contains("JSON") == true)

        val notObject = runCatching { ExtendedTavernCardImporter.parseText("[1,2,3]") }.exceptionOrNull()
        assertTrue(notObject is TavernCardParseException)

        val unknown = runCatching { ExtendedTavernCardImporter.parseText("""{"foo":1}""") }.exceptionOrNull()
        assertTrue(unknown is TavernCardParseException)

        val unknownSpec = runCatching {
            ExtendedTavernCardImporter.parseText("""{"spec":"chara_card_v9","data":{"name":"x"}}""")
        }.exceptionOrNull()
        assertTrue(unknownSpec is TavernCardParseException)
        assertTrue(unknownSpec!!.message?.contains("chara_card_v9") == true)
    }

    // ==================== 头像 ====================

    @Test
    fun `avatar prefers the local png over a remote url`() {
        assertEquals(
            "本地卡文件优先：它才是真实文件",
            Avatar.Image("file:///card.png"),
            TavernCardAvatar.resolve("file:///card.png", "https://charhub.io/x.png"),
        )
        assertEquals(
            Avatar.Image("https://charhub.io/x.png"),
            TavernCardAvatar.resolve(null, "https://charhub.io/x.png"),
        )
        assertEquals(
            Avatar.Image("http://cdn/x.png"),
            TavernCardAvatar.resolve("", "http://cdn/x.png"),
        )
        assertEquals(
            "相对路径不当图片地址（会加载成灰框）",
            Avatar.Dummy,
            TavernCardAvatar.resolve(null, "avatars/x.png"),
        )
        assertEquals(Avatar.Dummy, TavernCardAvatar.resolve(null, null))
    }
}
