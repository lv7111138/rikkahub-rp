package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.ai.macros.InMemoryMacroVars
import me.rerere.rikkahub.data.ai.macros.MacroContext
import me.rerere.rikkahub.data.ai.macros.MacroEngine
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.PlaceholderCtx
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.export.TavernRegexScriptImporter
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.assembleMainPrompt
import me.rerere.rikkahub.data.model.buildExampleMessages
import me.rerere.rikkahub.data.model.tavernGreetings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * 角色卡结构化字段（`Assistant.tavernData`）的行为单测。
 *
 * 覆盖任务要求的六项：
 * 1. V1 / V2 / V3 各一例；
 * 2. PNG 内嵌 base64（最小假 PNG 头 + tEXt 里的 `chara:` 块）；
 * 3. 内嵌 `character_book` 与 `regex_scripts` 的条数断言；
 * 4. 老数据（没有 `tavernData`）的取值回退；
 * 5. 访问器 tavernData 优先（系统提示词 / 问候列表 / 示例对话切分）；
 * 6. 宏引擎角色卡宏真的取到值（`{{description}}` 等不再是空串）。
 */
class TavernCardDataParserTest {

    // ==================== 1. V2 / V3 / V1 ====================

    private val v2Card = """
        {
          "spec": "chara_card_v2",
          "spec_version": "2.0",
          "talkativeness": 0.7,
          "data": {
            "name": "白鸦",
            "description": "银发的守夜人，话少。",
            "personality": "冷静、克制、护短",
            "scenario": "雨夜的灯塔。",
            "first_mes": "你来了。",
            "mes_example": "<START>\n旅人: 你好\n白鸦: 嗯。",
            "system_prompt": "只回中文。",
            "creator_notes": "作者备注：别改设定。",
            "post_history_instructions": "保持冷淡。",
            "alternate_greetings": ["(沉默)", "灯灭了。"],
            "tags": ["奇幻", "雨夜"],
            "creator": "someone",
            "character_version": "1.2",
            "avatar": "https://example.com/a.png",
            "extensions": {
              "depth_prompt": { "prompt": "别 OOC。", "depth": 2, "role": "user" },
              "regex_scripts": [
                { "scriptName": "隐藏状态栏", "findRegex": "<status>.*?</status>", "replaceString": "", "placement": [2] },
                { "scriptName": "润色", "findRegex": "\\s+", "replaceString": " ", "placement": [1, 2] }
              ]
            },
            "character_book": {
              "name": "灯塔世界书",
              "description": "灯塔设定",
              "entries": [
                {
                  "id": 0, "keys": ["灯塔"], "secondary_keys": ["夜"], "comment": "灯塔", "content": "灯塔在海边。",
                  "constant": false, "position": "after_char", "insertion_order": 120, "depth": 4, "role": "system",
                  "extensions": { "match_whole_words": true, "outlet_name": "outlet-a" }
                },
                { "id": 1, "keys": [], "content": "常驻设定：风很大。", "constant": true }
              ]
            }
          }
        }
    """.trimIndent()

    @Test
    fun `V2 卡片按字段映射解析`() {
        val data = TavernCardDataParser.parseText(v2Card)
        assertNotNull(data)
        requireNotNull(data)

        assertEquals("chara_card_v2", data.spec)
        assertEquals("2.0", data.specVersion)
        assertEquals("白鸦", data.name)
        assertEquals("银发的守夜人，话少。", data.description)
        assertEquals("冷静、克制、护短", data.personality)
        assertEquals("雨夜的灯塔。", data.scenario)
        assertEquals("你来了。", data.firstMessage)
        assertEquals("<START>\n旅人: 你好\n白鸦: 嗯。", data.mesExample)
        assertEquals("只回中文。", data.systemPrompt)
        assertEquals("作者备注：别改设定。", data.creatorNotes)
        assertEquals("保持冷淡。", data.postHistoryInstructions)
        assertEquals(listOf("(沉默)", "灯灭了。"), data.alternateGreetings)
        assertEquals(listOf("奇幻", "雨夜"), data.tags)
        assertEquals("someone", data.creator)
        assertEquals("1.2", data.characterVersion)

        // 官方深度提示
        assertEquals("别 OOC。", data.depthPrompt)
        assertEquals(2, data.depthPromptDepth)
        assertEquals("user", data.depthPromptRole)

        // 顶层 talkativeness 并按源仓库做法并进 extensions（无损原文仍在 extensionsRaw）
        assertEquals("0.7", data.extensions["talkativeness"])
        assertTrue(data.extensionsRaw.contains("talkativeness"))
    }

