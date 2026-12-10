package me.rerere.rikkahub.data.ai.prompts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 行动选项：内联输出与剥离（本项目移植件）。 */
class InlineOptionsTest {

    @Test
    fun `instruction keeps the parser contract`() {
        val instruction = InlineOptions.buildInstruction("用简体中文，四条，每条不超过十二字")
        assertTrue(instruction.contains("<options>"))
        assertTrue(instruction.contains("</options>"))
        assertTrue(instruction.contains("用简体中文"))
        assertTrue("提示词里的 {content} 块不该被带进来", !instruction.contains("<content>"))
    }

    @Test
    fun `standalone prompt carries the same format block as the inline one`() {
        val requirement = "用简体中文，四条，每条不超过十二字"
        val inline = InlineOptions.buildInstruction(requirement, locale = "简体中文")
        val standalone = InlineOptions.buildStandalonePrompt(
            userPrompt = requirement,
            content = "用户：你好\n助手：你也好",
            locale = "简体中文",
        )
        // 两条路的格式块必须逐字一致：回退请求的解析器和内联共用同一个
        assertTrue("回退路径的 prompt 必须以内联那份格式块开头", standalone.startsWith(inline))
        assertTrue(standalone.contains("<options>"))
        assertTrue(standalone.contains("</options>"))
        listOf("- 第一条", "- 第二条", "- 第三条", "- 第四条").forEach { example ->
            assertTrue("缺少示例 $example", standalone.contains(example))
        }
        // 上下文由代码拼在末尾，用户提示词里不需要写 {content}
        assertTrue(standalone.endsWith("<content>\n用户：你好\n助手：你也好\n</content>"))
    }

    @Test
    fun `standalone prompt substitutes an old style content placeholder in place`() {
        val legacy = "生成四条建议。\n<content>\n{content}\n</content>"
        val prompt = InlineOptions.buildStandalonePrompt(
            userPrompt = legacy,
            content = "最近对话",
            locale = "简体中文",
        )
        assertTrue(prompt.contains("<content>\n最近对话\n</content>"))
        // 已经就地替换过，不再重复附一块
        assertEquals(1, Regex("<content>").findAll(prompt).count())
        assertTrue(prompt.contains("<options>"))
    }

    @Test
    fun `standalone prompt fills persona and locale`() {
        val prompt = InlineOptions.buildStandalonePrompt(
            userPrompt = "用 {locale} 写，口吻按 {persona} 的第一人称",
            content = "上下文",
            locale = "简体中文（简体，中国）",
            persona = "阿卡林",
        )
        assertTrue(prompt.contains("用 简体中文（简体，中国） 写"))
        assertTrue(prompt.contains("口吻按 阿卡林 的第一人称"))
    }

    @Test
    fun `extracts options and strips them from body`() {
        val raw = "她把水杯推过来。\n<options>\n- 接过杯子\n- 问她腰还疼不疼\n</options>"
        val (cleaned, options) = InlineOptions.extract(raw)
        assertEquals("她把水杯推过来。", cleaned.trim())
        assertEquals(listOf("接过杯子", "问她腰还疼不疼"), options)
    }

    @Test
    fun `tolerates numbering and bold markers`() {
        val raw = "正文。\n<options>\n1. **把灯关了**\n2、再去厨房看看\n</options>"
        val (_, options) = InlineOptions.extract(raw)
        assertEquals(listOf("把灯关了", "再去厨房看看"), options)
    }

    @Test
    fun `no options block leaves text untouched`() {
        val body = "她说完就低下头。"
        val (cleaned, options) = InlineOptions.extract(body)
        assertEquals(body, cleaned)
        assertTrue(options.isEmpty())
    }

    @Test
    fun `options are capped`() {
        val many = (1..9).joinToString("\n") { "- 选项$it" }
        val (_, options) = InlineOptions.extract("正文。\n<options>\n$many\n</options>")
        assertEquals(InlineOptions.MAX_OPTIONS, options.size)
    }

    @Test
    fun `unclosed options mentioned inside thinking does not wipe thinking or body`() {
        val raw = """
            <thinking>
            我需要注意最后输出 <options> 块：
            - 第一条
            - 第二条
            </thinking>
            她轻轻推开了门。
        """.trimIndent()
        val (cleaned, options) = InlineOptions.extract(raw)
        assertEquals(raw, cleaned)
        assertTrue(options.isEmpty())
    }

    @Test
    fun `unclosed trailing options list at end of reply is still extracted`() {
        val raw = "她轻轻推开了门。\n<options>\n- 走进房间\n- 先敲门"
        val (cleaned, options) = InlineOptions.extract(raw)
        assertEquals("她轻轻推开了门。", cleaned)
        assertEquals(listOf("走进房间", "先敲门"), options)
    }
}
