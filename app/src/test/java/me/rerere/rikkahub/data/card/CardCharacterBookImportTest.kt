package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 角色卡 `character_book` → 世界书：解析映射、常驻判定、去重合并、无世界书时不动设置。
 *
 * 纯 JVM：只测 [CardCharacterBookImporter] 里的纯函数，碰不到 Compose / DataStore。
 */
class CardCharacterBookImportTest {

    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private fun book(raw: String) = json("""{"character_book":$raw}""")

    // ==================== 解析：四个位置 ====================

    private val sampleBook = """
        {
          "name": "王国设定",
          "entries": [
            {"keys": ["王都"], "content": "王都是大陆最大的城市。"}
          ]
        }
    """.trimIndent()

    @Test
    fun `character_book is found at top level data extensions and data extensions`() {
        val cards = listOf(
            "顶层" to """{"spec":"chara_card_v2","character_book":$sampleBook,"data":{"name":"Rikka"}}""",
            "data" to """{"spec":"chara_card_v2","data":{"name":"Rikka","character_book":$sampleBook}}""",
            "extensions" to """{"name":"Rikka","extensions":{"character_book":$sampleBook}}""",
            "data.extensions" to """{"data":{"name":"Rikka","extensions":{"character_book":$sampleBook}}}""",
        )

        cards.forEach { (where, raw) ->
            val parsed = CardCharacterBookImporter.parseFromJson(json(raw))
            assertEquals("$where：世界书名要读出来", "王国设定", parsed?.name)
            assertEquals("$where：条目数", 1, parsed?.entries?.size)
            assertEquals("$where：条目正文", "王都是大陆最大的城市。", parsed?.entries?.first()?.content)
        }
    }

    // ==================== 解析：字段映射 ====================

    @Test
    fun `entry fields are mapped onto the upstream regex injection`() {
        val parsed = CardCharacterBookImporter.parseFromJson(
            book(
                """
                {
                  "name": "王国设定",
                  "description": "卡拉迪亚大陆",
                  "scan_depth": 6,
                  "entries": [
                    {
                      "id": 3,
                      "keys": ["王都", "都城"],
                      "secondary_keys": ["夜晚"],
                      "content": "王都是大陆最大的城市。",
                      "enabled": true,
                      "insertion_order": 42,
                      "case_sensitive": true,
                      "priority": 7
                    }
                  ]
                }
                """
            )
        )

        val entry = parsed!!.entries.single()
        assertEquals("description 进世界书描述", "卡拉迪亚大陆", parsed.description)
        assertEquals("没有 name/comment 时用第一个触发词当条目名", "王都", entry.name)
        assertEquals(listOf("王都", "都城"), entry.keywords)
        assertEquals("王都是大陆最大的城市。", entry.content)
        assertTrue("enabled 原样带过来", entry.enabled)
        assertEquals("insertion_order 才是上游的 priority", 42, entry.priority)
        assertTrue(entry.caseSensitive)
        assertEquals("book 层的 scan_depth 作为条目的扫描深度", 6, entry.scanDepth)
        assertFalse("有触发词就不是常驻条目", entry.constantActive)
        assertFalse("卡里没有 use_regex", entry.useRegex)
        assertEquals("卡里没有 position 时与上游世界书导入一致", InjectionPosition.AFTER_SYSTEM_PROMPT, entry.position)
        assertEquals("卡里没有 depth 时按 4", 4, entry.injectDepth)
        assertEquals("卡里没有 role 时按 SYSTEM（世界书是背景设定）", MessageRole.SYSTEM, entry.role)
        assertFalse("secondary_keys 上游没有对应字段，必须丢弃", entry.keywords.contains("夜晚"))
    }

