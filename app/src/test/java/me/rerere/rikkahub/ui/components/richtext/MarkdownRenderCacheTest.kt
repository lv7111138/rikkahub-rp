package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.test.runTest
import me.rerere.bettertext.highlight.CodeHighlighter
import me.rerere.bettertext.highlight.HighlightTextColorPalette
import me.rerere.bettertext.highlight.MAX_HIGHLIGHTED_LENGTH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MarkdownRenderCacheTest {
    private val palette = TextColorPalette(
        dialogue = Color(0xFF112233),
        narration = Color(0xFF445566),
        thought = Color(0xFF778899),
    )
    private val highlighter = CodeHighlighter()

    @Before
    fun setup() {
        clearMarkdownRenderCacheForTest()
    }

    @Test
    fun parsedAndColorizedDocuments_areCachedAcrossLookups() {
        val md = """
            「你好，世界」

            *他在心里默念*

            ```json
            {"hp": 100, "mp": 50}
            ```
        """.trimIndent()

        val parsed1 = getOrParseMarkdownDocument(md)
        val parsed2 = getOrParseMarkdownDocument(md)
        assertSame(parsed1, parsed2)

        val colored1 = getOrColorizeMarkdownDocument(md, palette = palette)
        val colored2 = getOrColorizeMarkdownDocument(md, palette = palette)
        assertSame(colored1, colored2)
    }

    @Test
    fun highlightCodeCached_cachesSupportedLanguagesAndSkipsPlainOrOversized() {
        val json = "{\"hp\": 100, \"status\": \"ok\"}"
        assertNull(getCachedHighlightedCode(json, "json", HighlightTextColorPalette.Default))

        val first = highlightCodeCached(highlighter, json, "JSON", HighlightTextColorPalette.Default)
        val cached = getCachedHighlightedCode(json, "json", HighlightTextColorPalette.Default)
        assertSame(first, cached)
        assertEquals(json, first.text)
        assertTrue(first.spanStyles.isNotEmpty())

        assertFalse(shouldHighlightCode(highlighter, "plain text", "plaintext"))
        assertFalse(shouldHighlightCode(highlighter, "a".repeat(MAX_HIGHLIGHTED_LENGTH + 1), "json"))
    }

    @Test
    fun prewarmMarkdownRenderCache_populatesDocumentAndNestedCodeBlocks() = runTest {
        val statusCode = "hp: 100\nlocation: tavern"
        val md = """
            角色推门而入。

            > ```yaml
            > hp: 100
            > location: tavern
            > ```
        """.trimIndent()

        assertNull(getCachedHighlightedCode(statusCode, "yaml", HighlightTextColorPalette.Default))
        prewarmMarkdownRenderCache(
            contents = listOf(md),
            palette = palette,
            codePalette = HighlightTextColorPalette.Default,
            highlighter = highlighter,
        )
        val cached = getCachedHighlightedCode(statusCode, "yaml", HighlightTextColorPalette.Default)
        assertNotNull(cached)
        assertEquals(statusCode, cached!!.text)
    }

    @Test
    fun splitAnnotatedStringByLines_preservesSpansAndMatchesStringLines() {
        val text = buildAnnotatedString {
            withStyle(SpanStyle(color = Color.Red)) {
                append("line1\nline2\r\n")
            }
            withStyle(SpanStyle(color = Color.Blue)) {
                append("line3\n")
            }
        }
        val lines = splitAnnotatedStringByLines(text)
        assertEquals(listOf("line1", "line2", "line3", ""), lines.map { it.text })
        assertEquals(Color.Red, lines[0].spanStyles.single().item.color)
        assertEquals(Color.Red, lines[1].spanStyles.single().item.color)
        assertEquals(Color.Blue, lines[2].spanStyles.single().item.color)
        assertEquals(listOf(""), splitAnnotatedStringByLines(AnnotatedString("")).map { it.text })
    }

    @Test
    fun collapseCodePreviewAndCountCodeLines_matchLineSemantics() {
        val code = "l1\nl2\r\nl3\nl4"
        assertEquals(4, countCodeLines(code))
        assertEquals(1, countCodeLines(""))
        assertEquals(2, countCodeLines("a\n"))

        val (preview2, truncated2) = collapseCodePreview(code, 2)
        assertEquals("l1\nl2", preview2)
        assertTrue(truncated2)

        val (preview4, truncated4) = collapseCodePreview(code, 4)
        assertEquals(code, preview4)
        assertFalse(truncated4)
    }
}