    private val v3Card = """
        {
          "spec": "chara_card_v3",
          "spec_version": "3.0",
          "data": {
            "name": "灰烬",
            "description": "d",
            "personality": "p",
            "scenario": "s",
            "first_mes": "f",
            "mes_example": "m",
            "system_prompt": "sp",
            "creator_notes": "cn",
            "post_history_instructions": "phi",
            "alternate_greetings": ["g1"],
            "group_only_greetings": ["gg1", "gg2"],
            "tags": ["t1"],
            "creator": "c",
            "character_version": "9",
            "nickname": "小灰",
            "creator_notes_multilingual": { "zh": "备注" },
            "source": ["https://example.com/card"],
            "creation_date": 1700000000,
            "modification_date": "1700000001",
            "assets": [ { "type": "image", "name": "立绘", "uri": "embeded://a.png", "ext": "png" } ],
            "extensions": { "depth_prompt": { "prompt": "dp", "depth": 6, "role": "assistant" } },
            "character_book": { "name": "书", "entries": [ { "id": 0, "keys": ["k"], "content": "v" } ] }
          }
        }
    """.trimIndent()

    @Test
    fun `V3 卡片额外解析 v3 独有字段`() {
        val data = TavernCardDataParser.parseText(v3Card)
        assertNotNull(data)
        requireNotNull(data)

        assertEquals("chara_card_v3", data.spec)
        assertEquals("3.0", data.specVersion)
        assertEquals("灰烬", data.name)
        assertEquals("小灰", data.nickname)
        assertEquals(listOf("gg1", "gg2"), data.groupOnlyGreetings)
        assertEquals(listOf("https://example.com/card"), data.source)
        assertTrue(data.creatorNotesMultilingual.contains("备注"))
        assertEquals("1700000000", data.creationDate)
        assertEquals("\"1700000001\"", data.modificationDate)
        assertEquals(1, data.assets.size)
        assertEquals("image", data.assets.first().type)
        assertEquals("embeded://a.png", data.assets.first().uri)
        assertEquals("dp", data.depthPrompt)
        assertEquals(6, data.depthPromptDepth)
        assertEquals("assistant", data.depthPromptRole)
        assertEquals(1, data.embeddedBook?.entries?.size)
        // v3 的 extensionsRaw 就是 data.extensions 原文
        assertTrue(data.extensionsRaw.contains("depth_prompt"))
    }

    @Test
    fun `V1 平铺卡片按 flattenV1Card 的字段清单解析`() {
        // 注：V1 的世界书字段名在源仓库里写作 `character_embdings`（少一个 e，照抄），
        // 拼写正确的 `character_embeddings` 不会被认成世界书——这是源仓库既有行为，本移植不改。
        val v1Card = """
            {
              "name": "旧卡",
              "description": "老描述",
              "personality": "老性格",
              "scenario": "老场景",
              "first_mes": "老开场白",
              "mes_example": "<START>\n{{user}}: hi",
              "system_prompt": "老系统词",
              "creator": "old",
              "creator_notes": "老备注",
              "character_version": "0.1",
              "tags": ["旧"],
              "post_history_instructions": "老后指令",
              "alternate_greetings": ["备1"],
              "character_embeddings": [ { "keys": ["k"], "content": "拼写正确、源仓库不认" } ],
              "character_embdings": { "name": "V1 书", "entries": [ { "keys": ["k"], "content": "V1 条目", "comment": "条目" } ] }
            }
        """.trimIndent()

        val data = TavernCardDataParser.parseText(v1Card)
        assertNotNull(data)
        requireNotNull(data)

        assertEquals("chara_card_v1", data.spec)
        assertEquals("旧卡", data.name)
        assertEquals("老描述", data.description)
        assertEquals("老性格", data.personality)
        assertEquals("老场景", data.scenario)
        assertEquals("老开场白", data.firstMessage)
        assertEquals("老系统词", data.systemPrompt)
        assertEquals("老备注", data.creatorNotes)
        assertEquals("old", data.creator)
        assertEquals("0.1", data.characterVersion)
        assertEquals(listOf("旧"), data.tags)
        assertEquals(listOf("备1"), data.alternateGreetings)
        assertEquals("老后指令", data.postHistoryInstructions)
        // V1 的 character_embdings 被解析成内嵌世界书（只有一条：拼写正确的那个字段不算）
        assertEquals(1, data.embeddedBook?.entries?.size)
        assertEquals("V1 条目", data.embeddedBook?.entries?.first()?.content)
    }

    // ==================== 2. PNG 内嵌 base64 ====================

    @Test
    fun `PNG 内嵌 base64 角色卡解析`() {
        val pngBytes = fakePngWithCardChunk(v2Card)
        val json = TavernCardPng.extractCardJson(pngBytes)
        assertNotNull(json)
        val data = TavernCardDataParser.parseText(requireNotNull(json))
        assertNotNull(data)
        assertEquals("白鸦", data?.name)
        assertEquals("雨夜的灯塔。", data?.scenario)
        assertEquals(2, data?.embeddedBook?.entries?.size)
    }

