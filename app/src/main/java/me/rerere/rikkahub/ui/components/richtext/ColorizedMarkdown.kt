package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import me.rerere.bettertext.markdown.Markdown
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownComponents
import me.rerere.bettertext.markdown.MarkdownDocument
import me.rerere.bettertext.markdown.MarkdownInline
import me.rerere.bettertext.markdown.MarkdownTheme
import me.rerere.bettertext.markdown.rememberMarkdownDocument
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.theme.LocalDarkMode

/** 文本着色用的三种颜色（已解析成 [Color]，关掉着色时整份是 null）。 */
data class TextColorPalette(
    val dialogue: Color,
    val narration: Color,
    val thought: Color,
)

/**
 * 渲染阶段染对白与旁白：扩展规范那边对白只要总开关开着就染色、不需要额外开关，
 * 这里也一样 —— 引号/括号的判定与配色都由 [TextColoring] 一份规则决定。
 * 心理描写不是符号扫描：解析树里的斜体节点直接改色。
 */
private val RENDER_ROLES: Set<TextColorRole> = setOf(TextColorRole.DIALOGUE, TextColorRole.NARRATION)

/**
 * 应用内的 Markdown 渲染入口里带「文本着色」的那一层：
 * 开着着色时把解析树按类型补上颜色，关着时原样交给 [MaterialMarkdown]。
 *
 * 上游的 Markdown 解析/排版在 bettertext 里，引号和斜体在解析阶段就变成了样式节点，
 * 外部能插手的只有解析树本身和主题里的 `quotedText`。这里选择**全部走解析树**：
 * 括号旁白、引号对白、斜体心理都在 [withTextColors] 里按 [TextColoring] 的归类补色，
 * 而不是像旧分支那样往正文里塞 `<span style="color:…">`。
 */
@Composable
fun ColorizedMarkdown(
    content: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    theme: MarkdownTheme,
    components: MarkdownComponents,
    streaming: Boolean = false,
) {
    val palette = rememberTextColorPalette()
    if (palette == null) {
        MaterialMarkdown(
            content = content,
            modifier = modifier,
            style = style,
            theme = theme,
            components = components,
            streaming = streaming,
        )
        return
    }

    // 对白色改由解析树负责（和括号色共用同一套符号表），所以这里把主题自带的 `quotedText`
    // 关掉：它只认引号对（分不清 `「」『』` 应该是括号色），还会盖住我们在树里补的颜色。
    // 关掉文本着色时仍然交给 [MaterialMarkdown] + 上游 `enableQuoteHighlight`，那条链路不变。
    val coloredTheme = remember(theme) {
        theme.copy(quotedText = null)
    }
    // 本项目：静态历史消息走共享 LRU 缓存直接渲染，跳过 rememberMarkdownDocument 的流式解析器与后台协程；流式生成保持原链路
    val coloredDocument = if (streaming) {
        val document = rememberMarkdownDocument(content, true, true)
        remember(document, palette) { document.withTextColors(palette) }
    } else {
        remember(content, palette) { getOrColorizeMarkdownDocument(content, true, palette) }
    }

    // 和 MaterialMarkdown 里一样：正文颜色没有显式指定时跟随 LocalContentColor
    val merged = LocalTextStyle.current.merge(style)
    val resolved = merged.copy(color = merged.color.takeOrElse { LocalContentColor.current })
    ProvideTextStyle(resolved) {
        Markdown(coloredDocument, modifier, resolved, coloredTheme, components)
    }
}

/** 从设置里取着色配置；总开关关着、或者三种颜色都解析失败时返回 null。 */
@Composable
fun rememberTextColorPalette(): TextColorPalette? {
    val displaySetting = LocalSettings.current.displaySetting
    val darkMode = LocalDarkMode.current
    return remember(displaySetting, darkMode) { displaySetting.toTextColorPalette(darkMode) }
}

/** 设置项 → 调色板；纯计算，给单测和 [rememberTextColorPalette] 共用。 */
internal fun DisplaySetting.toTextColorPalette(darkMode: Boolean): TextColorPalette? {
    if (!textColorEnabled) return null
    return TextColorPalette(
        dialogue = parseHexColor(quoteColor) ?: parseHexColor(
            if (darkMode) TextColoring.DEFAULT_DIALOGUE_COLOR_DARK else TextColoring.DEFAULT_DIALOGUE_COLOR_LIGHT
        )!!,
        narration = parseHexColor(bracketColor) ?: parseHexColor(
            if (darkMode) TextColoring.DEFAULT_NARRATION_COLOR_DARK else TextColoring.DEFAULT_NARRATION_COLOR_LIGHT
        )!!,
        thought = parseHexColor(italicsColor) ?: parseHexColor(
            if (darkMode) TextColoring.DEFAULT_THOUGHT_COLOR_DARK else TextColoring.DEFAULT_THOUGHT_COLOR_LIGHT
        )!!,
    )
}

