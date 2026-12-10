package me.rerere.rikkahub.data.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.InjectionPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 独立世界书导入：[StandaloneWorldbookImporter] 的判型与条目字段映射。
 *
 * 纯 JVM：只测判型 + 解析（不碰 Koin / DataStore 的 `importIfWorldbook`）。
 * 映射依据见该类注释里的字段表（源仓库 `LorebookSerializer.tryImportSillyTavern`、
 * `TavernWorldbook.jsonToLorebookEntry`、`AssistantImporter.parseFengyueWorldBook`）。
 */
class StandaloneWorldbookImporterTest {

    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    // ==================== 判型 ====================

    @Test
    fun `tavern worldbook with entries map is detected`() {
        val book = json("""{"entries":{"0":{"key":["a"],"content":"内容"}}}""")
        assertEquals(StandaloneWorldbookImporter.Format.TAVERN, StandaloneWorldbookImporter.detect(book))
        assertTrue(StandaloneWorldbookImporter.isWorldbook(book))
    }

    @Test
    fun `character cards are never taken as worldbooks`() {
        // 标准 v2 卡（哪怕带 character_book）交回角色卡路径
        val v2 = json("""{"spec":"chara_card_v2","data":{"name":"角色","character_book":{"entries":[]}}}""")
        assertNull(StandaloneWorldbookImporter.detect(v2))

        // V1 平铺卡：有 name + description + first_mes，没有 entries
        val v1 = json("""{"name":"角色","description":"设定","first_mes":"你好","personality":"温柔"}""")
        assertNull(StandaloneWorldbookImporter.detect(v1))

        // 风月卡：ttl + desc + pre_pt 三件套，同时带 world_book —— 这是卡，不是独立世界书
        val fengyueCard = json("""{"ttl":"角色","desc":"<div/>","pre_pt":"提示","world_book":[{"key":"a","value":"b"}]}""")
        assertNull(StandaloneWorldbookImporter.detect(fengyueCard))

        // 对话导出
        val export = json("""{"character_name":"角色","messages":[{"role":"user","content":"设定"}]}""")
        assertNull(StandaloneWorldbookImporter.detect(export))
    }

    @Test
    fun `unknown json is not a worldbook`() {
        assertNull(StandaloneWorldbookImporter.detect(json("""{"foo":1}""")))
        assertNull(StandaloneWorldbookImporter.parse(json("""{"foo":1}""")))
    }

    @Test
    fun `json null spec does not turn a worldbook into a card`() {
        val book = json("""{"spec":null,"entries":{"0":{"content":"内容"}}}""")
        assertEquals(StandaloneWorldbookImporter.Format.TAVERN, StandaloneWorldbookImporter.detect(book))
    }

    // ==================== 写 1：entries 是映射 ====================

    @Test
    fun `entries map maps all supported fields`() {
        val book = json(
            """
            {
              "name": "王国设定",
              "description": "一本测试世界书",
              "entries": {
                "0": {
                  "uid": 0,
                  "key": ["王都", "王城"],
                  "keysecondary": ["夜晚"],
                  "comment": "王都设定",
                  "content": "王都是大陆最大的城市。",
                  "constant": false,
                  "disable": true,
                  "order": 42,
                  "position": 3,
                  "depth": 2,
                  "scan_depth": 6,
                  "caseSensitive": true,
                  "use_regex": true,
                  "role": 1
                }
              }
            }
            """.trimIndent()
        )

        val parsed = requireNotNull(StandaloneWorldbookImporter.parse(book, fallbackName = "文件名"))
        val entry = parsed.entries.single()

        assertEquals("王国设定", parsed.name)
        assertEquals("一本测试世界书", parsed.description)
        assertEquals("王都设定", entry.name)
        assertEquals("王都是大陆最大的城市。", entry.content)
        assertEquals(listOf("王都", "王城"), entry.keywords)
        assertEquals("disable:true 应映射成关闭", false, entry.enabled)
        assertEquals(42, entry.priority)
        assertEquals("position 3（ANBottom）没有对应锚点，落 AT_DEPTH", InjectionPosition.AT_DEPTH, entry.position)
        assertEquals(2, entry.injectDepth)
        assertEquals(6, entry.scanDepth)
        assertTrue(entry.caseSensitive)
        assertTrue(entry.useRegex)
        assertEquals("role 1 = user", MessageRole.USER, entry.role)
        assertFalse("有触发词且 constant:false 不是常驻", entry.constantActive)
        // 上一轮被整段丢弃的酒馆字段：现在必须真正落地
        assertEquals("keysecondary → secondaryKeys", listOf("夜晚"), entry.secondaryKeys)
        assertTrue("有二级词、没写 selective 时按选择性触发", entry.selective)
    }

    @Test
    fun `entry name falls back from comment to key to index`() {
        val book = json(
            """
            {
              "entries": {
                "0": {"key": ["只有关键词"], "content": "内容一"},
                "1": {"content": "内容二"}
              }
            }
            """.trimIndent()
        )
        val entries = requireNotNull(StandaloneWorldbookImporter.parse(book)).entries
        assertEquals(2, entries.size)
        assertEquals("只有关键词", entries[0].name)
        assertEquals("条目 2", entries[1].name)
        assertTrue("没有关键词 → 常驻", entries[1].constantActive)
    }

