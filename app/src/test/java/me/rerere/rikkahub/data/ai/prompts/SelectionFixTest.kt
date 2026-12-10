package me.rerere.rikkahub.data.ai.prompts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 选段校正：提示词形状（三道工序 + 只处理选区）与 `<FixedReply>` 提取。
 */
class SelectionFixTest {

    private val fullText = "A".repeat(300) + "她指尖一颤，心湖泛起涟漪。" + "B".repeat(300)

    @Test
    fun `prompt keeps the three passes`() {
        val prompt = SelectionFix.buildPrompt(fullText, 300, 315, "")
        assertTrue(prompt.contains("第一步【精简行文】"))
        assertTrue(prompt.contains("第二步【打磨对白】"))
        assertTrue(prompt.contains("第三步【净化叙述】"))
        assertTrue(prompt.contains("四字格成语"))
        assertTrue(prompt.contains("拿不准时优先保留原台词"))
    }

    @Test
    fun `prompt carries the whole bubble plus neighbouring messages as context`() {
        val prompt = SelectionFix.buildPrompt(
            fullText = fullText,
            start = 300,
            end = 315,
            instruction = "",
            previousBubble = "上一段：她把杯子放下。",
            nextBubble = "下一段：她转身走了。",
        )
        val target = fullText.substring(300, 315)
        assertTrue(prompt.contains(target))
        assertTrue("本段完整内容要在上下文里", prompt.contains("【本段完整内容】"))
        assertTrue("前一条消息要带上", prompt.contains("上一段：她把杯子放下。"))
        assertTrue("后一条消息要带上", prompt.contains("下一段：她转身走了。"))
        assertTrue(prompt.contains("只校正用户消息中 <Target> 里的文字"))
        assertTrue(prompt.contains("</Target>"))
    }

    @Test
    fun `system prompt carries full story context alongside three passes`() {
        val system = SelectionFix.buildSystem("【角色设定】沈青璃\n\n【前情摘要】昨晚她左肩受了伤。")
        assertTrue(system.contains("第一步【精简行文】"))
        assertTrue(system.contains("第二步【打磨对白】"))
        assertTrue(system.contains("第三步【净化叙述】"))
        assertTrue(system.contains("【故事上下文（设定与完整前情，仅作参考，不可输出）】"))
        assertTrue(system.contains("沈青璃"))
        assertTrue(system.contains("昨晚她左肩受了伤"))
    }

    @Test
    fun `user prompt carries local bubble context target and instruction without duplicating fixer rules`() {
        val user = SelectionFix.buildUser(
            fullText = fullText,
            start = 300,
            end = 315,
            instruction = "结合她左肩受伤改一下动作",
            previousBubble = "上一段：她按住左肩。",
            nextBubble = "下一段：她退后一步。",
        )
        assertFalse("三道工序在 SYSTEM 中，USER 不应重复", user.contains("第一步【精简行文】"))
        assertTrue(user.contains("<Context>"))
        assertTrue(user.contains("上一段：她按住左肩。"))
        assertTrue(user.contains("<Target>"))
        assertTrue(user.contains(fullText.substring(300, 315)))
        assertTrue(user.contains("结合她左肩受伤改一下动作"))
        assertTrue(user.contains("<FixedReply>"))
    }

    @Test
    fun `no next message just means no next section`() {
        // 校正在最后一条回复上时没有「下一条」：不报错，只是少一段
        val prompt = SelectionFix.buildPrompt(
            fullText = fullText,
            start = 300,
            end = 315,
            instruction = "",
            previousBubble = "上一段",
            nextBubble = "",
        )
        assertTrue(prompt.contains("【上一段】"))
        assertTrue(prompt.contains("【本段完整内容】"))
        assertFalse("没有下一条就不该出现这一段", prompt.contains("【下一段】"))
        assertTrue(prompt.contains("</Target>"))
    }

    @Test
    fun `both neighbours missing still keeps the bubble itself`() {
        val prompt = SelectionFix.buildPrompt(fullText, 300, 315, "")
        assertTrue(prompt.contains("【本段完整内容】"))
        assertFalse(prompt.contains("【上一段】"))
        assertFalse(prompt.contains("【下一段】"))
    }

    @Test
    fun `context is still emitted when the selection starts at the very beginning`() {
        // 旧实现只在「选区之前有内容」时才输出 <Context>，选在开头就整块没了
        val prompt = SelectionFix.buildPrompt("短文本", 0, 3, "", nextBubble = "下一段")
        assertTrue(prompt.contains("<Context>"))
        assertTrue(prompt.contains("下一段"))
    }

    @Test
    fun `author instruction is appended when present`() {
        val prompt = SelectionFix.buildPrompt(fullText, 300, 315, "动作写细一点")
        assertTrue(prompt.contains("【作者这次的要求（优先于通用工序）】"))
        assertTrue(prompt.contains("动作写细一点"))
    }

    @Test
    fun `out of range offsets are clamped instead of crashing`() {
        val prompt = SelectionFix.buildPrompt("短文本", -5, 9999, "")
        assertTrue(prompt.contains("短文本"))
    }

    @Test
    fun `clean output prefers the fixed reply block`() {
        val raw = "工序记录：收紧了…\n<FixedReply>\n夜风起了，她顿了顿。\n</FixedReply>"
        assertEquals("夜风起了，她顿了顿。", SelectionFix.cleanOutput(raw))
    }

    @Test
    fun `clean output falls back to the whole text and drops code fences`() {
        val raw = "```\n夜风起了，她顿了顿。\n```"
        assertEquals("夜风起了，她顿了顿。", SelectionFix.cleanOutput(raw))
    }

    @Test
    fun `fenced fixed reply is still extracted`() {
        val raw = "```html\n<FixedReply>改好了</FixedReply>\n```"
        assertEquals("改好了", SelectionFix.cleanOutput(raw))
    }
}
