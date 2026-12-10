package me.rerere.rikkahub.ui.components.richtext

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.bettertext.highlight.CodeHighlighter
import me.rerere.bettertext.highlight.HighlightTextColorPalette
import me.rerere.bettertext.highlight.LocalCodeHighlighter
import me.rerere.bettertext.highlight.MAX_HIGHLIGHTED_LENGTH
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownDocument
import me.rerere.bettertext.markdown.parseMarkdown

private const val MARKDOWN_CACHE_CAPACITY = 160
private const val HIGHLIGHT_CACHE_CAPACITY = 160

private class BoundedLruCache<K, V>(private val maxEntries: Int) {
    private val lock = Any()
    private val map = LinkedHashMap<K, V>(maxEntries, 0.75f, true)

    fun get(key: K): V? = synchronized(lock) { map[key] }

    fun put(key: K, value: V) = synchronized(lock) {
        map[key] = value
        if (map.size > maxEntries) {
            val eldest = map.entries.iterator().next().key
            map.remove(eldest)
        }
    }

    fun clear() = synchronized(lock) { map.clear() }
}

private data class MarkdownDocKey(
    val content: String,
    val softBreakAsLineBreak: Boolean,
)

private data class ColoredDocKey(
    val content: String,
    val softBreakAsLineBreak: Boolean,
    val palette: TextColorPalette,
)

private data class HighlightCacheKey(
    val code: String,
    val language: String,
    val colors: HighlightTextColorPalette,
)

private val parsedDocCache = BoundedLruCache<MarkdownDocKey, MarkdownDocument>(MARKDOWN_CACHE_CAPACITY)
private val coloredDocCache = BoundedLruCache<ColoredDocKey, MarkdownDocument>(MARKDOWN_CACHE_CAPACITY)
private val highlightedCodeCache = BoundedLruCache<HighlightCacheKey, AnnotatedString>(HIGHLIGHT_CACHE_CAPACITY)

/**
 * 静态消息的 Markdown 解析缓存：跳过 `rememberMarkdownDocument` 在每条历史消息上创建的
 * `MarkdownStreamParser` 与后台协程，并允许列表打开时在后台线程预热屏幕外消息。
 */
internal fun getOrParseMarkdownDocument(
    content: String,
    softBreakAsLineBreak: Boolean = true,
): MarkdownDocument {
    val key = MarkdownDocKey(content, softBreakAsLineBreak)
    parsedDocCache.get(key)?.let { return it }
    val parsed = parseMarkdown(content, softBreakAsLineBreak)
    parsedDocCache.put(key, parsed)
    return parsed
}

/** 静态消息的着色 Markdown 树缓存，避免滚动预取时在主线程重复扫描 AST 补色。 */
internal fun getOrColorizeMarkdownDocument(
    content: String,
    softBreakAsLineBreak: Boolean = true,
    palette: TextColorPalette,
): MarkdownDocument {
    val key = ColoredDocKey(content, softBreakAsLineBreak, palette)
    coloredDocCache.get(key)?.let { return it }
    val colored = getOrParseMarkdownDocument(content, softBreakAsLineBreak).withTextColors(palette)
    coloredDocCache.put(key, colored)
    return colored
}

internal fun shouldHighlightCode(
    highlighter: CodeHighlighter,
    code: String,
    language: String,
): Boolean {
    if (code.isEmpty() || code.length > MAX_HIGHLIGHTED_LENGTH) return false
    if (language.isBlank()) return false
    if (language.equals("plaintext", ignoreCase = true) || language.equals("text", ignoreCase = true)) {
        return false
    }
    return synchronized(highlighter) { highlighter.supports(language) }
}

internal fun getCachedHighlightedCode(
    code: String,
    language: String,
    colors: HighlightTextColorPalette,
): AnnotatedString? {
    return highlightedCodeCache.get(HighlightCacheKey(code, language.lowercase(), colors))
}

/**
 * 线程安全的代码高亮与 LRU 缓存。
 * BetterText 的 `HighlightEngine.compiledRoots` 是非线程安全 HashMap，跨后台预热与主线程调用需加锁保护。
 */
internal fun highlightCodeCached(
    highlighter: CodeHighlighter,
    code: String,
    language: String,
    colors: HighlightTextColorPalette,
): AnnotatedString {
    if (!shouldHighlightCode(highlighter, code, language)) {
        return AnnotatedString(code)
    }
    val normalizedLang = language.lowercase()
    val key = HighlightCacheKey(code, normalizedLang, colors)
    highlightedCodeCache.get(key)?.let { return it }
    val highlighted = synchronized(highlighter) {
        highlighter.highlightToAnnotatedString(code, normalizedLang, colors)
    }
    highlightedCodeCache.put(key, highlighted)
    return highlighted
}

/**
 * 异步 + 缓存的代码语法高亮：
 * - 命中缓存或无需高亮时首帧零耗时直接返回；
 * - 未命中时首帧立即渲染等宽纯文本（行高与行数一致，不引起高度跳动），同时在 `Dispatchers.Default` 完成高亮并写入缓存。
 */