    @Test
    fun `entry name comment position depth role and constant are mapped`() {
        val parsed = CardCharacterBookImporter.parseFromJson(
            book(
                """
                {
                  "entries": [
                    {
                      "name": "常驻前言",
                      "keys": ["开场"],
                      "content": "这是常驻的开场设定。",
                      "position": "at_depth",
                      "depth": 2,
                      "role": "assistant",
                      "constant": true,
                      "insertion_order": 5
                    },
                    {
                      "comment": "注释当名字",
                      "keys": ["剑"],
                      "content": "剑的设定。",
                      "position": 0,
                      "role": 1,
                      "use_regex": true
                    }
                  ]
                }
                """
            )
        )

        val first = parsed!!.entries[0]
        assertEquals("常驻前言", first.name)
        assertEquals(InjectionPosition.AT_DEPTH, first.position)
        assertEquals(2, first.injectDepth)
        assertEquals(MessageRole.ASSISTANT, first.role)
        assertTrue("卡里写 constant:true 也算常驻", first.constantActive)

        val second = parsed.entries[1]
        assertEquals("没有 name 时用 comment", "注释当名字", second.name)
        assertEquals(InjectionPosition.BEFORE_CHARACTER, second.position)
        assertEquals(MessageRole.USER, second.role)
        assertTrue(second.useRegex)
        assertEquals("缺 insertion_order 时用上游世界书导入的默认 100", 100, second.priority)
    }

    // ==================== 常驻条目判定 ====================

    @Test
    fun `entries without keys become constant active`() {
        val parsed = CardCharacterBookImporter.parseFromJson(
            book(
                """
                {
                  "entries": [
                    {"keys": [], "content": "没有触发词 = 常驻"},
                    {"content": "连 keys 字段都没有"},
                    {"keys": ["触发词"], "content": "普通条目"},
                    {"keys": ["另一个"], "constant": false, "content": "显式关闭常驻"}
                  ]
                }
                """
            )
        )

        val entries = parsed!!.entries
        assertTrue("空 keys 按常驻条目处理", entries[0].constantActive)
        assertTrue("缺 keys 字段同样按常驻处理", entries[1].constantActive)
        assertFalse(entries[2].constantActive)
        assertFalse(entries[3].constantActive)
    }

    // ==================== 去重合并 ====================

    private fun existingLorebook(name: String, contents: List<String>): Lorebook = Lorebook(
        id = Uuid.random(),
        name = name,
        entries = contents.mapIndexed { index, text ->
            PromptInjection.RegexInjection(
                id = Uuid.random(),
                name = "已有条目 $index",
                content = text,
                keywords = listOf("已有"),
            )
        },
    )

    @Test
    fun `same name and same entries merge into the existing lorebook without stacking`() {
        val existing = listOf(existingLorebook("王国设定", listOf("王都是大陆最大的城市。")))
        val parsed = CardCharacterBookImporter.parseFromJson(book(sampleBook))!!

        val result = CardCharacterBookImporter.merge(existing = existing, book = parsed, assistantName = "Rikka")

        assertEquals("条目已经完全一样，不应该再堆一层", 0, result.added)
        assertEquals("合并进已有的那本世界书", existing[0].id, result.lorebookId)
        assertFalse("没有新建世界书", result.created)
        assertSame("什么都没变时原样返回同一个列表", existing, result.lorebooks)
        assertEquals(1, result.lorebooks.single().entries.size)
    }

    @Test
    fun `only new entries are appended when the same lorebook gains entries`() {
        val existing = listOf(
            existingLorebook(
                "王国设定",
                listOf("王都是大陆最大的城市。", "这个世界没有魔法。"),
            )
        )
        val parsed = CardCharacterBookImporter.parseFromJson(
            book(
                """
                {
                  "name": "王国设定",
                  "entries": [
                    {"keys": ["王都"], "content": "王都是大陆最大的城市。"},
                    {"keys": ["王都"], "content": "王都的城墙有一百米高。"},
                    {"keys": [], "content": "这个世界没有魔法。"}
                  ]
                }
                """
            )
        )!!

        val result = CardCharacterBookImporter.merge(
            existing = existing,
            book = parsed,
            assistantName = "Rikka",
            targetId = existing[0].id,
        )

        assertEquals("只追加卡里多出来的那一条", 1, result.added)
        assertEquals(3, result.lorebooks.single().entries.size)
        assertTrue(result.lorebooks.single().entries.any { it.content == "王都的城墙有一百米高。" })
        assertEquals(
            "已有条目不能被重复写入",
            1,
            result.lorebooks.single().entries.count { it.content == "王都是大陆最大的城市。" },
        )
    }

