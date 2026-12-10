package me.rerere.rikkahub.ui.components.message

/**
 * 本项目：左闭右开字符范围 `[start, end)`，与 `String.substring(start, end)` 一致。
 */
data class SelectionSpan(val start: Int, val end: Int) {
    val length: Int get() = (end - start).coerceAtLeast(0)
}

/**
 * 本项目：把气泡中 Markdown 渲染后的选中文字，映射回原文 [rawText] 的精确偏移 `[start, end)`。
 *
 * 映射分三层，逐层兜底：
 * 1. **原文精确匹配**：直接找 [selectedText]（或 trim 后）在 [rawText] 中的所有出现，
 *    多处命中时用前后渲染上下文 [prefixContext]/[suffixContext] 打分消歧；
 * 2. **去标记索引投影匹配**：跳过 `<scene>...</scene>`、Markdown 语法符（`**`、`*`、`_`、`~~`、`` ` ``、
 *    行首 `# ` / `> `、链接地址 `](url)`）与空白，建立「正文字符 → 原文偏移」映射表再匹配并消歧；
 * 3. **首尾锚点匹配**：针对长选区中间被视觉正则局部改写的情况，用选区首尾各 12 个正文字符定位边界。
 */
object SelectionRangeLocator {

    private val SCENE_BLOCK_REGEX = Regex("""(?is)<scene\b[^>]*>.*?</scene>""")
    private val SCENE_ORPHAN_REGEX = Regex("""(?i)</?scene\b[^>]*>""")
    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\(([^)\s]+(?:\s+"[^"]*")?)\)""")

    fun locate(
        rawText: String,
        selectedText: String,
        prefixContext: String = "",
        suffixContext: String = "",
        verticalRatio: Float? = null,
    ): SelectionSpan? {
        if (rawText.isEmpty() || selectedText.isBlank()) return null

        // 1. 原文精确匹配
        locateExact(rawText, selectedText, prefixContext, suffixContext, verticalRatio)?.let { return it }
        val trimmed = selectedText.trim()
        if (trimmed != selectedText && trimmed.isNotEmpty()) {
            locateExact(rawText, trimmed, prefixContext, suffixContext, verticalRatio)?.let { return it }
        }

        // 2. 去 Markdown / 场景标签后的正文投影匹配
        val projection = buildContentProjection(rawText)
        val needle = normalizeContent(selectedText)
        if (needle.isEmpty() || projection.content.isEmpty()) return null

        val normPrefix = normalizeContent(prefixContext)
        val normSuffix = normalizeContent(suffixContext)

        locateInProjection(rawText, projection, needle, normPrefix, normSuffix, verticalRatio)?.let { return it }

        // 3. 长选区首尾锚点兜底（处理中间存在视觉正则替换的场景）
        if (needle.length >= MIN_ANCHOR_NEEDLE_LENGTH) {
            locateByBoundaryAnchors(rawText, projection, needle, normPrefix, normSuffix, verticalRatio)?.let { return it }
        }

        return null
    }

    private fun locateExact(
        rawText: String,
        needle: String,
        prefixContext: String,
        suffixContext: String,
        verticalRatio: Float?,
    ): SelectionSpan? {
        val matches = findAllOccurrences(rawText, needle)
        if (matches.isEmpty()) return null
        if (matches.size == 1) {
            val start = matches[0]
            return SelectionSpan(start, start + needle.length)
        }
        val normPrefix = normalizeContent(prefixContext)
        val normSuffix = normalizeContent(suffixContext)
        val bestStart = matches.maxBy { start ->
            val end = start + needle.length
            val before = normalizeContent(rawText.substring((start - 120).coerceAtLeast(0), start))
            val after = normalizeContent(rawText.substring(end, (end + 120).coerceAtMost(rawText.length)))
            scoreSurrounding(before, after, normPrefix, normSuffix) +
                scoreVerticalPosition(start, end, rawText.length, verticalRatio)
        }
        return SelectionSpan(bestStart, bestStart + needle.length)
    }

    private fun locateInProjection(
        rawText: String,
        projection: ContentProjection,
        needle: String,
        normPrefix: String,
        normSuffix: String,
        verticalRatio: Float?,
    ): SelectionSpan? {
        val matches = findAllOccurrences(projection.content, needle)
        if (matches.isEmpty()) return null
        val bestIdx = if (matches.size == 1) {
            matches[0]
        } else {
            matches.maxBy { idx ->
                val endIdx = idx + needle.length
                val before = projection.content.substring((idx - 80).coerceAtLeast(0), idx)
                val after = projection.content.substring(endIdx, (endIdx + 80).coerceAtMost(projection.content.length))
                val rawStart = projection.rawIndices[idx]
                val rawEnd = projection.rawIndices[endIdx - 1] + 1
                scoreSurrounding(before, after, normPrefix, normSuffix) +
                    scoreVerticalPosition(rawStart, rawEnd, rawText.length, verticalRatio)
            }
        }
        val rawStart = projection.rawIndices[bestIdx]
        val rawEnd = projection.rawIndices[bestIdx + needle.length - 1] + 1
        return balanceBoundaryDelimiters(rawText, rawStart, rawEnd)
    }

