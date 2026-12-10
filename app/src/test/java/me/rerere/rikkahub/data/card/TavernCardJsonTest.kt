package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import me.rerere.rikkahub.data.model.TavernCharacterData

/**
 * 导出 JSON → 用本仓库的导入解析器读回来：**字段一致**。
 *
 * 测试不手搓期望对象，而是先解析一份「真卡 JSON」拿到 `data`，再
 * `parse(buildV3(data))`，最后逐字段对账。这样断言的是真实往返，
 * 而不是「我以为导出长什么样」。
 *
 * 两处**导入端刻意归一化**，导出侧绕不过去，测试里显式处理：
 * - 世界书条目一律 `disable = true`（导入语义：卡里的条目默认关闭）；
 * - 条目的 `extensionsRaw` 会被导入端重新序列化（文本可能变长，语义不变）。
 */
class TavernCardJsonTest {

    /** 一份尽量「什么字段都有」的 V3 卡。 */
    private val cardJson = """
        {
          "spec": "chara_card_v3",
          "spec_version": "3.0",
          "data": {
            "name": "林青",
            "description": "描述正文",
            "personality": "性格",
            "scenario": "场景",
            "first_mes": "开场白",
            "mes_example": "<START>\n{{user}}: hi\n{{char}}: hello",
            "system_prompt": "系统提示词",
            "creator": "作者",
            "creator_notes": "作者备注",
            "character_version": "1.2.3",
            "post_history_instructions": "历史后指令",
            "tags": ["标签1", "标签2"],
            "alternate_greetings": ["备选1", "备选2"],
            "group_only_greetings": ["群聊开场"],
            "nickname": "小灯",
            "source": ["https://example.com/card"],
            "creation_date": 1700000000,
            "modification_date": 1700000001,
            "creator_notes_multilingual": {"zh": "备注"},
            "assets": [
              {"type": "image", "name": "封面", "uri": "assets/cover.png", "ext": "png"}
            ],
            "extensions": {
              "talkativeness": "0.5",
              "depth_prompt": {"prompt": "深度提示", "depth": 3, "role": "user"}
            },
            "character_book": {
              "name": "内嵌书",
              "description": "书的描述",
              "extensions": {"book_key": "1"},
              "entries": [
                {
                  "id": 0,
                  "keys": ["林青", "灯"],
                  "secondary_keys": ["夜"],
                  "comment": "条目零",
                  "content": "条目内容",
                  "constant": true,
                  "selective": true,
                  "selectiveLogic": 1,
                  "position": "after_char",
                  "order": 91,
                  "insertion_order": 91,
                  "disable": true,
                  "caseSensitive": true,
                  "useRegex": true,
                  "probability": 80,
                  "sticky": 2,
                  "cooldown": 3,
                  "delay": 1,
                  "scan_depth": 6,
                  "role": "assistant",
                  "group": "组A",
                  "group_weight": 70,
                  "group_override": true,
                  "depth": 5,
                  "matchWholeWords": true,
                  "excludeRecursion": true,
                  "preventRecursion": true,
                  "delayUntilRecursion": 2,
                  "useProbability": true,
                  "extensions": {
                    "position": 4,
                    "depth": 5,
                    "selectiveLogic": 1,
                    "role": "assistant",
                    "group": "组A",
                    "sticky": 2,
                    "cooldown": 3,
                    "delay": 1,
                    "match_whole_words": true,
                    "case_sensitive": true,
                    "exclude_recursion": true,
                    "prevent_recursion": true,
                    "delay_until_recursion": 2,
                    "scan_depth": 6,
                    "group_weight": 70,
                    "group_override": true,
                    "use_group_scoring": true,
                    "match_persona_description": true,
                    "match_character_description": true,
                    "match_character_personality": true,
                    "match_character_depth_prompt": true,
                    "match_scenario": true,
                    "match_creator_notes": true,
                    "ignore_budget": true,
                    "probability": 80,
                    "useProbability": true,
                    "vectorized": true,
                    "outlet_name": "出口",
                    "inclusion_group": "inc",
                    "automation_id": "auto",
                    "display_index": 3,
                    "display_position": 2,
                    "triggers": ["t1", "t2"]
                  }
                }
              ]
            }
          }
        }
    """.trimIndent()

    private fun parsed(): TavernCharacterData {
        val data = TavernCardDataParser.parseText(cardJson)
        assertNotNull("测试用的卡必须能解析", data)
        return data!!
    }

    private fun roundTripV3(data: TavernCharacterData): TavernCharacterData {
        val json = TavernCardJson.buildV3(data)
        val reparsed = TavernCardDataParser.parseText(json)
        assertNotNull("导出的 JSON 必须能被导入器读回来：$json", reparsed)
        return reparsed!!
    }

