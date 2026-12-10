package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownInline
import me.rerere.bettertext.markdown.parseMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「文本着色」的纯 JVM 单测：验证把正文切成 对白/旁白（+ 斜体心理）的规则。
 * 渲染部分（解析树改色）没法在纯 JVM 里断言，颜色解析的边界在下面 [parseHexColor] 的用例里覆盖。
 *
 * 符号表与归类按扩展规范 `Markdown.kt:83-88`：`「」『』` 是**括号色**（旁白），
 * 引号 `"" “” «» ＂＂` 才是对白色。
 */
class TextColoringTest {

    private fun segments(text: String): List<Pair<String, TextColorRole?>> =
        TextColoring.segments(text).map { it.text to it.role }

    @Test
    fun `splits dialogue and narration`() {
        assertEquals(
            listOf(
                "他说：" to null,
                "“你好。”" to TextColorRole.DIALOGUE,
                "（笑了笑）" to TextColorRole.NARRATION,
                " *心里发虚*" to null,
            ),
            segments("他说：“你好。”（笑了笑） *心里发虚*"),
        )
    }

    @Test
    fun `segments always rebuild the original text`() {
        val text = "开场白（旁白一）“对白一”（旁白二）*心理*尾巴"
        assertEquals(text, TextColoring.segments(text).joinToString("") { it.text })
    }

    @Test
    fun `plain text has no coloured segment`() {
        assertEquals(listOf("普通的叙述" to null), segments("普通的叙述"))
        assertTrue(TextColoring.spans("普通的叙述").isEmpty())
    }

    @Test
    fun `english double quotes are dialogue and ascii brackets stay plain`() {
        assertEquals(
            listOf(
                "He said " to null,
                "\"hi\"" to TextColorRole.DIALOGUE,
                " (then left)" to null,
            ),
            segments("He said \"hi\" (then left)"),
        )
    }

    @Test
    fun `corner brackets are the bracket colour like standard RP theme`() {
        // 扩展规范 BRACKET_OPENERS 含「『《‹〔｛{，它们都算括号色（旁白），不是对白色
        listOf(
            "「早上好」",
            "『旁白』",
            "《书名》",
            "‹注›",
            "〔提示〕",
            "｛全角｝",
            "{半角}",
            "【强调】",
        ).forEach { text ->
            assertEquals(text, listOf(text to TextColorRole.NARRATION), segments(text))
        }
    }

    @Test
    fun `fullwidth quotes are dialogue`() {
        assertEquals(listOf("＂对白＂" to TextColorRole.DIALOGUE), segments("＂对白＂"))
        assertEquals(listOf("«对白»" to TextColorRole.DIALOGUE), segments("«对白»"))
    }

    @Test
    fun `nested brackets stay one narration span`() {
        assertEquals(
            listOf("（他（她）都笑了）" to TextColorRole.NARRATION),
            segments("（他（她）都笑了）"),
        )
    }

    @Test
    fun `unclosed quote is left alone`() {
        assertEquals(listOf("他说：“你好" to null), segments("他说：“你好"))
    }

    @Test
    fun `empty pair is not coloured`() {
        assertTrue(TextColoring.spans("“”").isEmpty())
        assertTrue(TextColoring.spans("（）").isEmpty())
    }

    @Test
    fun `asterisks are left to markdown italics`() {
        // 斜体色由解析树里的斜体节点负责（扩展规范也是走 Markdown 主题的 italicsText），
        // 这里不再把 `*…*` 当符号扫描，否则会把里面的括号/引号一起吞掉
        assertTrue(TextColoring.spans("**加粗**").isEmpty())
        assertTrue(TextColoring.spans("*心理*").isEmpty())
        assertEquals(
            listOf("*" to null, "（旁白）" to TextColorRole.NARRATION, "*" to null),
            segments("*（旁白）*"),
        )
    }

    @Test
    fun `role filter keeps only the requested kinds`() {
        val text = "“对白”（旁白）*心理*"
        val narrationOnly = TextColoring.spans(text, setOf(TextColorRole.NARRATION))
        assertEquals(1, narrationOnly.size)
        assertEquals("（旁白）", text.substring(narrationOnly.first().start, narrationOnly.first().end))
        assertEquals(TextColorRole.NARRATION, narrationOnly.first().role)

        val dialogueOnly = TextColoring.spans(text, setOf(TextColorRole.DIALOGUE))
        assertEquals(1, dialogueOnly.size)
        assertEquals("“对白”", text.substring(dialogueOnly.first().start, dialogueOnly.first().end))
    }

    @Test
    fun `empty text yields no segments`() {
        assertTrue(TextColoring.segments("").isEmpty())
    }