@Composable
internal fun rememberAsyncHighlightedCode(
    code: String,
    language: String,
    colors: HighlightTextColorPalette,
): AnnotatedString {
    val highlighter = LocalCodeHighlighter.current
    val needsHighlight = remember(highlighter, code, language) {
        shouldHighlightCode(highlighter, code, language)
    }
    if (!needsHighlight) {
        return remember(code) { AnnotatedString(code) }
    }
    val cached = remember(code, language, colors) {
        getCachedHighlightedCode(code, language, colors)
    }
    if (cached != null) {
        return cached
    }
    val highlighted by produceState(
        initialValue = AnnotatedString(code),
        key1 = highlighter,
        key2 = code,
        key3 = language to colors,
    ) {
        value = withContext(Dispatchers.Default) {
            highlightCodeCached(highlighter, code, language, colors)
        }
    }
    return highlighted
}

/**
 * 把整块高亮后的 [AnnotatedString] 按行切片，保留跨行 Span 样式。
 * 行为对齐 `String.lines()`，避免 `showLineNumbers && autoWrap` 时逐行重复调用高亮引擎。
 */
internal fun splitAnnotatedStringByLines(text: AnnotatedString): List<AnnotatedString> {
    val raw = text.text
    if (raw.isEmpty()) return listOf(text)
    val result = ArrayList<AnnotatedString>()
    var start = 0
    var i = 0
    val len = raw.length
    while (i < len) {
        val ch = raw[i]
        if (ch == '\n' || ch == '\r') {
            result.add(text.subSequence(start, i))
            if (ch == '\r' && i + 1 < len && raw[i + 1] == '\n') {
                i += 2
            } else {
                i += 1
            }
            start = i
        } else {
            i += 1
        }
    }
    result.add(text.subSequence(start, len))
    return result
}

/** 单次线性扫描计算折叠前预览文本及是否超出折叠行数，避免为长代码块整段 `lines()` 切分。 */
internal fun collapseCodePreview(code: String, maxLines: Int): Pair<String, Boolean> {
    if (maxLines <= 0) return "" to code.isNotEmpty()
    var linesSeen = 1
    var i = 0
    val len = code.length
    while (i < len) {
        val ch = code[i]
        if (ch == '\n' || ch == '\r') {
            if (linesSeen == maxLines) {
                return code.substring(0, i) to true
            }
            linesSeen++
            if (ch == '\r' && i + 1 < len && code[i + 1] == '\n') { i += 2 } else { i += 1 }
        } else {
            i += 1
        }
    }
    return code to false
}

/** 统计文本行数（对齐 `String.lines().size`），零中间列表分配。 */
internal fun countCodeLines(code: String): Int {
    if (code.isEmpty()) return 1
    var count = 1
    var i = 0
    val len = code.length
    while (i < len) {
        val ch = code[i]
        if (ch == '\n' || ch == '\r') {
            count++
            if (ch == '\r' && i + 1 < len && code[i + 1] == '\n') { i += 2 } else { i += 1 }
        } else {
            i += 1
        }
    }
    return count
}

internal fun collectCodeBlocks(blocks: List<MarkdownBlock>): List<MarkdownBlock.CodeBlock> {
    val out = ArrayList<MarkdownBlock.CodeBlock>()
    fun visit(list: List<MarkdownBlock>) {
        for (block in list) {
            when (block) {
                is MarkdownBlock.CodeBlock -> out.add(block)
                is MarkdownBlock.Quote -> visit(block.children)
                is MarkdownBlock.ListBlock -> block.items.forEach { visit(it.children) }
                is MarkdownBlock.Details -> visit(block.children)
                else -> Unit
            }
        }
    }
    visit(blocks)
    return out
}

/**
 * 后台预热静态消息的 Markdown AST、文本着色树及内嵌代码块语法高亮，
 * 让列表首次向上滚动预取屏幕外消息时直接命中内存缓存，消除主线程解析/高亮顿挫。
 */
suspend fun prewarmMarkdownRenderCache(
    contents: List<String>,
    palette: TextColorPalette?,
    codePalette: HighlightTextColorPalette,
    highlighter: CodeHighlighter,
    collapseLines: Int? = null,
    softBreakAsLineBreak: Boolean = true,
) = withContext(Dispatchers.Default) {
    for (content in contents) {
        ensureActive()
        if (content.isBlank()) continue
        val doc = if (palette != null) {
            getOrColorizeMarkdownDocument(content, softBreakAsLineBreak, palette)
        } else {
            getOrParseMarkdownDocument(content, softBreakAsLineBreak)
        }
        for (codeBlock in collectCodeBlocks(doc.blocks)) {
            ensureActive()
            val lang = codeBlock.language ?: "plaintext"
            val displayCode = if (collapseLines != null) {
                collapseCodePreview(codeBlock.code, collapseLines).first
            } else {
                codeBlock.code
            }
            highlightCodeCached(highlighter, displayCode, lang, codePalette)
        }
    }
}

/**
 * 按需挂载的文档创建器：仅在用户点击保存按钮时注册 ActivityResultLauncher，
 * 避免每个代码块/表格在列表滚动进入组合时反复向 ActivityResultRegistry 注册与反注册。
 */
@Composable
internal fun OnDemandCreateDocumentEffect(
    mimeType: String,
    fileName: String,
    onWrite: suspend (Uri) -> Unit,
    onFinished: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latestWrite by rememberUpdatedState(onWrite)
    val latestFinished by rememberUpdatedState(onFinished)
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(mimeType)
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    latestWrite(uri)
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    withContext(Dispatchers.Main) { latestFinished() }
                }
            }
        } else {
            latestFinished()
        }
    }
    LaunchedEffect(fileName) {
        launcher.launch(fileName)
    }
}

internal fun clearMarkdownRenderCacheForTest() {
    parsedDocCache.clear()
    coloredDocCache.clear()
    highlightedCodeCache.clear()
}
