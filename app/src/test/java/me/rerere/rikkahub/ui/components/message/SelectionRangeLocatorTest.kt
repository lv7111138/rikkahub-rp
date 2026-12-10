package me.rerere.rikkahub.ui.components.message

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 选段定位器单测：把气泡中 Markdown 渲染后的选中文字映射回原文精确偏移。
 */
class SelectionRangeLocatorTest {

    @Test
    fun `locates exact substring in plain text`() {
        val raw = "夜风起了，她顿了顿，低声道：\"别走。\"说完转身进了屋。"
        val span = SelectionRangeLocator.locate(raw, "她顿了顿，低声道：\"别走。\"")
        assertNotNull(span)
        assertEquals("她顿了顿，低声道：\"别走。\"", raw.substring(span!!.start, span.end))
    }

    @Test
    fun `disambiguates repeated phrase using prefix and suffix context`() {
        val raw = buildString {
            append("第一幕：清晨的院子里，她点了点头，转身去倒茶。")
            append("中间隔了很多字。".repeat(30))
            append("第二幕：深夜的廊下，她点了点头，把信封塞进袖口。")
            append("后面又有很多字。".repeat(30))
            append("第三幕：临走前，她点了点头，没再回头。")
        }
        val span = SelectionRangeLocator.locate(
            rawText = raw,
            selectedText = "她点了点头",
            prefixContext = "第二幕：深夜的廊下，",
            suffixContext = "，把信封塞进袖口。",
        )
        assertNotNull(span)
        assertEquals("她点了点头", raw.substring(span!!.start, span.end))
        val secondIdx = raw.indexOf("第二幕：深夜的廊下，她点了点头") + "第二幕：深夜的廊下，".length
        assertEquals(secondIdx, span.start)

        // 无前后文时，仅凭气泡中的纵向相对位置也能选中第三幕那一处
        val thirdSpan = SelectionRangeLocator.locate(
            rawText = raw,
            selectedText = "她点了点头",
            verticalRatio = 0.96f,
        )
        assertNotNull(thirdSpan)
        val thirdIdx = raw.indexOf("第三幕：临走前，她点了点头") + "第三幕：临走前，".length
        assertEquals(thirdIdx, thirdSpan!!.start)
    }

    @Test
    fun `maps selection across markdown emphasis bold and scene tags with balanced delimiters`() {
        val raw = "<scene 开心>沈青璃</scene>\n*夜风起了*，她**指尖一颤**，低声说：\"没关系。\""
        val span = SelectionRangeLocator.locate(
            rawText = raw,
            selectedText = "夜风起了，她指尖一颤，低声说：\"没关系。\"",
        )
        assertNotNull(span)
        assertEquals("*夜风起了*，她**指尖一颤**，低声说：\"没关系。\"", raw.substring(span!!.start, span.end))

        // 仅选中斜体内部整句时，保留外侧 * 不破坏原斜体格式
        val innerSpan = SelectionRangeLocator.locate(
            rawText = raw,
            selectedText = "夜风起了",
        )
        assertNotNull(innerSpan)
        assertEquals("夜风起了", raw.substring(innerSpan!!.start, innerSpan.end))

        // 选区右边界落在加粗末尾时，补齐闭合 **
        val rightSpan = SelectionRangeLocator.locate(
            rawText = raw,
            selectedText = "她指尖一颤",
        )
        assertNotNull(rightSpan)
        assertEquals("她**指尖一颤**", raw.substring(rightSpan!!.start, rightSpan.end))
    }

    @Test
    fun `maps selection across markdown blockquote heading and multi paragraph newline difference`() {
        val raw = "## 第三章\n\n> 旧巷里灯光昏黄。\n\n她推开门，听见屋内有人轻笑。"
        // BetterText 跨块复制可能把 \n\n 拼成单个 \n，且不含 ## 和 >
        val span = SelectionRangeLocator.locate(
            rawText = raw,
            selectedText = "旧巷里灯光昏黄。\n她推开门，听见屋内有人轻笑。",
        )
        assertNotNull(span)
        assertEquals("旧巷里灯光昏黄。\n\n她推开门，听见屋内有人轻笑。", raw.substring(span!!.start, span.end))
    }

    @Test
    fun `maps selection containing markdown link label`() {
        val raw = "她翻开[旧日记](https://example.com/diary)，看到泛黄的字迹。"
        val span = SelectionRangeLocator.locate(
            rawText = raw,
            selectedText = "翻开旧日记，看到泛黄",
        )
        assertNotNull(span)
        assertEquals("翻开[旧日记](https://example.com/diary)，看到泛黄", raw.substring(span!!.start, span.end))
    }

    @Test
    fun `falls back to boundary anchors when middle text was altered by display regex`() {
        val raw = "她缓缓走上台阶，手里攥着<status>血量80</status>那枚已经冰凉的铜钥匙，在门前停住了脚步。"
        val renderedSelection = "她缓缓走上台阶，手里攥着【状态栏已渲染】那枚已经冰凉的铜钥匙，在门前停住了脚步。"
        val span = SelectionRangeLocator.locate(
            rawText = raw,
            selectedText = renderedSelection,
        )
        assertNotNull(span)
        assertEquals(raw, raw.substring(span!!.start, span.end))
    }

    @Test
    fun `returns null when text cannot be located at all`() {
        val raw = "这是一段完全不相关的正文内容。"
        assertNull(SelectionRangeLocator.locate(raw, "彻底不存在的纯虚构句子"))
        assertNull(SelectionRangeLocator.locate(raw, "   "))
    }
}
