package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.ai.prompts.DEFAULT_SUGGESTION_PROMPT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「聊天建议」回退路径（独立请求）的 prompt 必须带格式契约。
 *
 * 回退路径与内联路径共用 `InlineOptions` 的同一份 `<options>` 格式块。
 */
class SuggestionRequestPromptTest {

    private val content = "用户：今天累死了\n助手：那就先坐下，我去倒杯水。"

    @Test
    fun `fallback request prompt contains the options contract`() {
        val prompt = buildSuggestionRequestPrompt(
            suggestionPrompt = DEFAULT_SUGGESTION_PROMPT,
            content = content,
            persona = "阿卡林",
            locale = "简体中文",
        )
        assertTrue("缺少 <options> 开标签", prompt.contains("<options>"))
        assertTrue("缺少 </options> 闭标签", prompt.contains("</options>"))
        listOf("- 第一条", "- 第二条", "- 第三条", "- 第四条").forEach { example ->
            assertTrue("缺少格式块里的示例 $example", prompt.contains(example))
        }
        // 用户提示词只在格式块后面，格式块先出现
        assertTrue(
            prompt.indexOf("<options>") < prompt.indexOf("选项类型池（供动态抽取的 5 种维度）"),
        )
        // 上下文以 <content> 块附在末尾（默认提示词里没有 {content} 占位符）
        assertTrue(prompt.endsWith("<content>\n$content\n</content>"))
        // 默认提示词里的 {persona} 必须被替换掉，否则模型会照抄占位符
        assertTrue(prompt.contains("玩家（阿卡林）"))
        assertTrue(!prompt.contains("{persona}"))
    }

    @Test
    fun `extracted options survive the round trip`() {
        // 回退路径拿到的响应应当能被同一个解析器剥出选项（这就是补格式块的目的）
        val reply = "她笑了。\n<options>\n- 接过水杯\n- 问她今天怎么了\n</options>"
        val (cleaned, options) = me.rerere.rikkahub.data.ai.prompts.InlineOptions.extract(reply)
        assertEquals("她笑了。", cleaned.trim())
        assertEquals(listOf("接过水杯", "问她今天怎么了"), options)
    }
}
