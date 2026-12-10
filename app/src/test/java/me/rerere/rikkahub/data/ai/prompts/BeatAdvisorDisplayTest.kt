package me.rerere.rikkahub.data.ai.prompts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BeatAdvisorDisplayTest {

    @Test
    fun `strips trailing closed and unclosed empty code fences`() {
        val withEmptyPlaintext = """
            分析如下：
            - 第一条线索

            ```plaintext
            ```
        """.trimIndent()
        assertEquals("分析如下：\n- 第一条线索", withEmptyPlaintext.forAdvisorDisplay(markdown = true))

        val withUnclosedFence = """
            分析如下：
            - 第二条线索

            ```plaintext
        """.trimIndent()
        assertEquals("分析如下：\n- 第二条线索", withUnclosedFence.forAdvisorDisplay(markdown = true))

        val withBareFenceAfterPlan = """
            先这样推进：

            <StoryPlan>
            title: 暗中观察
            goal: 幸存者开始暗中跟踪青璃
            seed: 街角多了一道停顿的视线
            why: 呼应前文的旧门派伏笔
            </StoryPlan>

            ```
        """.trimIndent()
        val displayed = withBareFenceAfterPlan.forAdvisorDisplay(markdown = true)
        assertFalse(displayed.contains("```"))
        assertFalse(displayed.contains("<StoryPlan>"))
    }
}
