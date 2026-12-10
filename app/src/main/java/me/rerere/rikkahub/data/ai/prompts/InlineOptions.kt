package me.rerere.rikkahub.data.ai.prompts

/**
 * 「行动选项」内联生成（本项目移植件）。
 *
 * 精髓在**要求文本**：默认值来自旧分支迭代过的「类型池」版本（5 种维度 + 动态分配规则），
 * 不是上游那句英文的 "3~5 条、每条不超过 10 字"。格式块（`<options>` 与四条示例）
 * 写死在代码里，是解析器的契约，用户改要求时删不掉。
 *
 * 内联模式下 `{content}` 留空：对话本身就在这次请求里，再塞一遍等于同一段内容付两次钱。
 */
object InlineOptions {

    /** 输出格式写死在代码里：这是解析器的契约，别让用户改提示词时手滑删掉。 */
    private const val FORMAT_BLOCK = """每一条回复的最后，都必须输出「玩家接下来可以做的事」这一块（没有合适的就输出空块，不要省略、不要换位置），严格按下面的格式，不要解释、不要额外文字：
<options>
- 第一条
- 第二条
- 第三条
- 第四条
</options>"""

    /** 条数上限（与示例一致）。 */
    const val MAX_OPTIONS = 6

    /**
     * 占位符替换：`{locale}` / `{persona}` / `{content}`；顺手把 `{}` 里的双花括号写法也容错。
     *
     * 内联路径的 `{content}` 恒为空（对话本身就在这次请求里），回退路径才填真实上下文。
     */
    private fun String.applyVars(locale: String, persona: String, content: String = ""): String =
        replace("{locale}", locale)
            .replace("{{locale}}", locale)
            .replace("{persona}", persona.ifBlank { "玩家" })
            .replace("{{persona}}", persona.ifBlank { "玩家" })
            .replace("{content}", content)
            .replace("{{content}}", content)

    internal fun buildInstruction(
        userPrompt: String,
        locale: String = "简体中文",
        persona: String = "",
    ): String {
        // 旧提示词可能带 <content> 块（那是「单独一次请求」模式的写法），内联模式截掉
        val requirement = userPrompt.substringBefore("<content>").trim()
        val rendered = requirement.applyVars(locale, persona)
        return buildString {
            appendLine(FORMAT_BLOCK)
            if (rendered.isNotBlank()) {
                appendLine()
                appendLine(rendered)
            }
        }.trim()
    }

    /**
     * 回退路径（单独一次请求）的 prompt：**与内联路径完全相同的格式块** + 要求文本，
     * 上下文以 `<content>` 块附在末尾（扩展规范 `InlineOptions.buildStandalonePrompt`）。
     *
     * 回退路径原先直接拿 `settings.suggestionPrompt` 当 prompt 发出去，没有 `<options>` 契约，
     * 解析只能按行切；扩展规范那边两条路共用同一个解析器，格式块必须一起带上。
     *
     * 上下文块由代码拼：用户提示词里不需要写 `{content}`（那个占位符只对内联模式有意义）。
     * 但手改过的旧提示词可能仍保留 `{content}`（旧默认值就是 `<content>{content}</content>` 写法），
     * 那就按老行为就地替换，不再重复附一块。
     */
    internal fun buildStandalonePrompt(
        userPrompt: String,
        content: String,
        locale: String = "简体中文",
        persona: String = "",
    ): String {
        val rendered = (FORMAT_BLOCK + "\n\n" + userPrompt).applyVars(locale, persona, content).trim()
        return if (userPrompt.contains("{content}")) {
            rendered
        } else {
            rendered + "\n\n<content>\n" + content + "\n</content>"
        }
    }

    private val OPEN = Regex("""<options>""", RegexOption.IGNORE_CASE)
    private val CLOSE = Regex("""</options>""", RegexOption.IGNORE_CASE)
    private val FALLBACK_OPEN = Regex("""(?:【行动选项】|【选项】|<选项>)""")
    private val FALLBACK_CLOSE = Regex("""</选项>""")
    /**
     * 去掉一条选项前面的列表符号/编号：`- `、`* `、`1.`、`1、`、`1)`、`(1)`、`①`、
     * 全角数字 `１.`、`第1条：` 等。模型经常自作主张加编号，扩展规范那边从不显示序号，
     * 这里两种来源（内联抽取 / 独立请求回退）共用同一套规则。
     */
    private val LINE_PREFIX = Regex(
        """^\s*(?:[-*+•·—]|\d+[.、)）]|[(（]\d+[)）]|[①②③④⑤⑥⑦⑧⑨⑩]|[０-９]+[.、)）]|第\s*[0-9一二三四五六七八九十]+\s*[条项]\s*[:：]?)\s*"""
    )

