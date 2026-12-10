package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 判型表回归：[TavernJsonDetector] 必须把五种输入各归到正确的一类，并给出对应落点。
 *
 * 这张表是「世界书 / 角色卡 / 预设」三个导入入口共用的（[StandaloneWorldbookImporter.detect]、
 * `AssistantImporter`、`TavernFileImporter` 都只问它），所以这里按**入口**断言：
 * 世界书 → 全局世界书；角色卡 → 助手；预设 → 世界书 + 预设助手；认不出 → 不导入。
 */
class TavernJsonKindTest {

    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    // ==================== 五种输入各一例 ====================

    @Test
    fun `tavern worldbook lands in lorebook`() {
        val kind = TavernJsonDetector.detect(
            json("""{"name":"书","entries":{"0":{"key":["甲"],"content":"内容"}}}""")
        )
        assertEquals(TavernJsonKind.TAVERN_WORLDBOOK, kind)
        assertEquals(TavernImportLanding.LOREBOOK, kind.landing)
    }

    @Test
    fun `fengyue worldbook lands in lorebook`() {
        val kind = TavernJsonDetector.detect(
            json("""{"name":"书","world_book":[{"key":"甲","value":"内容"}]}""")
        )
        assertEquals(TavernJsonKind.FENGYUE_WORLDBOOK, kind)
        assertEquals(TavernImportLanding.LOREBOOK, kind.landing)
    }

    @Test
    fun `character card lands in assistant`() {
        val kind = TavernJsonDetector.detect(
            json("""{"spec":"chara_card_v2","data":{"name":"角色","first_mes":"你好"}}""")
        )
        assertEquals(TavernJsonKind.CHARACTER_CARD, kind)
        assertEquals(TavernImportLanding.ASSISTANT, kind.landing)
    }

    @Test
    fun `preset lands in lorebook plus preset assistant`() {
        val kind = TavernJsonDetector.detect(
            json(
                """
                {
                  "name": "我的预设",
                  "temperature": 1.1,
                  "top_p": 0.9,
                  "prompts": [{"identifier": "main", "name": "Main", "content": "系统提示"}],
                  "prompt_order": [{"character_id": 100001, "order": [{"identifier": "main", "enabled": true}]}],
                  "extensions": {"regex_scripts": [{"scriptName": "清理", "findRegex": "/x/g", "replaceString": ""}]}
                }
                """.trimIndent()
            )
        )
        assertEquals(TavernJsonKind.PRESET, kind)
        assertEquals(TavernImportLanding.LOREBOOK_AND_ASSISTANT, kind.landing)
    }

    @Test
    fun `unknown json lands nowhere`() {
        val kind = TavernJsonDetector.detect(json("""{"foo":1}"""))
        assertEquals(TavernJsonKind.OTHER, kind)
        assertEquals(TavernImportLanding.NONE, kind.landing)
    }

    // ==================== 边界：几条容易互相误判的 ====================

    @Test
    fun `preset shaped like a flat v1 card is still a preset`() {
        // 顶层同时有 name（V1 卡特征）与 prompts：预设优先，否则会被导成只有名字的助手
        val kind = TavernJsonDetector.detect(
            json("""{"name":"预设","prompts":[{"identifier":"main","content":"x"}]}""")
        )
        assertEquals(TavernJsonKind.PRESET, kind)
    }

    @Test
    fun `worldbook with a name is not a v1 card`() {
        val kind = TavernJsonDetector.detect(json("""{"name":"书","entries":[]}"""))
        assertEquals(TavernJsonKind.TAVERN_WORLDBOOK, kind)
    }

    @Test
    fun `v2 card with embedded character_book is not a worldbook`() {
        val kind = TavernJsonDetector.detect(
            json("""{"spec":"chara_card_v2","data":{"name":"角色","character_book":{"entries":{"0":{"content":"x"}}}}}""")
        )
        assertEquals(TavernJsonKind.CHARACTER_CARD, kind)
    }

    @Test
    fun `json null spec does not hide a worldbook`() {
        val kind = TavernJsonDetector.detect(json("""{"spec":null,"entries":{"0":{"content":"x"}}}"""))
        assertEquals(TavernJsonKind.TAVERN_WORLDBOOK, kind)
    }

    @Test
    fun `flat v1 card without spec is a card`() {
        val kind = TavernJsonDetector.detect(
            json("""{"name":"角色","description":"设定","first_mes":"你好","personality":"温柔"}""")
        )
        assertEquals(TavernJsonKind.CHARACTER_CARD, kind)
    }

    @Test
    fun `fengyue card with world_book is a card not a book`() {
        val kind = TavernJsonDetector.detect(
            json("""{"ttl":"角色","desc":"<div/>","pre_pt":"提示","world_book":[{"key":"a","value":"b"}]}""")
        )
        assertEquals(TavernJsonKind.CHARACTER_CARD, kind)
    }

    @Test
    fun `legacy flat preset is a preset`() {
        val kind = TavernJsonDetector.detect(json("""{"name":"旧预设","main_prompt":"主提示"}"""))
        assertEquals(TavernJsonKind.PRESET, kind)
    }

    @Test
    fun `detectText handles invalid json`() {
        assertNull(TavernJsonDetector.detectText("{not json"))
        assertNull(TavernJsonDetector.detectText("[]"))
        assertEquals(
            TavernJsonKind.TAVERN_WORLDBOOK,
            TavernJsonDetector.detectText("""{"entries":{"0":{"content":"x"}}}"""),
        )
    }

    @Test
    fun `worldbook detect delegate stays consistent with the shared table`() {
        // 旧入口的公开 API 不能因为收敛判型而变化（StandaloneWorldbookImporterTest 也在守这条）
        assertEquals(
            StandaloneWorldbookImporter.Format.TAVERN,
            StandaloneWorldbookImporter.detect(json("""{"entries":{}}""")),
        )
        assertEquals(
            StandaloneWorldbookImporter.Format.FENGYUE,
            StandaloneWorldbookImporter.detect(json("""{"world_book":[]}""")),
        )
        assertNull(StandaloneWorldbookImporter.detect(json("""{"prompts":[{"identifier":"main","content":"x"}]}""")))
        assertNull(StandaloneWorldbookImporter.detect(json("""{"spec":"chara_card_v3","data":{}}""")))
    }
}