    /** 逐字段对账（`extensionsRaw` 见文件头说明，文本允许变化）。 */
    private fun assertSameCard(expected: TavernCharacterData, actual: TavernCharacterData) {
        assertEquals(expected.spec, actual.spec)
        assertEquals(expected.specVersion, actual.specVersion)
        assertEquals(expected.name, actual.name)
        assertEquals(expected.description, actual.description)
        assertEquals(expected.personality, actual.personality)
        assertEquals(expected.scenario, actual.scenario)
        assertEquals(expected.firstMessage, actual.firstMessage)
        assertEquals(expected.alternateGreetings, actual.alternateGreetings)
        assertEquals(expected.mesExample, actual.mesExample)
        assertEquals(expected.systemPrompt, actual.systemPrompt)
        assertEquals(expected.creator, actual.creator)
        assertEquals(expected.creatorNotes, actual.creatorNotes)
        assertEquals(expected.characterVersion, actual.characterVersion)
        assertEquals(expected.tags, actual.tags)
        assertEquals(expected.postHistoryInstructions, actual.postHistoryInstructions)
        assertEquals(expected.assets, actual.assets)
        assertEquals(expected.groupOnlyGreetings, actual.groupOnlyGreetings)
        assertEquals(expected.nickname, actual.nickname)
        assertEquals(expected.source, actual.source)
        assertEquals(expected.creationDate, actual.creationDate)
        assertEquals(expected.modificationDate, actual.modificationDate)
        assertEquals(expected.creatorNotesMultilingual, actual.creatorNotesMultilingual)
        assertEquals(expected.depthPrompt, actual.depthPrompt)
        assertEquals(expected.depthPromptDepth, actual.depthPromptDepth)
        assertEquals(expected.depthPromptRole, actual.depthPromptRole)
        // extensions 里有 depth_prompt 的原文（导入端把每个 key 摊成字符串），比结构而不是比文本
        assertEquals(
            Json.parseToJsonElement(jsonOf(expected.extensions)),
            Json.parseToJsonElement(jsonOf(actual.extensions)),
        )
        assertSameBook(expected, actual)
    }

    private fun jsonOf(map: Map<String, String>): String =
        JsonObject(map.mapValues { (_, value) -> kotlinx.serialization.json.JsonPrimitive(value) }).toString()

    private fun assertSameBook(expected: TavernCharacterData, actual: TavernCharacterData) {
        val expectedBook = expected.embeddedBook
        val actualBook = actual.embeddedBook
        if (expectedBook == null) {
            assertEquals(null, actualBook)
            return
        }
        assertNotNull("内嵌世界书不能丢", actualBook)
        assertEquals(expectedBook.name, actualBook!!.name)
        assertEquals(expectedBook.description, actualBook.description)
        assertEquals(expectedBook.extensions, actualBook.extensions)
        assertEquals("条目条数", expectedBook.entries.size, actualBook.entries.size)
        expectedBook.entries.forEachIndexed { index, entry ->
            val other = actualBook.entries[index]
            assertEquals(entry.id, other.id)
            assertEquals(entry.keys, other.keys)
            assertEquals(entry.secondaryKeys, other.secondaryKeys)
            assertEquals(entry.comment, other.comment)
            assertEquals(entry.content, other.content)
            assertEquals(entry.constant, other.constant)
            assertEquals(entry.selective, other.selective)
            assertEquals(entry.selectiveLogic, other.selectiveLogic)
            assertEquals(entry.group, other.group)
            assertEquals(entry.position, other.position)
            assertEquals(entry.priority, other.priority)
            assertEquals(entry.disable, other.disable)
            assertEquals(entry.caseSensitive, other.caseSensitive)
            assertEquals(entry.matchWholeWords, other.matchWholeWords)
            assertEquals(entry.useRegex, other.useRegex)
            assertEquals(entry.probability, other.probability)
            assertEquals(entry.sticky, other.sticky)
            assertEquals(entry.cooldown, other.cooldown)
            assertEquals(entry.depth, other.depth)
            assertEquals(entry.scanDepth, other.scanDepth)
            assertEquals(entry.role, other.role)
            assertEquals(entry.groupWeight, other.groupWeight)
            assertEquals(entry.groupOverride, other.groupOverride)
            assertEquals(entry.delay, other.delay)
            assertEquals(entry.excludeRecursion, other.excludeRecursion)
            assertEquals(entry.preventRecursion, other.preventRecursion)
            assertEquals(entry.delayUntilRecursion, other.delayUntilRecursion)
            assertEquals(entry.useProbability, other.useProbability)
            assertEquals(entry.inclusionGroup, other.inclusionGroup)
            assertEquals(entry.useGroupScoring, other.useGroupScoring)
            assertEquals(entry.groupPriority, other.groupPriority)
            assertEquals(entry.automationId, other.automationId)
            assertEquals(entry.displayIndex, other.displayIndex)
            assertEquals(entry.displayPosition, other.displayPosition)
            assertEquals(entry.triggers, other.triggers)
            assertEquals(entry.matchPersonaDescription, other.matchPersonaDescription)
            assertEquals(entry.matchCharacterDescription, other.matchCharacterDescription)
            assertEquals(entry.matchCharacterPersonality, other.matchCharacterPersonality)
            assertEquals(entry.matchCharacterDepthPrompt, other.matchCharacterDepthPrompt)
            assertEquals(entry.matchScenario, other.matchScenario)
            assertEquals(entry.matchCreatorNotes, other.matchCreatorNotes)
            assertEquals(entry.ignoreBudget, other.ignoreBudget)
            assertEquals(entry.outletName, other.outletName)
            assertEquals(entry.vectorized, other.vectorized)
        }
    }

