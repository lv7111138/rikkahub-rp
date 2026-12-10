package me.rerere.rikkahub.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 编辑页的两个纯函数：`findRegex` 合法性校验 + 「测试这段正则」预览。
 *
 * 它们必须与运行时（`AssistantRegexEngine.kt`）判定一致：
 * 界面说非法 → 聊天里确实不动；界面说合法 → 聊天里确实会替换。
 */
class AssistantRegexValidationTest {

    private fun regex(
        findRegex: String,
        replaceString: String = "X",
        enabled: Boolean = true,
    ) = AssistantRegex(
        id = Uuid.random(),
        name = "正则",
        enabled = enabled,
        findRegex = findRegex,
        replaceString = replaceString,
        affectingScope = setOf(AssistantAffectScope.ASSISTANT),
    )

    // ==================== 校验 ====================

    @Test
    fun `empty pattern is not an error`() {
        assertEquals(RegexValidation.Empty, validateFindRegex(""))
        assertEquals(RegexValidation.Empty, validateFindRegex("   "))
        assertFalse(validateFindRegex("").isError)
    }

    @Test
    fun `plain pattern is valid`() {
        assertEquals(RegexValidation.Valid, validateFindRegex("\\d+"))
        assertEquals(RegexValidation.Valid, validateFindRegex("<status>([\\s\\S]*?)</status>"))
    }

    @Test
    fun `slash form with flags is valid`() {
        assertEquals(RegexValidation.Valid, validateFindRegex("/old/i"))
        assertEquals(RegexValidation.Valid, validateFindRegex("/(?<=x)y/gims"))
        // 前后空白不影响判定（输入框里常带）
        assertEquals(RegexValidation.Valid, validateFindRegex("  /abc/i  "))
    }

    @Test
    fun `unknown flag is reported as invalid`() {
        val result = validateFindRegex("/abc/z")
        assertTrue(result is RegexValidation.Invalid)
        assertTrue("要能给出人话原因", (result as RegexValidation.Invalid).message.isNotEmpty())
        assertTrue(result.isError)
    }

    @Test
    fun `broken group is reported as invalid and never crashes`() {
        val result = validateFindRegex("([")
        assertTrue(result is RegexValidation.Invalid)
        assertTrue(result.isError)
        // 同一个函数连续调用不抛异常（输入框每个字符都会调一次）
        validateFindRegex("(")
        validateFindRegex("[a-")
        validateFindRegex("\\")
    }

    @Test
    fun `variable length lookbehind is a warning not an error`() {
        // java.util.regex 编不过，但引擎按官方 JS 语义模拟，实际可用
        val result = validateFindRegex("(?<=ab+)c")
        assertTrue(result is RegexValidation.Warning)
        assertFalse("能用的规则不该标红", result.isError)
    }

    // ==================== 预览 ====================

    @Test
    fun `preview replaces and counts matches`() {
        val preview = runRegexPreview(regex("\\d+", "#"), "a1b22c333")
        assertEquals("a#b#c#", preview.output)
        assertEquals(3, preview.matchCount)
        assertTrue(preview.hasMatch)
        assertNull(preview.error)
    }

    @Test
    fun `preview keeps the match placeholder`() {
        val preview = runRegexPreview(regex("\\d+", "[{{match}}]"), "a1b22")
        assertEquals("a[1]b[22]", preview.output)
    }

    @Test
    fun `preview works for a disabled rule`() {
        // 关掉的规则也要能测：预览只看正则本身，不看 enabled
        val preview = runRegexPreview(regex("abc", "x", enabled = false), "abc")
        assertEquals("x", preview.output)
        assertEquals(1, preview.matchCount)
    }

    @Test
    fun `preview reports invalid pattern without touching the text`() {
        val preview = runRegexPreview(regex("([", "x"), "原文")
        assertEquals("原文", preview.output)
        assertEquals(0, preview.matchCount)
        assertNotNull("非法正则要带原因给红字提示", preview.error)
    }

    @Test
    fun `preview of an empty pattern returns the input`() {
        val preview = runRegexPreview(regex(""), "原文")
        assertEquals("原文", preview.output)
        assertEquals(0, preview.matchCount)
        assertNull(preview.error)
    }

    @Test
    fun `preview follows the runtime for variable lookbehind`() {
        val preview = runRegexPreview(regex("(?<=ab+)c", "X"), "abbbc")
        assertEquals("abbbX", preview.output)
        assertNotNull("这条走模拟，要带提示", preview.warning)
        assertNull(preview.error)
    }

    @Test
    fun `preview handles html replacement strings`() {
        val preview = runRegexPreview(
            regex("TAG", "<div>${'$'}{i + 4}</div>"),
            "TAG",
        )
        assertEquals("<div></div>", preview.output)
    }
}
