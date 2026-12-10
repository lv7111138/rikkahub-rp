package me.rerere.rikkahub.data.model

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 酒馆正则的层级与深度语义（`AssistantRegexEngine.kt`）。
 *
 * 三种层级（官方酒馆 markdownOnly / promptOnly 三态）：
 * - 只 `promptOnly` → 只改发给 AI 的内容；
 * - 只 `visualOnly` → 只改显示；
 * - 都不设（酒馆默认）→ 两层都生效。
 *
 * 深度：1 = 最新一条消息，0 / 负数 = 不按深度过滤。
 */
class AssistantRegexSemanticsTest {

    private fun regex(
        findRegex: String = "旧",
        replaceString: String = "新",
        visualOnly: Boolean = false,
        promptOnly: Boolean = false,
        minDepth: Int = 0,
        maxDepth: Int = 0,
        enabled: Boolean = true,
        scope: AssistantAffectScope = AssistantAffectScope.ASSISTANT,
    ) = AssistantRegex(
        id = Uuid.random(),
        name = "正则",
        enabled = enabled,
        findRegex = findRegex,
        replaceString = replaceString,
        affectingScope = setOf(scope),
        visualOnly = visualOnly,
        promptOnly = promptOnly,
        minDepth = minDepth,
        maxDepth = maxDepth,
    )

    // ==================== 三态层级 ====================

    @Test
    fun `default regex applies to both layers`() {
        val r = listOf(regex())
        assertEquals("新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
        assertEquals("新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = true))
    }

    @Test
    fun `promptOnly regex skips the display layer`() {
        val r = listOf(regex(promptOnly = true))
        assertEquals("提示词层生效", "新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
        assertEquals("显示层保留原文", "旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = true))
    }

    @Test
    fun `visualOnly regex skips the prompt layer`() {
        val r = listOf(regex(visualOnly = true))
        assertEquals("提示词层不动", "旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
        assertEquals("显示层生效", "新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = true))
    }

    @Test
    fun `both flags behave like prompt only`() {
        val r = listOf(regex(visualOnly = true, promptOnly = true))
        assertEquals("新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
        assertEquals("两层都设时按仅提示词处理", "旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = true))
    }

    @Test
    fun `scope still gates the regex`() {
        val r = listOf(regex(scope = AssistantAffectScope.USER))
        assertEquals("用户输入不动", "旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
        assertEquals("用户输入生效", "新", "旧".replaceRegexes(r, AssistantAffectScope.USER, visual = false))
    }

    @Test
    fun `disabled regex never applies`() {
        val r = listOf(regex(enabled = false))
        assertEquals("旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
        assertEquals("旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = true))
    }

    // ==================== 深度 ====================

    @Test
    fun `depth zero means no depth filtering`() {
        val r = listOf(regex())
        // depth=7 也照常生效（老数据没有深度设置）
        assertEquals("新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false, depth = 7))
        // 连 depth 都不传（默认 0）
        assertEquals("新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
    }

    @Test
    fun `minDepth and maxDepth form an inclusive window`() {
        val r = listOf(regex(minDepth = 2, maxDepth = 4))

        assertEquals("depth=1 在窗口外（太新）", "旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, depth = 1))
        assertEquals("depth=2 命中下界", "新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, depth = 2))
        assertEquals("depth=4 命中上界", "新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, depth = 4))
        assertEquals("depth=5 在窗口外（太旧）", "旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, depth = 5))
    }

    @Test
    fun `only minDepth set means no upper bound`() {
        val r = listOf(regex(minDepth = 3))
        assertEquals("旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, depth = 2))
        assertEquals("新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, depth = 30))
    }

    @Test
    fun `only maxDepth set means no lower bound`() {
        val r = listOf(regex(maxDepth = 2))
        assertEquals("新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, depth = 1))
        assertEquals("旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, depth = 3))
    }

    // ==================== 酒馆正则语法兼容 ====================

    @Test
    fun `slash form with flags is honoured`() {
        val r = listOf(regex(findRegex = "/旧/i", replaceString = "新"))
        assertEquals("新", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
        // i 标志要真的生效
        val ci = listOf(regex(findRegex = "/old/i", replaceString = "新"))
        assertEquals("新", "OLD".replaceRegexes(ci, AssistantAffectScope.ASSISTANT, visual = false))
    }

    @Test
    fun `match placeholder is substituted`() {
        val r = listOf(regex(findRegex = "\\d+", replaceString = "[{{match}}]"))
        assertEquals("abc[123]def", "abc123def".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
    }

    @Test
    fun `bad regex does not crash and leaves the text alone`() {
        val r = listOf(regex(findRegex = "([", replaceString = "新"))
        assertEquals("原文不动", "旧", "旧".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
    }

    @Test
    fun `replacement with dollars from html does not throw`() {
        // 酒馆正则的替换串常常是整段 HTML（含 ${i + 4} 这类 JS 模板字符串）
        val r = listOf(regex(findRegex = "TAG", replaceString = "<div>\${i + 4}</div>"))
        assertEquals(
            "<div></div>",
            "TAG".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false),
        )
    }

    @Test
    fun `variable length lookbehind falls back to manual simulation`() {
        // java.util.regex 不支持变长 lookbehind，官方 JS 支持；这里靠手动模拟对齐
        val r = listOf(regex(findRegex = "(?<=ab+)c", replaceString = "X"))
        assertEquals("abbbX", "abbbc".replaceRegexes(r, AssistantAffectScope.ASSISTANT, visual = false))
    }
}