    @Test
    fun `a known lorebook id wins over the card name`() {
        val existing = listOf(existingLorebook("别的名字", listOf("王都是大陆最大的城市。")))
        val parsed = CardCharacterBookImporter.parseFromJson(book(sampleBook))!!

        val result = CardCharacterBookImporter.merge(
            existing = existing,
            book = parsed,
            assistantName = "Rikka",
            targetId = existing[0].id,
        )

        assertEquals("同 id 的世界书直接合并进去", existing[0].id, result.lorebookId)
        assertEquals(0, result.added)
        assertEquals("不会因为名字不同就另建一本", 1, result.lorebooks.size)
    }

    @Test
    fun `duplicate entries inside one card are collapsed`() {
        val parsed = CardCharacterBookImporter.parseFromJson(
            book(
                """
                {
                  "entries": [
                    {"keys": ["甲"], "content": "同一段正文。"},
                    {"keys": ["乙"], "content": "同一段正文。"}
                  ]
                }
                """
            )
        )!!

        assertEquals("同一张卡里的重复条目只留一条", 1, parsed.entries.size)
    }

    // ==================== 新建世界书的命名 ====================

    @Test
    fun `a new lorebook gets a unique name when the card name is taken`() {
        val taken = listOf(existingLorebook("王国设定", listOf("完全不相关的内容。")))
        val parsed = CardCharacterBookImporter.parseFromJson(book(sampleBook))!!

        val first = CardCharacterBookImporter.merge(existing = taken, book = parsed, assistantName = "Rikka")
        assertEquals("重名时先追加卡名区分", "王国设定（Rikka）", first.lorebooks.last().name)
        assertTrue(first.created)
        assertEquals(1, first.added)

        val second = CardCharacterBookImporter.merge(
            existing = first.lorebooks,
            book = parsed,
            assistantName = "Rikka",
        )
        assertEquals("再撞名就加序号", "王国设定（2）", second.lorebooks.last().name)
    }

    @Test
    fun `a card without a book name falls back to the assistant name`() {
        val parsed = CardCharacterBookImporter.parseFromJson(
            book("""{"entries":[{"keys":["甲"],"content":"正文"}]}""")
        )!!

        val result = CardCharacterBookImporter.merge(existing = emptyList(), book = parsed, assistantName = "Rikka")
        assertEquals("Rikka 的世界书", result.lorebooks.single().name)
    }

    // ==================== 没有 character_book：返回 0 且不改设置 ====================

    @Test
    fun `a card without character_book yields nothing to import`() {
        assertNull(
            "没有 character_book 字段",
            CardCharacterBookImporter.parseFromJson(json("""{"spec":"chara_card_v2","data":{"name":"Rikka"}}""")),
        )
        assertNull(
            "character_book 是 JSON null（chub 卡常态）",
            CardCharacterBookImporter.parseFromJson(json("""{"character_book":null,"name":"Rikka"}""")),
        )
        assertNull(
            "character_book 不是对象",
            CardCharacterBookImporter.parseFromJson(json("""{"character_book":"nope"}""")),
        )
        assertNull(
            "entries 为空",
            CardCharacterBookImporter.parseFromJson(book("""{"name":"空书","entries":[]}""")),
        )
        assertNull(
            "条目全都没有正文",
            CardCharacterBookImporter.parseFromJson(book("""{"entries":[{"keys":["甲"]},{"content":"   "}]}""")),
        )
    }

    @Test
    fun `plan without a book leaves both lists untouched`() {
        val lorebooks = listOf(existingLorebook("原有世界书", listOf("正文")))
        val assistant = Assistant(name = "Rikka")
        val assistants = listOf(assistant)

        val plan = CardCharacterBookImporter.plan(
            lorebooks = lorebooks,
            assistants = assistants,
            assistant = assistant,
            book = null,
        )

        assertEquals("没有世界书就没有新增条目", 0, plan.imported)
        assertNull("不该产生世界书 id", plan.lorebookId)
        assertSame("世界书列表原样返回", lorebooks, plan.lorebooks)
        assertSame("助手列表原样返回（绑定没发生）", assistants, plan.assistants)
        assertTrue("助手不会被挂上任何世界书", plan.assistants.single().lorebookIds.isEmpty())
    }