    private fun locateByBoundaryAnchors(
        rawText: String,
        projection: ContentProjection,
        needle: String,
        normPrefix: String,
        normSuffix: String,
        verticalRatio: Float?,
    ): SelectionSpan? {
        val head = needle.take(ANCHOR_LENGTH)
        val tail = needle.takeLast(ANCHOR_LENGTH)
        val headHits = findAllOccurrences(projection.content, head)
        if (headHits.isEmpty()) return null

        val minSpan = (needle.length * 0.5).toInt().coerceAtLeast(ANCHOR_LENGTH)
        val maxSpan = (needle.length * 2.0).toInt().coerceAtLeast(needle.length + 32)

        var bestSpan: Pair<Int, Int>? = null
        var bestScore = Int.MIN_VALUE

        for (h in headHits) {
            val searchStart = h + (minSpan - ANCHOR_LENGTH).coerceAtLeast(1)
            val searchEnd = (h + maxSpan).coerceAtMost(projection.content.length)
            if (searchStart >= searchEnd) continue
            var t = projection.content.indexOf(tail, startIndex = searchStart)
            while (t >= 0 && t + tail.length <= searchEnd) {
                val endIdx = t + tail.length
                val before = projection.content.substring((h - 80).coerceAtLeast(0), h)
                val after = projection.content.substring(endIdx, (endIdx + 80).coerceAtMost(projection.content.length))
                val rawStart = projection.rawIndices[h]
                val rawEnd = projection.rawIndices[endIdx - 1] + 1
                val lengthPenalty = kotlin.math.abs((endIdx - h) - needle.length)
                val score = scoreSurrounding(before, after, normPrefix, normSuffix) * 4 +
                    scoreVerticalPosition(rawStart, rawEnd, rawText.length, verticalRatio) -
                    lengthPenalty
                if (score > bestScore) {
                    bestScore = score
                    bestSpan = h to endIdx
                }
                t = projection.content.indexOf(tail, startIndex = t + 1)
            }
        }

        val (startIdx, endIdx) = bestSpan ?: return null
        val rawStart = projection.rawIndices[startIdx]
        val rawEnd = projection.rawIndices[endIdx - 1] + 1
        return balanceBoundaryDelimiters(rawText, rawStart, rawEnd)
    }

    private fun scoreVerticalPosition(
        rawStart: Int,
        rawEnd: Int,
        totalLength: Int,
        verticalRatio: Float?,
    ): Int {
        if (verticalRatio == null || totalLength <= 0) return 0
        val candidateRatio = ((rawStart + rawEnd) * 0.5f / totalLength).coerceIn(0f, 1f)
        val distance = kotlin.math.abs(candidateRatio - verticalRatio.coerceIn(0f, 1f))
        return ((1f - distance) * 100f).toInt()
    }

    /**
     * 若选区的一端刚好切在 Markdown 行内成对标记（如 `*...*` / `**...**` / `~~...~~` / `` `...` ``）中间，
     * 把紧邻外侧的配对起始/结束标记一并纳入选区，避免写回后在原文残留孤立的 `*` 或 `**`。
     * 若选区完整落在某对标记内部（两端标记都在外侧），则保留内侧偏移以维持原格式。
     */
    private fun balanceBoundaryDelimiters(rawText: String, start: Int, end: Int): SelectionSpan {
        var s = start
        var e = end
        // 重复扫描，处理嵌套标记如 ***...*** 或 *...**...***
        repeat(3) {
            var changed = false
            // 左侧外紧邻标记，且选区内对应字符计数为奇数 → 向左吃进成对起始符
            if (s > 0 && isMarkdownFormattingChar(rawText[s - 1])) {
                val ch = rawText[s - 1]
                var runStart = s - 1
                while (runStart > 0 && rawText[runStart - 1] == ch) runStart--
                val runLen = s - runStart
                val insideCount = countChar(rawText, s, e, ch)
                val rightRunLen = trailingRunLength(rawText, e, ch)
                if (insideCount > 0 && (insideCount % (runLen * 2) != 0) && rightRunLen != runLen) {
                    s = runStart
                    changed = true
                }
            }
            // 右侧外紧邻标记，且选区内对应字符计数为奇数 → 向右吃进成对结束符
            if (e < rawText.length && isMarkdownFormattingChar(rawText[e])) {
                val ch = rawText[e]
                val runLen = trailingRunLength(rawText, e, ch)
                val insideCount = countChar(rawText, s, e, ch)
                val leftRunLen = leadingRunLength(rawText, s, ch)
                if (insideCount > 0 && (insideCount % (runLen * 2) != 0) && leftRunLen != runLen) {
                    e += runLen
                    changed = true
                }
            }
            if (!changed) return SelectionSpan(s, e)
        }
        return SelectionSpan(s, e)
    }

    private fun countChar(text: String, start: Int, end: Int, target: Char): Int {
        var count = 0
        for (i in start until end) {
            if (text[i] == target) count++
        }
        return count
    }

