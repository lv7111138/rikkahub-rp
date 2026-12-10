package me.rerere.rikkahub.ui.components.richtext

/**
 * 正文片段的类型：引号里的对白、括号里的旁白、斜体里的心理描写。
 *
 * 「文本着色」功能按这个类型决定用哪种颜色，渲染入口见 [ColorizedMarkdown]。
 */
enum class TextColorRole {
    DIALOGUE,
    NARRATION,
    /** 斜体（`*心理*`）：不走符号扫描，由解析树里的斜体节点直接改色。 */
    THOUGHT,
}

/** 原文里一段被判成 [role] 的区间；[start] 含外层符号，[end] 不含（等同 substring 的区间）。 */
data class TextColorSpan(val start: Int, val end: Int, val role: TextColorRole)

/** 切好的一段正文；[role] 为 null 表示原样显示。 */
data class TextColorSegment(val text: String, val role: TextColorRole?)

/**
 * 「文本着色」的纯逻辑部分：只做字符串切分，不碰 Compose / Android，方便纯 JVM 单测。
 *
 * 符号表与归类**照扩展规范**（`ui/components/richtext/Markdown.kt:83-88,265-312`）：
 * - 括号 → **括号色**：`（【「『《‹〔｛{`（扩展规范 `BRACKET_OPENERS`；`「」『』` 在这里是括号色，
 *   不是对白色）
 * - 引号 → **对白色**：`"`、`“”`、`«»`、`＂＂`（扩展规范 `QUOTE_PATTERN`）
 *
 * 与扩展规范一致的两条行为约定：
 * - 对白/旁白只受总开关 `textColorEnabled` 控制，没有第二个开关；
 * - 心理描写不是符号扫描，斜体色来自解析树的斜体节点（[TextColorRole.THOUGHT]）。
 *
 * 与扩展规范不同的只剩扫描细节（扩展规范是正则 `(.+?)`：不跨行、非贪婪取第一个闭符；这里是逐字符
 * 配对，可跨行、按深度配平）。这条不影响常规排版，`docs/FIDELITY_AUDIT.md` 记为细节偏差。
 *
 * 外层符号一起算进片段（和酒馆前端一样，引号/括号本身也跟着变色）；
 * 没闭合、内容为空、或者整段是空白时一律当普通文字，宁可不染也不要把半句话染错。
 */
object TextColoring {
    // 颜色留空时用的默认值，和扩展规范一致（暗色一套、亮色一套）
    const val DEFAULT_DIALOGUE_COLOR_DARK = "#E18A24"
    const val DEFAULT_DIALOGUE_COLOR_LIGHT = "#C7731E"
    const val DEFAULT_NARRATION_COLOR_DARK = "#7EAFC4"
    const val DEFAULT_NARRATION_COLOR_LIGHT = "#5B8DEF"

    // 斜体：默认米色（明暗同值，方便两套主题下都保持暖色）
    const val DEFAULT_THOUGHT_COLOR_DARK = "#E6D2BE"
    const val DEFAULT_THOUGHT_COLOR_LIGHT = "#E6D2BE"

    /** 全部类型，[spans] / [segments] 的默认取值。 */
    val ALL_ROLES: Set<TextColorRole> = TextColorRole.entries.toSet()

    private class Symbol(val open: Char, val close: Char, val role: TextColorRole)

    private val SYMBOLS: List<Symbol> = listOf(
        // 引号 → 对白色（扩展规范 QUOTE_PATTERN：`"…"`、`“…”`、`«…»`、`＂…＂`）
        Symbol('"', '"', TextColorRole.DIALOGUE),
        Symbol('\u201C', '\u201D', TextColorRole.DIALOGUE), // “”
        Symbol('\u00AB', '\u00BB', TextColorRole.DIALOGUE), // «»
        Symbol('\uFF02', '\uFF02', TextColorRole.DIALOGUE), // ＂＂
        // 括号 → 括号色（扩展规范 BRACKET_OPENERS：`（【「『《‹〔｛{`）
        Symbol('\uFF08', '\uFF09', TextColorRole.NARRATION), // （）
        Symbol('\u3010', '\u3011', TextColorRole.NARRATION), // 【】
        Symbol('\u300C', '\u300D', TextColorRole.NARRATION), // 「」
        Symbol('\u300E', '\u300F', TextColorRole.NARRATION), // 『』
        Symbol('\u300A', '\u300B', TextColorRole.NARRATION), // 《》
        Symbol('\u2039', '\u203A', TextColorRole.NARRATION), // ‹›
        Symbol('\u3014', '\u3015', TextColorRole.NARRATION), // 〔〕
        Symbol('\uFF5B', '\uFF5D', TextColorRole.NARRATION), // ｛｝
        Symbol('{', '}', TextColorRole.NARRATION),
    )

    /**
     * 扫出 [text] 里所有能着色的区间，按出现顺序、互不重叠、只取最外层。
     *
     * @param roles 只要这几类；默认全部（渲染时取 [TextColorRole.DIALOGUE] 与
     *   [TextColorRole.NARRATION]，心理描写的斜体色由解析树单独处理）
     */
    fun spans(text: String, roles: Set<TextColorRole> = ALL_ROLES): List<TextColorSpan> {
        if (text.isEmpty()) return emptyList()
        val found = ArrayList<TextColorSpan>()
        var index = 0
        while (index < text.length) {
            val symbol = SYMBOLS.firstOrNull { it.open == text[index] }
            if (symbol == null) {
                index++
                continue
            }
            val end = matchEnd(text, index, symbol)
            if (end == null) {
                index++
                continue
            }
            found += TextColorSpan(index, end, symbol.role)
            // 最外层已经吃掉，里面的引号/括号不再单独染
            index = end
        }
        if (roles.containsAll(ALL_ROLES)) return found
        return found.filter { it.role in roles }
    }

    /** 把 [text] 切成「普通 / 某类片段」交替的序列，拼起来等于原文。 */
    fun segments(text: String, roles: Set<TextColorRole> = ALL_ROLES): List<TextColorSegment> {
        if (text.isEmpty()) return emptyList()
        val spans = spans(text, roles)
        if (spans.isEmpty()) return listOf(TextColorSegment(text, null))
        val segments = ArrayList<TextColorSegment>(spans.size * 2)
        var cursor = 0
        for (span in spans) {
            if (span.start > cursor) {
                segments += TextColorSegment(text.substring(cursor, span.start), null)
            }
            segments += TextColorSegment(text.substring(span.start, span.end), span.role)
            cursor = span.end
        }
        if (cursor < text.length) {
            segments += TextColorSegment(text.substring(cursor), null)
        }
        return segments
    }

    private fun matchEnd(text: String, start: Int, symbol: Symbol): Int? {
        if (symbol.open != symbol.close) {
            var depth = 0
            for (index in start until text.length) {
                when (text[index]) {
                    symbol.open -> depth++
                    symbol.close -> {
                        depth--
                        if (depth == 0) {
                            // 空内容（`（）`）不染
                            return if (index > start + 1) index + 1 else null
                        }
                    }
                }
            }
            return null
        }
        // 同一个符号开合（半角引号、全角引号 ＂）：找下一个同样的符号
        val close = text.indexOf(symbol.close, start + 1)
        if (close < 0) return null
        if (close <= start + 1) return null
        if (text.substring(start + 1, close).isBlank()) return null
        return close + 1
    }
}