/**
 * 解析 `#RGB` / `#RRGGBB` / `#RRGGBBAA`（CSS 的透明度和上游的颜色代码一样排在最后）。
 *
 * 自己解析而不用 `android.graphics.Color.parseColor`，是为了这段逻辑能在纯 JVM 单测里跑。
 */
fun parseHexColor(value: String): Color? {
    val hex = value.trim().removePrefix("#")
    if (hex.length != 3 && hex.length != 6 && hex.length != 8) return null
    if (hex.any { it.digitToIntOrNull(16) == null }) return null
    val expanded = if (hex.length == 3) hex.map { "$it$it" }.joinToString("") else hex
    val withAlpha = if (expanded.length == 6) "$expanded" + "FF" else expanded
    val rgba = withAlpha.toLongOrNull(16) ?: return null
    return Color(
        red = ((rgba shr 24) and 0xFF).toInt(),
        green = ((rgba shr 16) and 0xFF).toInt(),
        blue = ((rgba shr 8) and 0xFF).toInt(),
        alpha = (rgba and 0xFF).toInt(),
    )
}

/** 给整份解析树补颜色：段落/标题/列表/引用/折叠块里的正文都会走到。 */
internal fun MarkdownDocument.withTextColors(palette: TextColorPalette): MarkdownDocument =
    copy(blocks = blocks.map { it.withTextColors(palette) })

private fun MarkdownBlock.withTextColors(palette: TextColorPalette): MarkdownBlock = when (this) {
    is MarkdownBlock.Paragraph -> copy(content = content.withTextColors(palette))
    is MarkdownBlock.Heading -> copy(content = content.withTextColors(palette))
    is MarkdownBlock.Quote -> copy(children = children.map { it.withTextColors(palette) })
    is MarkdownBlock.Container -> copy(children = children.map { it.withTextColors(palette) })
    is MarkdownBlock.ListBlock -> copy(
        items = items.map { item -> item.copy(children = item.children.map { it.withTextColors(palette) }) }
    )
    is MarkdownBlock.Details -> copy(
        summary = summary.withTextColors(palette),
        children = children.map { it.withTextColors(palette) },
    )
    // 代码块、表格、分割线不动：里面是数据不是正文
    else -> this
}

private fun List<MarkdownInline>.withTextColors(palette: TextColorPalette): List<MarkdownInline> =
    flatMap { it.withTextColors(palette) }

private fun MarkdownInline.withTextColors(palette: TextColorPalette): List<MarkdownInline> = when (this) {
    is MarkdownInline.Text -> colorizeText(text, palette)
    is MarkdownInline.Styled -> {
        // `*心理*` 在解析树里是斜体节点，把颜色补到它自己的样式上，斜体保留
        val colored = if (style.fontStyle == FontStyle.Italic) style.copy(color = palette.thought) else style
        listOf(copy(style = colored, children = children.withTextColors(palette)))
    }
    is MarkdownInline.Link -> listOf(copy(children = children.withTextColors(palette)))
    // 行内代码、图片、公式保持原样
    else -> listOf(this)
}

/**
 * 把一段纯文本按 [TextColoring] 的归类切开：命中的片段包成带颜色的样式节点
 * （对白引号 → 对白色，括号 → 括号色，和扩展规范同一套符号表）。
 */
internal fun colorizeText(text: String, palette: TextColorPalette): List<MarkdownInline> {
    val spans = TextColoring.spans(text, RENDER_ROLES)
    if (spans.isEmpty()) return listOf(MarkdownInline.Text(text))
    val inlines = ArrayList<MarkdownInline>(spans.size * 2 + 1)
    var cursor = 0
    for (span in spans) {
        if (span.start > cursor) {
            inlines += MarkdownInline.Text(text.substring(cursor, span.start))
        }
        inlines += MarkdownInline.Styled(
            style = SpanStyle(color = span.role.colorOf(palette)),
            children = listOf(MarkdownInline.Text(text.substring(span.start, span.end))),
        )
        cursor = span.end
    }
    if (cursor < text.length) {
        inlines += MarkdownInline.Text(text.substring(cursor))
    }
    return inlines
}

/** 片段类型 → 调色板里对应的颜色。 */
private fun TextColorRole.colorOf(palette: TextColorPalette): Color = when (this) {
    TextColorRole.DIALOGUE -> palette.dialogue
    TextColorRole.NARRATION -> palette.narration
    TextColorRole.THOUGHT -> palette.thought
}