    // ==================== 写 2：entries 是数组 ====================

    @Test
    fun `entries array is supported and keeps order`() {
        val book = json(
            """
            {
              "entries": [
                {"keys": ["甲"], "content": "第一条", "constant": true, "position": 0, "insertion_order": 7},
                {"key": "乙", "content": "第二条", "position": "at_depth", "depth": 1}
              ]
            }
            """.trimIndent()
        )

        val parsed = requireNotNull(StandaloneWorldbookImporter.parse(book))
        assertEquals(StandaloneWorldbookImporter.Format.TAVERN, parsed.format)
        assertEquals("没有名字时用兜底名", "我的书", requireNotNull(StandaloneWorldbookImporter.parse(book, "我的书")).name)
        assertEquals(2, parsed.entries.size)

        val first = parsed.entries[0]
        assertEquals("第一条", first.content)
        assertEquals(listOf("甲"), first.keywords)
        assertEquals(7, first.priority)
        assertEquals(InjectionPosition.BEFORE_CHARACTER, first.position)
        assertTrue(first.constantActive)

        val second = parsed.entries[1]
        assertEquals("没有 keys，key 的单字符串也要能拆出来", listOf("乙"), second.keywords)
        assertEquals(InjectionPosition.AT_DEPTH, second.position)
        assertEquals(1, second.injectDepth)
    }

    // ==================== 酒馆助手（嵌套 strategy / position）====================

    @Test
    fun `tavern helper nested entry is mapped`() {
        val book = json(
            """
            {
              "name": "酒馆助手书",
              "entries": {
                "0": {
                  "name": "嵌套条目",
                  "enabled": false,
                  "content": "嵌套内容",
                  "strategy": {"type": "constant", "keys": ["关键词"], "scan_depth": 8},
                  "position": {"type": "at_depth", "role": "assistant", "depth": 3, "order": 55}
                }
              }
            }
            """.trimIndent()
        )

        val entry = requireNotNull(StandaloneWorldbookImporter.parse(book)).entries.single()
        assertEquals("嵌套条目", entry.name)
        assertEquals("嵌套内容", entry.content)
        assertEquals(listOf("关键词"), entry.keywords)
        assertFalse(entry.enabled)
        assertEquals(8, entry.scanDepth)
        assertEquals(3, entry.injectDepth)
        assertEquals(55, entry.priority)
        assertEquals(InjectionPosition.AT_DEPTH, entry.position)
        assertEquals(MessageRole.ASSISTANT, entry.role)
        assertTrue("strategy.type=constant → 常驻", entry.constantActive)
    }

    // ==================== 写 3：风月 world_book ====================

    @Test
    fun `fengyue world_book is parsed`() {
        val book = json(
            """
            {
              "name": "风月书",
              "world_book": [
                {"key": "_or_甲@wb@乙", "value": "风月内容", "enable": false, "depth": 3, "probability": 60},
                {"key": "", "value": "常驻内容", "enable": true}
              ]
            }
            """.trimIndent()
        )

        val parsed = requireNotNull(StandaloneWorldbookImporter.parse(book))
        assertEquals(StandaloneWorldbookImporter.Format.FENGYUE, parsed.format)
        assertEquals("风月书", parsed.name)
        assertEquals(2, parsed.entries.size)

        val first = parsed.entries[0]
        assertEquals("_or_ 前缀剥掉、@wb@ 拆成多个关键词", listOf("甲", "乙"), first.keywords)
        assertEquals("风月内容", first.content)
        assertEquals(false, first.enabled)
        assertEquals(3, first.scanDepth)
        assertFalse(first.constantActive)

        val second = parsed.entries[1]
        assertTrue("没有关键词 → 常驻", second.constantActive)
        assertTrue(second.enabled)
        assertEquals(InjectionPosition.AFTER_SYSTEM_PROMPT, second.position)
    }

    // ==================== 空 / 非法 ====================

    @Test
    fun `empty entries is a worldbook with zero entries`() {
        val parsed = requireNotNull(StandaloneWorldbookImporter.parse(json("""{"entries":{}}""")))
        assertTrue(parsed.entries.isEmpty())
        assertEquals("没有名字用兜底", "导入的世界书", parsed.name)
    }

    @Test
    fun `entries without content are skipped`() {
        val book = json(
            """
            {"entries": {"0": {"key": ["只有关键词"]}, "1": {"content": "  "}, "2": {"content": "有效"}}}
            """.trimIndent()
        )
        val entries = requireNotNull(StandaloneWorldbookImporter.parse(book)).entries
        assertEquals(1, entries.size)
        assertEquals("有效", entries.single().content)
    }

    @Test
    fun `invalid json returns null instead of throwing`() {
        assertNull(StandaloneWorldbookImporter.parseText("{not json"))
        assertNull(StandaloneWorldbookImporter.parseText("[]"))
        assertNull(StandaloneWorldbookImporter.parseText("""{"entries": 1}"""))
        assertNotNull(StandaloneWorldbookImporter.parseText("""{"entries":{"0":{"content":"x"}}}"""))
    }}