    // ==================== 3. 内嵌世界书 / regex_scripts ====================

    @Test
    fun `内嵌 character_book 条数与条目字段映射`() {
        val data = requireNotNull(TavernCardDataParser.parseText(v2Card))
        val book = requireNotNull(data.embeddedBook)
        assertEquals("灯塔世界书", book.name)
        assertEquals("灯塔设定", book.description)
        assertEquals(2, book.entries.size)

        val first = book.entries.first()
        assertEquals(0, first.id)
        assertEquals(listOf("灯塔"), first.keys)
        assertEquals(listOf("夜"), first.secondaryKeys)
        assertEquals("灯塔在海边。", first.content)
        assertEquals(1, first.position) // after_char
        assertEquals(120, first.priority) // insertion_order
        assertEquals(4, first.depth)
        assertEquals("system", first.role)
        assertEquals(true, first.matchWholeWords)
        assertEquals("outlet-a", first.outletName)
        // 导入条目一律默认关闭（源仓库同款）
        assertEquals(true, first.disable)

        val second = book.entries[1]
        assertEquals(true, second.constant)
        assertTrue(second.keys.isEmpty())
    }

    @Test
    fun `regex_scripts 条数在 extensionsRaw 里无损保留`() {
        val json = Json.parseToJsonElement(v2Card).jsonObject
        val data = requireNotNull(TavernCardDataParser.parse(json))

        val raw = Json.parseToJsonElement(data.extensionsRaw).jsonObject
        val scripts = raw["regex_scripts"] as JsonArray
        assertEquals(2, scripts.size)

        // 与目标仓库既有的正则导入路径同源（同一份 JSON 抽到的脚本条数一致）
        assertEquals(2, TavernRegexScriptImporter.parseFromJson(json).size)
    }

    @Test
    fun `非酒馆卡不产生结构字段`() {
        val fengyue = Json.parseToJsonElement(
            """{ "ttl": "风月角色", "desc": "<html></html>", "pre_pt": "前置词" }"""
        ).jsonObject
        assertNull(TavernCardDataParser.parse(fengyue))

        val conversation = Json.parseToJsonElement(
            """{ "character_name": "导出角色", "messages": [ { "role": "assistant", "content": "hi" } ] }"""
        ).jsonObject
        assertNull(TavernCardDataParser.parse(conversation))
    }

    // ==================== 4. 摊平结果不变 + 老数据回退 ====================

    @Test
    fun `applyTo 只填 tavernData 不改摊平结果`() {
        val json = Json.parseToJsonElement(v2Card).jsonObject
        val flat = Assistant(name = "白鸦", systemPrompt = "摊平后的提示词", presetMessages = emptyList())

        val filled = TavernCardDataParser.applyTo(flat, json)
        assertEquals("摊平后的提示词", filled.systemPrompt)
        assertEquals(flat.presetMessages, filled.presetMessages)
        assertEquals("白鸦", filled.tavernData?.name)
    }

    @Test
    fun `老数据没有 tavernData 时访问器回退到既有字段`() {
        val legacy = Assistant(name = "老助手", systemPrompt = "老的系统提示词")
        assertNull(legacy.tavernData)

        assertEquals("老的系统提示词", legacy.assembleMainPrompt())
        assertTrue(legacy.tavernGreetings().isEmpty())
        assertTrue(legacy.buildExampleMessages(userName = "旅人").isEmpty())
    }

    @Test
    fun `访问器在 tavernData 存在时优先取角色卡字段`() {
        val data = requireNotNull(TavernCardDataParser.parseText(v2Card))
        val assistant = Assistant(name = "白鸦", systemPrompt = "摊平后的提示词").copy(tavernData = data)

        // 卡里有原始 system_prompt → 用它，而不是摊平后的长提示词
        assertEquals("只回中文。", assistant.assembleMainPrompt())
        // 问候列表：第 0 条 first_mes，之后是 alternate_greetings
        assertEquals(listOf("你来了。", "(沉默)", "灯灭了。"), assistant.tavernGreetings())

        // 示例对话切分：<START> 分块 + {{user}}:/{{char}}: 前缀切分
        val examples = assistant.buildExampleMessages(userName = "旅人")
        assertEquals(2, examples.size)
        assertEquals("你好", examples[0].parts.joinToString("") { part ->
            (part as? me.rerere.ai.ui.UIMessagePart.Text)?.text.orEmpty()
        })
        assertEquals("嗯。", examples[1].parts.joinToString("") { part ->
            (part as? me.rerere.ai.ui.UIMessagePart.Text)?.text.orEmpty()
        })

        // 卡里没写 system_prompt 时回退到摊平结果（不因为 tavernData 存在就把主提示词弄空）
        val noSystemPrompt = assistant.copy(tavernData = data.copy(systemPrompt = ""))
        assertEquals("摊平后的提示词", noSystemPrompt.assembleMainPrompt())
    }