    private fun trailingRunLength(text: String, pos: Int, target: Char): Int {
        var i = pos
        while (i < text.length && text[i] == target) i++
        return i - pos
    }

    private fun leadingRunLength(text: String, pos: Int, target: Char): Int {
        var i = pos
        while (i > 0 && text[i - 1] == target) i--
        return pos - i
    }

    private fun scoreSurrounding(
        before: String,
        after: String,
        normPrefix: String,
        normSuffix: String,
    ): Int {
        var score = 0
        if (normPrefix.isNotEmpty() && before.isNotEmpty()) {
            // 从紧邻选区末尾往前比对公共后缀
            val limit = minOf(before.length, normPrefix.length)
            var matched = 0
            while (matched < limit && before[before.length - 1 - matched] == normPrefix[normPrefix.length - 1 - matched]) {
                matched++
            }
            score += matched * 3
            if (matched == 0 && normPrefix.length >= 4 && before.contains(normPrefix.takeLast(8))) {
                score += 6
            }
        }
        if (normSuffix.isNotEmpty() && after.isNotEmpty()) {
            // 从紧邻选区开头往后比对公共前缀
            val limit = minOf(after.length, normSuffix.length)
            var matched = 0
            while (matched < limit && after[matched] == normSuffix[matched]) {
                matched++
            }
            score += matched * 3
            if (matched == 0 && normSuffix.length >= 4 && after.contains(normSuffix.take(8))) {
                score += 6
            }
        }
        return score
    }

    private fun findAllOccurrences(haystack: String, needle: String): List<Int> {
        if (needle.isEmpty() || needle.length > haystack.length) return emptyList()
        val result = ArrayList<Int>()
        var idx = haystack.indexOf(needle)
        while (idx >= 0) {
            result.add(idx)
            idx = haystack.indexOf(needle, startIndex = idx + 1)
        }
        return result
    }

    private class ContentProjection(
        val content: String,
        val rawIndices: IntArray,
    )

    /**
     * 把原文压缩为「纯正文字符 + 每个字符对应的原文索引」：
     * 跳过场景标签、Markdown 链接 URL 与常见 Markdown 排版符、空白符。
     */
    private fun buildContentProjection(rawText: String): ContentProjection {
        val skip = BooleanArray(rawText.length)

        // 跳过 <scene ...>...</scene> 与残留 scene 标签
        SCENE_BLOCK_REGEX.findAll(rawText).forEach { m ->
            for (i in m.range) skip[i] = true
        }
        SCENE_ORPHAN_REGEX.findAll(rawText).forEach { m ->
            for (i in m.range) skip[i] = true
        }

        // Markdown 链接 [label](url)：保留 label，跳过 [ 和 ](url)
        MARKDOWN_LINK_REGEX.findAll(rawText).forEach { m ->
            val labelRange = m.groups[1]?.range ?: return@forEach
            for (i in m.range) {
                if (i !in labelRange) skip[i] = true
            }
        }

        // 行首 Markdown 块级前缀（标题 #、引用 >、无序列表 -/+/*）
        var lineStart = 0
        while (lineStart < rawText.length) {
            var p = lineStart
            while (p < rawText.length && (rawText[p] == ' ' || rawText[p] == '\t')) p++
            while (p < rawText.length && rawText[p] == '>') {
                skip[p++] = true
                if (p < rawText.length && rawText[p] == ' ') skip[p++] = true
            }
            if (p < rawText.length && rawText[p] == '#') {
                val hashStart = p
                while (p < rawText.length && rawText[p] == '#') p++
                if (p < rawText.length && rawText[p] == ' ') {
                    for (i in hashStart..p) skip[i] = true
                }
            } else if (p + 1 < rawText.length &&
                (rawText[p] == '-' || rawText[p] == '+' || rawText[p] == '*') &&
                rawText[p + 1] == ' '
            ) {
                skip[p] = true
                skip[p + 1] = true
            }
            val nextNl = rawText.indexOf('\n', lineStart)
            lineStart = if (nextNl < 0) rawText.length else nextNl + 1
        }

        val sb = StringBuilder(rawText.length)
        val indices = IntArray(rawText.length)
        var count = 0
        var i = 0
        while (i < rawText.length) {
            if (skip[i]) {
                i++
                continue
            }
            val ch = rawText[i]
            // 反斜杠转义 Markdown 符号：跳过反斜杠本身，保留后面的字符
            if (ch == '\\' && i + 1 < rawText.length && isMarkdownFormattingChar(rawText[i + 1])) {
                i++
                continue
            }
            if (!ch.isWhitespace() && !isMarkdownFormattingChar(ch)) {
                sb.append(ch)
                indices[count++] = i
            }
            i++
        }
        return ContentProjection(sb.toString(), indices.copyOf(count))
    }

    private fun normalizeContent(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            if (!ch.isWhitespace() && !isMarkdownFormattingChar(ch)) {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun isMarkdownFormattingChar(ch: Char): Boolean =
        ch == '*' || ch == '_' || ch == '~' || ch == '`'

    private const val MIN_ANCHOR_NEEDLE_LENGTH = 24
    private const val ANCHOR_LENGTH = 12
}