    // ==================== 用例 ====================

    @Test
    fun `v3 export reimports to the same card`() {
        val data = parsed()
        val again = roundTripV3(data)
        assertSameCard(data, again)
    }

    @Test
    fun `v3 export reaches a fixpoint on the second pass`() {
        // 条目 extensionsRaw 的文本会被导入端重新序列化，但第二次往返必须完全稳定
        val once = roundTripV3(parsed())
        val twice = roundTripV3(once)
        assertEquals(once, twice)
    }

    @Test
    fun `v3 export declares spec and spec version`() {
        val json = Json.parseToJsonElement(TavernCardJson.buildV3(parsed())).let { it as JsonObject }
        assertEquals("chara_card_v3", json["spec"].toString().trim('"'))
        assertEquals("3.0", json["spec_version"].toString().trim('"'))
    }

    @Test
    fun `v2 export keeps the core fields`() {
        val data = parsed()
        val v2 = TavernCardDataParser.parseText(TavernCardJson.buildV2(data))
        assertNotNull("V2 导出必须能读回来", v2)
        v2!!
        assertEquals("chara_card_v2", v2.spec)
        assertEquals("2.0", v2.specVersion)
        assertEquals(data.name, v2.name)
        assertEquals(data.description, v2.description)
        assertEquals(data.personality, v2.personality)
        assertEquals(data.scenario, v2.scenario)
        assertEquals(data.firstMessage, v2.firstMessage)
        assertEquals(data.mesExample, v2.mesExample)
        assertEquals(data.systemPrompt, v2.systemPrompt)
        assertEquals(data.creator, v2.creator)
        assertEquals(data.creatorNotes, v2.creatorNotes)
        assertEquals(data.characterVersion, v2.characterVersion)
        assertEquals(data.tags, v2.tags)
        assertEquals(data.alternateGreetings, v2.alternateGreetings)
        assertEquals(data.postHistoryInstructions, v2.postHistoryInstructions)
        assertEquals(data.depthPrompt, v2.depthPrompt)
        // V3 独有字段按 spec 不写
        assertTrue("V2 不写 assets", v2.assets.isEmpty())
        assertTrue("V2 不写 group_only_greetings", v2.groupOnlyGreetings.isEmpty())
        assertEquals("", v2.nickname)
    }

    @Test
    fun `editing the depth prompt is written into extensions`() {
        val data = parsed()
        val edited = data.copy(depthPrompt = "用户改过的深度提示", depthPromptDepth = 7, depthPromptRole = "assistant")
        val again = roundTripV3(edited)
        assertEquals("用户改过的深度提示", again.depthPrompt)
        assertEquals(7, again.depthPromptDepth)
        assertEquals("assistant", again.depthPromptRole)
    }

    @Test
    fun `card without depth prompt does not gain an empty one`() {
        val data = parsed()
        val withoutDepth = data.copy(
            depthPrompt = "",
            depthPromptDepth = 4,
            depthPromptRole = "system",
            extensionsRaw = """{"talkativeness":"0.5"}""",
            extensions = mapOf("talkativeness" to "0.5"),
        )
        val json = TavernCardJson.buildV3(withoutDepth)
        val extensions = ((Json.parseToJsonElement(json) as JsonObject)["data"] as JsonObject)["extensions"] as JsonObject
        assertTrue(
            "不该凭空写 depth_prompt，实际：$extensions",
            !extensions.containsKey("depth_prompt"),
        )
    }

    @Test
    fun `group override survives even when group priority is off`() {
        // 导入端把 extensions.group_priority 当 group_override 读，导出侧不能把它写坏
        val data = parsed()
        val entry = data.embeddedBook!!.entries.first()
        assertEquals(true, entry.groupOverride)
        assertEquals(false, entry.groupPriority)
        val again = roundTripV3(data)
        assertEquals(true, again.embeddedBook!!.entries.first().groupOverride)
    }

    @Test
    fun `assets round trip through v3`() {
        val data = parsed().copy(
            assets = listOf(
                TavernAssetFixture.image,
                TavernAssetFixture.audio,
            )
        )
        val again = roundTripV3(data)
        assertEquals(data.assets, again.assets)
    }

    @Test
    fun `pretty output is still parseable`() {
        val json = TavernCardJson.pretty(TavernCardJson.buildV3(parsed()))
        assertTrue("美化后仍是同一张卡", TavernCardDataParser.parseText(json) != null)
    }

    private object TavernAssetFixture {
        val image = me.rerere.rikkahub.data.model.TavernAsset(
            type = "image",
            name = "封面",
            uri = "assets/cover.png",
            ext = "png",
        )
        val audio = me.rerere.rikkahub.data.model.TavernAsset(
            type = "audio",
            name = "语音",
            uri = "assets/voice.mp3",
            ext = "mp3",
        )
    }
}