    // ==================== 5. 宏引擎接线 ====================

    private fun engine(): MacroEngine = MacroEngine(DefaultPlaceholderProvider.placeholders, InMemoryMacroVars)

    private fun macroCtx(assistant: Assistant): MacroContext = MacroContext(
        placeholder = PlaceholderCtx(
            context = null,
            settingsStore = null,
            settings = Settings(),
            model = Model(modelId = "model-1", displayName = "测试模型"),
            assistant = assistant,
        ),
    )

    @Test
    fun `宏引擎从 tavernData 取到角色卡字段`() {
        val data = requireNotNull(TavernCardDataParser.parseText(v2Card))
        val assistant = Assistant(name = "白鸦", systemPrompt = "摊平后的提示词").copy(tavernData = data)
        val ctx = macroCtx(assistant)
        val macro = engine()

        assertEquals("银发的守夜人，话少。", macro.substitute("{{description}}", ctx))
        assertEquals("银发的守夜人，话少。", macro.substitute("{{charDescription}}", ctx))
        assertEquals("冷静、克制、护短", macro.substitute("{{personality}}", ctx))
        assertEquals("雨夜的灯塔。", macro.substitute("{{scenario}}", ctx))
        assertEquals(data.mesExample, macro.substitute("{{mesExamples}}", ctx))
        assertEquals("保持冷淡。", macro.substitute("{{jailbreak}}", ctx))
        assertEquals("别 OOC。", macro.substitute("{{charDepthPrompt}}", ctx))
        assertEquals("作者备注：别改设定。", macro.substitute("{{creatorNotes}}", ctx))
        assertEquals("someone", macro.substitute("{{creator}}", ctx))
        assertEquals("1.2", macro.substitute("{{charVersion}}", ctx))
        assertEquals("1.2", macro.substitute("{{version}}", ctx))
        // 主提示词：卡里的 system_prompt 优先
        assertEquals("只回中文。", macro.substitute("{{charPrompt}}", ctx))
        assertEquals("只回中文。", macro.substitute("{{systemPrompt}}", ctx))
        // 开场白：first_mes / alternate_greetings[N-1]
        assertEquals("你来了。", macro.substitute("{{firstMessage}}", ctx))
        assertEquals("(沉默)", macro.substitute("{{greeting::1}}", ctx))
        assertEquals("灯灭了。", macro.substitute("{{greeting::2}}", ctx))
    }

    @Test
    fun `宏引擎在老数据上保持原行为`() {
        val legacy = Assistant(
            name = "老助手",
            systemPrompt = "老的系统提示词",
            presetMessages = listOf(me.rerere.ai.ui.UIMessage.assistant("老开场白")),
        )
        val ctx = macroCtx(legacy)
        val macro = engine()

        // 角色卡宏仍为空串（宏被识别，不会把 {{...}} 留在提示词里）
        assertEquals("", macro.substitute("{{description}}", ctx))
        assertEquals("", macro.substitute("{{mesExamples}}", ctx))
        // 主提示词 / 开场白回退到既有字段
        assertEquals("老的系统提示词", macro.substitute("{{charPrompt}}", ctx))
        assertEquals("老开场白", macro.substitute("{{firstMessage}}", ctx))
    }

    // ==================== 工具：最小假 PNG ====================

    /**
     * 拼一张只有块结构、没有真实像素的 PNG：
     * `签名 + IHDR + tEXt("chara\0<base64>") + IEND`。
     *
     * `TavernCardPng` 按块长扫块、不校验 CRC，所以 CRC 位可以留空。
     */
    private fun fakePngWithCardChunk(cardJson: String): ByteArray {
        val signature = byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
        )
        val ihdr = ByteArray(13).also {
            // width = 1, height = 1, bitDepth = 8, colorType = 6, 其余 0
            it[7] = 1
            it[11] = 1
            it[9] = 6
        }
        val base64 = Base64.getEncoder().encodeToString(cardJson.toByteArray(Charsets.UTF_8))
        val textData = "chara".toByteArray(Charsets.ISO_8859_1) +
            byteArrayOf(0) +
            base64.toByteArray(Charsets.ISO_8859_1)

        return signature +
            pngChunk("IHDR", ihdr) +
            pngChunk("tEXt", textData) +
            pngChunk("IEND", ByteArray(0))
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val length = data.size
        val chunk = ByteArray(12 + length)
        chunk[0] = (length ushr 24).toByte()
        chunk[1] = (length ushr 16).toByte()
        chunk[2] = (length ushr 8).toByte()
        chunk[3] = length.toByte()
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        typeBytes.copyInto(chunk, 4)
        data.copyInto(chunk, 8)
        // 剩下 4 字节 CRC：解析器不校验，留 0
        return chunk
    }
}
