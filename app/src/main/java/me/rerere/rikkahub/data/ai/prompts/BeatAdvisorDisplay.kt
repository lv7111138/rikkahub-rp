package me.rerere.rikkahub.data.ai.prompts

/**
 * 参谋回复的显示整理。
 *
 * 参谋固定在回复里塞 `<StoryPlan>` / `<StorySequence>` 区块（见 [BeatAdvisorPrompt]），
 * 那是给「采用拍列表」解析用的机器格式：`title:` / `beat:` / `goal:` / `seed:` / `why:`。
 * 直接摊在气泡里就是一堆尖括号和字段名，所以显示前把区块转成人能读的列表：
 *
 * - 区块标记行本身去掉；
 * - `title:` → 加粗的一行；
 * - `beat:` → 圆点开头的条目；
 * - `goal:` / `seed:` / `why:` → 缩进一层的说明行。
 *
 * 只动显示，不改存档里的原文（采用拍列表仍然从原文解析）。
 */
internal fun String.forAdvisorDisplay(markdown: Boolean = false): String {
    if (isBlank()) return this
    val out = StringBuilder()
    var inBlock = false
    split('\n').forEach { rawLine ->
        val line = rawLine.trim()
        when {
            line == "<StoryPlan>" || line == "<StorySequence>" -> {
                inBlock = true
                if (out.isNotEmpty() && !out.endsWith("\n\n")) out.append('\n')
            }

            line == "</StoryPlan>" || line == "</StorySequence>" -> {
                inBlock = false
                out.append('\n')
            }

            !inBlock -> out.append(rawLine).append('\n')

            line.isEmpty() -> Unit

            line.startsWith("title:") || line.startsWith("title：") -> {
                val title = line.drop(5).trimStart().drop(1).trim()
                // 走 Markdown 的气泡用 `**…**` 才是真加粗；纯文本气泡（工坊，方便原样复制）
                // 只能用括号，否则星号会原样露出来
                if (markdown) out.append("**").append(title).append("**\n")
                else out.append("【").append(title).append("】\n")
            }

            line.startsWith("beat:") || line.startsWith("beat：") ->
                out.append(if (markdown) "- " else "• ")
                    .append(line.drop(4).trimStart().drop(1).trim()).append('\n')

            line.startsWith("goal:") || line.startsWith("goal：") ||
                line.startsWith("seed:") || line.startsWith("seed：") -> {
                val value = line.drop(4).trimStart().drop(1).trim()
                if (value.isNotEmpty()) out.append("　　").append(value).append('\n')
            }

            line.startsWith("why:") || line.startsWith("why：") -> {
                val value = line.drop(3).trimStart().drop(1).trim()
                if (value.isNotEmpty()) out.append("　　").append(value).append('\n')
            }

            else -> out.append(line).append('\n')
        }
    }
    // 统一修剪末尾空白，并剔除可能残留的空 Markdown 代码块及末尾未闭合的孤立代码围栏，防止其在气泡底部形成视觉空隙
    return out.toString().trim()
        .replace(EMPTY_FENCED_CODE_BLOCK, "")
        .replace(TRAILING_UNCLOSED_FENCE, "")
        .trim()
}

private val EMPTY_FENCED_CODE_BLOCK = Regex(
    """(?:```|~~~)[^\n]*\r?\n\s*(?:```|~~~)|(?:```|~~~)[^\n`~]*(?:```|~~~)""",
    RegexOption.MULTILINE,
)

private val TRAILING_UNCLOSED_FENCE = Regex(
    """(?:\r?\n|^)\s*(?:```|~~~)[^\n]*\s*$""",
)
