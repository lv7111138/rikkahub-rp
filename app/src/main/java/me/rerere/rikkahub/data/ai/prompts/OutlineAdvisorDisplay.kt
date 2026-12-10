package me.rerere.rikkahub.data.ai.prompts

/**
 * 大纲参谋回复的显示整理：把 `<StoryOutline>` / `<StoryOutlinePatch>` 区块转成人眼好读的列表。
 *
 * 只影响气泡显示，不改动存档原文（应用方案仍从原文解析）。
 */
internal fun String.forOutlineAdvisorDisplay(markdown: Boolean = true): String {
    if (isBlank()) return this
    val out = StringBuilder()
    var inBlock = false
    var seenGoalInPlot = false
    var inPlotField = false
    split('\n').forEach { rawLine ->
        val line = rawLine.trim()
        val cleaned = line.replace(BULLET_PREFIX, "").trim()
        when {
            line == "<StoryOutline>" || line == "<StoryOutlinePatch>" -> {
                inBlock = true
                seenGoalInPlot = false
                inPlotField = false
                if (out.isNotEmpty() && !out.endsWith("\n\n")) out.append('\n')
            }

            line == "</StoryOutline>" || line == "</StoryOutlinePatch>" -> {
                inBlock = false
                seenGoalInPlot = false
                inPlotField = false
                out.append('\n')
            }

            !inBlock -> out.append(rawLine).append('\n')

            line.isEmpty() -> Unit

            cleaned.startsWithField("mode") -> {
                inPlotField = false
                val mode = cleaned.fieldValue().lowercase()
                val label = when (mode) {
                    "append" -> "追加下一阶段情节"
                    "replace_from", "replace" -> "重排后续未写情节"
                    else -> mode
                }
                if (label.isNotBlank()) {
                    if (markdown) out.append("**").append(label).append("**\n")
                    else out.append("【").append(label).append("】\n")
                }
            }

            cleaned.startsWithField("from") -> {
                inPlotField = false
                val num = cleaned.fieldValue()
                if (num.isNotBlank()) out.append("（自第 ").append(num).append(" 情节起）\n")
            }

            cleaned.startsWithField("op") -> {
                seenGoalInPlot = false
                inPlotField = false
                val opText = cleaned.fieldValue()
                val friendly = opText
                    .replace(Regex("""^update\s+""", RegexOption.IGNORE_CASE), "修改第 ")
                    .replace(Regex("""^insert_after\s+""", RegexOption.IGNORE_CASE), "插入在第 ")
                    .replace(Regex("""^remove\s+""", RegexOption.IGNORE_CASE), "删除第 ")
                    .let { text ->
                        when {
                            opText.startsWith("insert_after", ignoreCase = true) -> "${text} 情节之后"
                            opText.startsWith("update", ignoreCase = true) ||
                                opText.startsWith("remove", ignoreCase = true) -> "${text} 情节"
                            else -> text
                        }
                    }
                if (markdown) out.append("**").append(friendly).append("**\n")
                else out.append("【").append(friendly).append("】\n")
            }

            cleaned.startsWithField("plot") ||
                cleaned.startsWithField("title") ||
                cleaned.startsWithField("node") ||
                cleaned.startsWithField("情节") ||
                cleaned.startsWithField("标题") -> {
                seenGoalInPlot = false
                inPlotField = false
                val title = cleaned.fieldValue()
                if (markdown) out.append("- **").append(title).append("**\n")
                else out.append("• ").append(title).append('\n')
            }

            cleaned.startsWithField("conflict") || cleaned.startsWithField("矛盾") -> {
                inPlotField = true
                val value = cleaned.fieldValue()
                if (value.isNotEmpty()) out.append("　　矛盾：").append(value).append('\n')
            }

            cleaned.startsWithField("goal") || cleaned.startsWithField("目标") -> {
                seenGoalInPlot = true
                inPlotField = true
                val value = cleaned.fieldValue()
                if (value.isNotEmpty()) out.append("　　目标：").append(value).append('\n')
            }

            cleaned.startsWithField("solution") ||
                cleaned.startsWithField("plan") ||
                cleaned.startsWithField("approach") ||
                cleaned.startsWithField("参考方案") ||
                cleaned.startsWithField("解决方案") ||
                cleaned.startsWithField("破局方案") ||
                cleaned.startsWithField("方案") -> {
                inPlotField = true
                val value = cleaned.fieldValue()
                if (value.isNotEmpty()) out.append("　　参考方案：").append(value).append('\n')
            }

            cleaned.startsWithField("gain") ||
                cleaned.startsWithField("reward") ||
                cleaned.startsWithField("payoff") ||
                cleaned.startsWithField("参考收获") ||
                cleaned.startsWithField("预期收获") -> {
                inPlotField = true
                val value = cleaned.fieldValue()
                if (value.isNotEmpty()) out.append("　　参考收获：").append(value).append('\n')
            }

            cleaned.startsWithField("收获") || cleaned.startsWithField("主角收获") -> {
                inPlotField = true
                val value = cleaned.fieldValue()
                if (value.isNotEmpty()) {
                    if (seenGoalInPlot) {
                        out.append("　　参考收获：").append(value).append('\n')
                    } else {
                        seenGoalInPlot = true
                        out.append("　　目标：").append(value).append('\n')
                    }
                }
            }

            else -> {
                if (inPlotField) out.append("　　").append(line).append('\n')
                else out.append(line).append('\n')
            }
        }
    }
    return out.toString().trim()
        .replace(EMPTY_FENCE, "")
        .replace(UNCLOSED_FENCE, "")
        .trim()
}

private fun String.startsWithField(name: String): Boolean {
    if (length <= name.length) return false
    if (!startsWith(name, ignoreCase = true)) return false
    val sep = this[name.length]
    return sep == ':' || sep == '：'
}

private fun String.fieldValue(): String {
    val idx = indexOfFirst { it == ':' || it == '：' }
    return if (idx >= 0) substring(idx + 1).trim() else ""
}

private val BULLET_PREFIX = Regex("""^(?:[-*•]\s*|\d+[.、]\s*)""")

private val EMPTY_FENCE = Regex(
    """(?:```|~~~)[^\n]*\r?\n\s*(?:```|~~~)|(?:```|~~~)[^\n`~]*(?:```|~~~)""",
    RegexOption.MULTILINE,
)

private val UNCLOSED_FENCE = Regex(
    """(?:\r?\n|^)\s*(?:```|~~~)[^\n]*\s*$""",
)