    // ==================== 绑定：一次计划里同时给世界书与助手 ====================

    @Test
    fun `plan binds the new lorebook to the imported assistant`() {
        val other = Assistant(name = "别的助手")
        val assistant = Assistant(name = "Rikka")
        val parsed = CardCharacterBookImporter.parseFromJson(book(sampleBook))!!

        val plan = CardCharacterBookImporter.plan(
            lorebooks = emptyList(),
            assistants = listOf(other, assistant),
            assistant = assistant,
            book = parsed,
        )

        assertEquals(1, plan.imported)
        val lorebookId = plan.lorebookId!!
        assertEquals(lorebookId, plan.lorebooks.single().id)
        assertEquals(
            "新世界书的 id 要挂到导入的这个助手身上",
            setOf(lorebookId),
            plan.assistants.first { it.id == assistant.id }.lorebookIds,
        )
        assertTrue("别的助手不受影响", plan.assistants.first { it.id == other.id }.lorebookIds.isEmpty())
    }

    @Test
    fun `plan keeps an existing lorebook and still binds it`() {
        val assistant = Assistant(name = "Rikka", lorebookIds = setOf(Uuid.random()))
        val existing = listOf(existingLorebook("王国设定", listOf("王都是大陆最大的城市。")))
        val parsed = CardCharacterBookImporter.parseFromJson(book(sampleBook))!!

        val plan = CardCharacterBookImporter.plan(
            lorebooks = existing,
            assistants = listOf(assistant),
            assistant = assistant,
            book = parsed,
        )

        assertEquals("条目已存在，不重复导入", 0, plan.imported)
        assertEquals("世界书 id 不变", existing[0].id, plan.lorebookId)
        assertTrue(
            "已有世界书也要挂到助手身上",
            existing[0].id in plan.assistants.single().lorebookIds,
        )
        assertEquals("原有的绑定不能被清掉", 2, plan.assistants.single().lorebookIds.size)
    }

    @Test
    fun `plan writes the lorebook even when the assistant is not saved yet`() {
        val assistant = Assistant(name = "Rikka")
        val parsed = CardCharacterBookImporter.parseFromJson(book(sampleBook))!!

        val plan = CardCharacterBookImporter.plan(
            lorebooks = emptyList(),
            assistants = emptyList(),
            assistant = assistant,
            book = parsed,
        )

        assertEquals(1, plan.imported)
        assertEquals("书照样写进去，用户不会丢数据", 1, plan.lorebooks.size)
        assertTrue("助手还没落库时没有可挂的对象", plan.assistants.isEmpty())
    }

    // ==================== 字段缺失容错 ====================

    @Test
    fun `broken entries are tolerated`() {
        val parsed = CardCharacterBookImporter.parseFromJson(
            book(
                """
                {
                  "entries": {
                    "0": {"keys": "甲,乙", "content": "字符串 keys 也要认", "insertion_order": "9"},
                    "1": {"content": "没有 keys 的条目", "position": "不认识的位置", "role": "不认识的角色"},
                    "2": {"content": "   "},
                    "3": "不是对象"
                  }
                }
                """
            )
        )

        val entries = parsed!!.entries
        assertEquals("空正文的条目被丢弃、非对象条目被跳过", 2, entries.size)
        assertEquals(listOf("甲", "乙"), entries[0].keywords)
        assertEquals("数字写成字符串也能读", 9, entries[0].priority)
        assertEquals(InjectionPosition.AFTER_SYSTEM_PROMPT, entries[1].position)
        assertEquals(MessageRole.SYSTEM, entries[1].role)
        assertTrue(entries[1].constantActive)
    }

    @Test
    fun `entries that are not a list or object yield no book`() {
        assertNull(CardCharacterBookImporter.parseFromJson(book("""{"name":"坏书","entries":"nope"}""")))
    }
}