    /** 给外部调用方（独立请求回退路径）用的单行清理。 */
    internal fun stripOptionPrefix(line: String): String =
        line.trim()
            .replace("**", "")
            .replace("`", "")
            .trim()
            .replace(LINE_PREFIX, "")
            .trim()

    /**
     * 剥掉选项块，返回（干净正文, 选项列表）。宽容到能吃下：编号、加粗、中文标签、忘闭合。
     *
     * ## 必须取「最后一个配对块」，不能取第一个 `<options>`
     * 正文和思考里经常**提到** `<options>`（比如"最后再输出 <options>…</options>"这类说明），
     * 真正的选项块只在最后。用「第一个 `<options>` 到第一个 `</options>`」去切，会把
     * 前半段正文连同真正的选项块一起删掉——表现就是正文被打断、后面内容全没。
     *
     * 所以这里从后往前找：取**最后一个**起始标签，并且要求它到闭合标签之间不再出现起始标签
     * （那样说明是自己配错对的嵌套/提及）。找不到配对就按「从最后一个起始标签到文末」处理。
     */
    internal fun extract(raw: String): Pair<String, List<String>> {
        val block = lastPairedBlock(raw, OPEN, CLOSE)
            ?: lastPairedBlock(raw, FALLBACK_OPEN, FALLBACK_CLOSE)
            ?: return raw to emptyList()
        val items = block.body.lines()
            .map { it.trim() }
            .map { it.replace("**", "").replace("`", "").trim() }
            .filter { it.isNotEmpty() }
            .map { it.replace(LINE_PREFIX, "").trim() }
            .filter { it.isNotEmpty() && it.length <= 160 }
            .take(MAX_OPTIONS)
        if (items.isEmpty()) return raw to emptyList()
        val cleaned = raw.removeRange(block.range).trimEnd()
        return cleaned to items
    }

    /** 一个块的正文与它在原文里的区间。 */
    private class OptionBlock(val body: String, val range: IntRange)

    private val UNCLOSED_FORBIDDEN_TAG = Regex(
        """</?(?:thinking|think|interleaving|content|storyplan|storysequence)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun looksLikeUnclosedTrailingOptions(body: String): Boolean {
        if (UNCLOSED_FORBIDDEN_TAG.containsMatchIn(body)) return false
        val nonEmptyLines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (nonEmptyLines.isEmpty() || nonEmptyLines.size > MAX_OPTIONS + 2) return false
        return nonEmptyLines.none { it.length > 160 }
    }

    private fun lastPairedBlock(raw: String, open: Regex, close: Regex): OptionBlock? {
        val opens = open.findAll(raw).map { it.range.first to it.range.last }.toList()
        if (opens.isEmpty()) return null
        // 从后往前找：起始标签之后必须能找到一个闭合标签，且期间没有别的起始标签
        for (index in opens.indices.reversed()) {
            val (openStart, openEnd) = opens[index]
            val closeMatch = close.find(raw, openEnd + 1) ?: continue
            val nextOpenStart = opens.getOrNull(index + 1)?.first
            val nested = nextOpenStart != null && nextOpenStart < closeMatch.range.first
            if (nested) continue
            return OptionBlock(
                body = raw.substring(openEnd + 1, closeMatch.range.first),
                range = openStart..closeMatch.range.last,
            )
        }
        // 没有配对的：只有确实像末尾选项列表时才按「最后一个起始标签到文末」收，
        // 避免思考或正文里提到一次未闭合的 `<options>` 就把后续全部内容删光
        val (openStart, openEnd) = opens.last()
        val tail = raw.substring(openEnd + 1)
        if (!looksLikeUnclosedTrailingOptions(tail)) return null
        return OptionBlock(body = tail, range = openStart..raw.lastIndex)
    }
}
