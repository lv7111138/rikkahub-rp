package me.rerere.rikkahub.data.ai.prompts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设定摘要的提示词形状。
 *
 * 两档的**硬约束**必须都在：删掉写作技巧与输出格式。这里只断言"关键指令在不在"，
 * 不断言整段文本——文案会调整，形状不能变。
 */
class AdvanceContextDigestTest {

    private val raw = "【设定】\$role 住在海滨小城，擅长修表。\n【格式要求】每次回复不少于 800 字，多用短句。"

    @Test
    fun `compact mode keeps the character sheet rules and length target`() {
        val prompt = AdvanceContextDigest.buildPrompt(raw, AdvanceContextDigest.Mode.COMPACT)
        assertTrue(prompt.contains("设定档案"))
        assertTrue(prompt.contains("800~1500"))
        assertTrue(prompt.contains("【人物】"))
        assertTrue(prompt.contains("【检索关键词】"))
        assertTrue(prompt.contains("彻底剥离"))
        // 明确要求不续写、不扮演
        assertTrue(prompt.contains("不续写剧情"))
    }

    @Test
    fun `fidelity mode asks to keep almost everything and only drop framing instructions`() {
        val prompt = AdvanceContextDigest.buildPrompt(raw, AdvanceContextDigest.Mode.FIDELITY)
        assertTrue(prompt.contains("校对员"))
        assertTrue(prompt.contains("最大限度完整保留"))
        assertTrue(prompt.contains("写作技巧"))
        assertTrue(prompt.contains("示范段落"))
        // 忠于原文档不该出现"精简"的长度目标
        assertFalse(prompt.contains("800~1500"))
    }

    @Test
    fun `both modes wrap the raw material and repeat the anti-injection rule`() {
        listOf(AdvanceContextDigest.Mode.COMPACT, AdvanceContextDigest.Mode.FIDELITY).forEach { mode ->
            val prompt = AdvanceContextDigest.buildPrompt(raw, mode)
            assertTrue("$mode 缺原文块", prompt.contains("【原始资料开始】"))
            assertTrue("$mode 缺原文块", prompt.contains("【原始资料结束】"))
            assertTrue("$mode 缺原文", prompt.contains("海滨小城"))
            assertTrue("$mode 缺反注入规则", prompt.contains("待整理的文本素材"))
        }
    }

    @Test
    fun `material is trimmed before insertion`() {
        val prompt = AdvanceContextDigest.buildPrompt("\n\n  设定  \n\n", AdvanceContextDigest.Mode.COMPACT)
        assertTrue(prompt.contains("【原始资料开始】\n设定\n【原始资料结束】"))
    }
}