    @Test
    fun `spans never overlap`() {
        val spans = TextColoring.spans("（旁白“里还有引号”）后接『另一段』")
        spans.zipWithNext().forEach { (left, right) -> assertTrue(left.end <= right.start) }
    }

    @Test
    fun `hex color parsing`() {
        assertEquals(0xFFE18A24.toInt(), parseHexColor("#E18A24")!!.toArgb())
        assertEquals(0xFFFF0000.toInt(), parseHexColor("#F00")!!.toArgb())
        assertEquals(0x80123456.toInt(), parseHexColor("#12345680")!!.toArgb())
        assertNull(parseHexColor(""))
        assertNull(parseHexColor("#12345"))
        assertNull(parseHexColor("#GGGGGG"))
    }

    @Test
    fun `palette is null when text colouring is off`() {
        val setting = me.rerere.rikkahub.data.datastore.DisplaySetting(textColorEnabled = false)
        assertNull(setting.toTextColorPalette(darkMode = true))
    }

    @Test
    fun `palette falls back to defaults then to custom colours`() {
        val fallback = me.rerere.rikkahub.data.datastore.DisplaySetting(textColorEnabled = true)
            .toTextColorPalette(darkMode = true)!!
        assertEquals(0xFFE18A24.toInt(), fallback.dialogue.toArgb())
        assertEquals(0xFF7EAFC4.toInt(), fallback.narration.toArgb())
        assertEquals(0xFFE6D2BE.toInt(), fallback.thought.toArgb())

        // 斜体默认色明暗同值（米色）
        val lightFallback = me.rerere.rikkahub.data.datastore.DisplaySetting(textColorEnabled = true)
            .toTextColorPalette(darkMode = false)!!
        assertEquals(0xFFE6D2BE.toInt(), lightFallback.thought.toArgb())

        val custom = me.rerere.rikkahub.data.datastore.DisplaySetting(
            textColorEnabled = true,
            quoteColor = "#112233",
            bracketColor = "#445566",
            italicsColor = "#778899",
        ).toTextColorPalette(darkMode = false)!!
        assertEquals(0xFF112233.toInt(), custom.dialogue.toArgb())
        assertEquals(0xFF445566.toInt(), custom.narration.toArgb())
        assertEquals(0xFF778899.toInt(), custom.thought.toArgb())
    }

    // ---- 解析树改色：用 bettertext 自己的解析器跑一遍，验证引号对白、括号旁白和斜体心理都被补上颜色 ----

    private val palette = TextColorPalette(
        dialogue = Color(0xFFFF0000),
        narration = Color(0xFF00FF00),
        thought = Color(0xFF0000FF),
    )

    private fun List<MarkdownInline>.plain(): String = joinToString("") { inline ->
        when (inline) {
            is MarkdownInline.Text -> inline.text
            is MarkdownInline.Styled -> inline.children.plain()
            else -> ""
        }
    }

    private fun List<MarkdownInline>.styledColors(): List<Color> =
        mapNotNull { inline ->
            when (inline) {
                // 没设颜色的样式节点用 Color.Unspecified 表示
                is MarkdownInline.Styled -> inline.style.color.takeIf { it != Color.Unspecified }
                else -> null
            }
        }

    @Test
    fun `narration text is wrapped into a coloured inline`() {
        val inlines = colorizeText("前（旁白）后", palette)
        assertEquals(3, inlines.size)
        assertEquals("前", (inlines[0] as MarkdownInline.Text).text)
        val styled = inlines[1] as MarkdownInline.Styled
        assertEquals(palette.narration, styled.style.color)
        assertEquals("（旁白）", (styled.children.single() as MarkdownInline.Text).text)
        assertEquals("后", (inlines[2] as MarkdownInline.Text).text)
    }

    @Test
    fun `plain text stays a single text node`() {
        val inlines = colorizeText("没有括号", palette)
        assertEquals(1, inlines.size)
        assertEquals("没有括号", (inlines.single() as MarkdownInline.Text).text)
    }

    @Test
    fun `parsed document gets dialogue narration and italic colours`() {
        val document = parseMarkdown("“对白” 前（旁白）后 *心理*", true, false)
        val colored = document.withTextColors(palette)

        val paragraph = colored.blocks.filterIsInstance<MarkdownBlock.Paragraph>().single()
        // 正文一个字都不能少、也不能多（`*心理*` 的星号是排版符号，解析后会去掉）
        assertEquals("“对白” 前（旁白）后 心理", paragraph.content.plain())
        // 对白、括号旁白、心理描写各染上一段（对白不再依赖 enableQuoteHighlight，
        // 只要总开关开着就染色，和扩展规范一致）
        val colors = paragraph.content.styledColors()
        assertTrue(colors.contains(palette.dialogue))
        assertTrue(colors.contains(palette.narration))
        assertTrue(colors.contains(palette.thought))
    }
}
