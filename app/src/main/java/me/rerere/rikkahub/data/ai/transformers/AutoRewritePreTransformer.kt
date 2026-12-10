package me.rerere.rikkahub.data.ai.transformers

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.AutoRewrite
import me.rerere.rikkahub.data.ai.KunlunBypass
import me.rerere.rikkahub.data.ai.KunlunOutputSanitizer
import kotlin.time.Clock
import kotlin.time.Instant

// 允许带属性、多余空白及中文全角尖括号的 <pre> / </pre>
private val PRE_OPEN_REGEX = Regex("""[<＜]\s*pre(?:[\s\u3000]+[^<>＜＞]*)?[>＞]""", RegexOption.IGNORE_CASE)
private val PRE_CLOSE_REGEX = Regex("""[<＜]\s*/\s*pre\s*[>＞]""", RegexOption.IGNORE_CASE)

// 可合法出现在开头批评块之前的非正文前缀（保留在正文中，仅跳过以判定是否仍处于开头区域）
private val LEADING_HTML_COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
private val LEADING_SCENE_TAG_REGEX = Regex(
    """[<＜]\s*(?:scene|character|角色)(?:[\s\u3000]+[^<>＜＞]*)?[>＞][^<＜]*[<＜]\s*/\s*(?:scene|character|角色)\s*[>＞]""",
    RegexOption.IGNORE_CASE,
)
private val CLOSED_THINKING_BLOCK_REGEX = Regex(
    """<\s*(thinking|think|thought)(?:\s+[^>]*)?>[\s\S]*?<\s*/\s*\1\s*>""",
    RegexOption.IGNORE_CASE,
)
private val LEADING_WRAPPER_TAG_REGEX = Regex(
    """<\s*/?\s*(?:Interleaving|content|response|output|story|reply|draft)(?:\s+[^>]*)?>""",
    RegexOption.IGNORE_CASE,
)

private val FENCE_OPEN_LINE_REGEX = Regex("""^[ \t]{0,3}(`{3,}|~{3,})([^\r\n]*)$""")
private val FENCE_CRITIQUE_LANGS = setOf(
    "",
    "pre",
    "text",
    "plaintext",
    "txt",
    "markdown",
    "md",
    "analysis",
    "critique",
    "review",
    "xml",
    "html",
)

private val CRITIQUE_SECTION_NUMBER_REGEX = Regex("""(?m)^\s*(?:[1-5][.、．:：)）]|第[一二三四五])""")
private val CRITIQUE_STRONG_MARKERS = listOf("重写方案", "重写计划", "重写思路", "重写策略")
private val CRITIQUE_RUBRIC_MARKERS = listOf(
    "上一轮",
    "重写方案",
    "重写计划",
    "重写思路",
    "人设",
    "ooc",
    "台词",
    "心理刻画",
    "心理活动",
    "文风",
    "过度描写",
    "ai味",
    "活人感",
    "脸谱化",
    "纠正核心",
    "纠正",
)

/**
 * 二次生成批评块折叠转换器（本项目新增）。
 *
 * 二次生成时模型会在正文前输出 `<pre>...</pre>` 包裹的批评与重写方案；
 * 若保留在正文 `Text` 中，Markdown 解析器会把 `<pre>` 渲染成正文顶端的代码块。
 * 这里在开启 [AutoRewrite.isEnabled] 时将批评块折叠进 `UIMessagePart.Reasoning`
 * （已有思考块则追加到尾部），主气泡只保留干净的重写正文。
 *
 * 兼容模型常见的输出变体：
 * 1. `<scene ...>...</scene>`、`<thinking>...</thinking>`、`<Interleaving>`、`<content>` 等标签排在 `<pre>` 之前；
 * 2. `<pre class="...">`、多余空白或全角尖括号 `＜pre＞...＜/pre＞`；
 * 3. 模型把 `<pre>...</pre>` 套在代码围栏里，或直接用 ```` ``` ```` / ```` ```pre ```` 围栏输出批评内容；
 * 4. 多段 `UIMessagePart.Text` 拆分（含流式分块及 `GameContentTransformer` 还原后的额外文本块）。
 */
object AutoRewritePreTransformer : OutputMessageTransformer {
    override suspend fun visualTransform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        if (!AutoRewrite.isEnabled(ctx.assistant)) return messages
        return messages.transformPreAnalysisTags(
            now = Clock.System.now(),
            generationFinished = false,
            stripKunlunEcho = KunlunBypass.isEnabled(ctx.assistant),
        )
    }

    override suspend fun onGenerationFinish(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        if (!AutoRewrite.isEnabled(ctx.assistant)) return messages
        return messages.transformPreAnalysisTags(
            now = Clock.System.now(),
            generationFinished = true,
            stripKunlunEcho = KunlunBypass.isEnabled(ctx.assistant),
        )
    }
}

internal fun List<UIMessage>.transformPreAnalysisTags(
    now: Instant,
    generationFinished: Boolean,
    stripKunlunEcho: Boolean = false,
): List<UIMessage> = map { message ->
    if (message.role != MessageRole.ASSISTANT) return@map message

    val normalizedParts = reuniteSplitPreTextParts(message.parts)
    val updatedParts = normalizedParts.toMutableList()
    val extractedAnalyses = mutableListOf<String>()
    var hasUnclosed = false
    var seenProse = false
    var firstNonBlankTextIndex = -1

    for (index in updatedParts.indices) {
        val part = updatedParts[index] as? UIMessagePart.Text ?: continue
        if (part.text.isBlank()) continue
        if (firstNonBlankTextIndex < 0) firstNonBlankTextIndex = index

        val result = extractPreAnalysisFromText(
            text = part.text,
            startsInLeadingRegion = !seenProse,
        )
        seenProse = !result.endsInLeadingRegion
        if (result.analyses.isNotEmpty()) {
            extractedAnalyses.addAll(result.analyses)
            if (result.hasUnclosed) hasUnclosed = true
            val cleanedText = if (stripKunlunEcho && result.remainingText.isNotEmpty()) {
                KunlunOutputSanitizer.stripIdeTraceEcho(result.remainingText)
            } else {
                result.remainingText
            }
            updatedParts[index] = part.copy(text = cleanedText)
        }
    }

    if (extractedAnalyses.isEmpty()) {
        return@map if (generationFinished) {
            finalizeOpenReasoning(message, now)
        } else {
            message
        }
    }

    val analysisText = extractedAnalyses
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n\n")

    val existingReasoningIndex = updatedParts.indexOfLast { it is UIMessagePart.Reasoning }
    if (existingReasoningIndex >= 0) {
        val existing = updatedParts[existingReasoningIndex] as UIMessagePart.Reasoning
        val mergedReasoning = when {
            analysisText.isEmpty() -> existing.reasoning
            existing.reasoning.isBlank() -> analysisText
            else -> "${existing.reasoning.trimEnd()}\n\n---\n\n$analysisText"
        }
        updatedParts[existingReasoningIndex] = existing.copy(
            reasoning = mergedReasoning,
            finishedAt = if (generationFinished || !hasUnclosed) (existing.finishedAt ?: now) else null,
        )
        val merged = message.copy(parts = updatedParts)
        if (generationFinished) finalizeOpenReasoning(merged, now) else merged
    } else {
        val reasoning = UIMessagePart.Reasoning(
            reasoning = analysisText,
            createdAt = message.createdAt.toInstant(timeZone = TimeZone.currentSystemDefault()),
            finishedAt = if (generationFinished || !hasUnclosed) now else null,
        )
        val insertIndex = firstNonBlankTextIndex.coerceAtLeast(0)
        message.copy(
            parts = buildList(updatedParts.size + 1) {
                addAll(updatedParts.subList(0, insertIndex))
                add(reasoning)
                addAll(updatedParts.subList(insertIndex, updatedParts.size))
            },
        )
    }
}

private fun finalizeOpenReasoning(message: UIMessage, now: Instant): UIMessage {
    if (message.parts.none { it is UIMessagePart.Reasoning && it.finishedAt == null }) return message
    return message.copy(
        parts = message.parts.map { part ->
            if (part is UIMessagePart.Reasoning && part.finishedAt == null) {
                part.copy(finishedAt = now)
            } else {
                part
            }
        },
    )
}

/**
 * 若相邻的非空文本块把同一个 `<pre>...</pre>` 或开头代码围栏拆成两半，先无缝拼回一块，
 * 避免前一块按未闭合吞掉一半、后一块残留 `</pre>` 留在正文里。
 * 空白且可能携带 metadata（如 `thoughtSignature`）的文本块原样保留。
 */
private fun reuniteSplitPreTextParts(parts: List<UIMessagePart>): List<UIMessagePart> {
    if (parts.count { it is UIMessagePart.Text && it.text.isNotEmpty() } <= 1) return parts

    val result = ArrayList<UIMessagePart>(parts.size)
    var index = 0
    while (index < parts.size) {
        val part = parts[index]
        if (part !is UIMessagePart.Text || part.text.isEmpty() || !hasUnclosedPreOrFence(part.text)) {
            result.add(part)
            index++
            continue
        }

        val combined = StringBuilder(part.text)
        val skippedEmptyParts = mutableListOf<UIMessagePart>()
        var cursor = index + 1
        var mergedAny = false
        while (cursor < parts.size) {
            val next = parts[cursor]
            if (next !is UIMessagePart.Text) break
            if (next.text.isEmpty()) {
                skippedEmptyParts.add(next)
                cursor++
                continue
            }
            combined.append(next.text)
            mergedAny = true
            cursor++
            if (!hasUnclosedPreOrFence(combined.toString())) break
        }

        if (mergedAny) {
            result.add(part.copy(text = combined.toString()))
            result.addAll(skippedEmptyParts)
            index = cursor
        } else {
            result.add(part)
            index++
        }
    }
    return result
}

private fun hasUnclosedPreOrFence(text: String): Boolean {
    val openPreCount = PRE_OPEN_REGEX.findAll(text).count()
    val closePreCount = PRE_CLOSE_REGEX.findAll(text).count()
    if (openPreCount > closePreCount) return true

    var inFenceChar: Char? = null
    var inFenceLen = 0
    for (line in text.lineSequence()) {
        val trimmedLine = line.trimEnd('\r')
        if (inFenceChar == null) {
            val m = FENCE_OPEN_LINE_REGEX.matchEntire(trimmedLine)
            if (m != null) {
                val fence = m.groupValues[1]
                inFenceChar = fence[0]
                inFenceLen = fence.length
            }
        } else {
            val trimmed = trimmedLine.trim()
            if (trimmed.length >= inFenceLen && trimmed.all { it == inFenceChar }) {
                inFenceChar = null
                inFenceLen = 0
            }
        }
    }
    return inFenceChar != null
}

private data class PreExtractionResult(
    val remainingText: String,
    val analyses: List<String>,
    val hasUnclosed: Boolean,
    val endsInLeadingRegion: Boolean,
)

private fun extractPreAnalysisFromText(
    text: String,
    startsInLeadingRegion: Boolean,
): PreExtractionResult {
    val kept = StringBuilder(text.length)
    val analyses = mutableListOf<String>()
    var hasUnclosed = false
    var seenProse = !startsInLeadingRegion
    var pos = 0

    while (pos < text.length) {
        // 1. 开头区域内跳过可合法排在 <pre> 之前的标签/注释/空白（原样保留在 kept 中）
        if (!seenProse) {
            val skipped = matchLeadingNonProse(text, pos)
            if (skipped > pos) {
                kept.append(text, pos, skipped)
                pos = skipped
                continue
            }
        }

        // 2. 闭合的 <thinking> / <think> / <thought> 块整体透传，避免误摘思考中提及的 <pre>
        if (text[pos] == '<') {
            val thinkingMatch = CLOSED_THINKING_BLOCK_REGEX.matchAt(text, pos)
            if (thinkingMatch != null) {
                kept.append(text, pos, thinkingMatch.range.last + 1)
                pos = thinkingMatch.range.last + 1
                continue
            }
        }

        // 3. 行首代码围栏（``` 或 ~~~）：识别 ```pre、包裹 <pre>...</pre> 的围栏、或开头批评围栏
        if (isAtLineStart(text, pos)) {
            val fence = parseFencedCodeBlock(text, pos)
            if (fence != null) {
                val extracted = extractCritiqueFromFence(
                    fence = fence,
                    inLeadingRegion = !seenProse,
                    nearStart = !seenProse || (fence.closed && kept.length <= 200),
                )
                if (extracted != null) {
                    analyses.add(extracted)
                    if (!fence.closed) hasUnclosed = true
                    trimTrailingLineIndent(kept)
                    pos = consumeTrailingBlankLines(text, fence.endExclusive, kept)
                    continue
                }
                kept.append(text, pos, fence.endExclusive)
                seenProse = true
                pos = fence.endExclusive
                continue
            }
        }

        // 4. 行内反引号代码（如 `<pre>`）：整体透传，不误识别
        if (text[pos] == '`') {
            val inlineEnd = findInlineCodeEnd(text, pos)
            kept.append(text, pos, inlineEnd)
            seenProse = true
            pos = inlineEnd
            continue
        }

        // 5. <pre ...> / ＜pre ...＞ 批评标签
        if (text[pos] == '<' || text[pos] == '＜') {
            val openMatch = PRE_OPEN_REGEX.matchAt(text, pos)
            if (openMatch != null) {
                val bodyStart = openMatch.range.last + 1
                val closeMatch = PRE_CLOSE_REGEX.find(text, bodyStart)
                if (closeMatch != null) {
                    analyses.add(text.substring(bodyStart, closeMatch.range.first).trim())
                    trimTrailingLineIndent(kept)
                    pos = consumeTrailingBlankLines(text, closeMatch.range.last + 1, kept)
                    continue
                } else if (!seenProse) {
                    analyses.add(text.substring(bodyStart).trim())
                    hasUnclosed = true
                    trimTrailingLineIndent(kept)
                    pos = text.length
                    break
                }
            }
        }

        // 6. 普通正文字符：批量推进到下一个潜在标记点
        val next = findNextInterestingIndex(text, pos + 1)
        val chunk = text.substring(pos, next)
        if (!seenProse && chunk.isNotBlank()) {
            seenProse = true
        }
        kept.append(chunk)
        pos = next
    }

    val cleanedRemaining = if (analyses.isEmpty()) {
        text
    } else {
        cleanRemainingText(kept.toString())
    }

    return PreExtractionResult(
        remainingText = cleanedRemaining,
        analyses = analyses,
        hasUnclosed = hasUnclosed,
        endsInLeadingRegion = !seenProse,
    )
}

private fun matchLeadingNonProse(text: String, pos: Int): Int {
    // 空白字符（含全角空格）
    if (text[pos].isWhitespace() || text[pos] == '\u3000') {
        var i = pos + 1
        while (i < text.length && (text[i].isWhitespace() || text[i] == '\u3000')) i++
        return i
    }
    if (text[pos] == '<' || text[pos] == '＜') {
        LEADING_HTML_COMMENT_REGEX.matchAt(text, pos)?.let { return it.range.last + 1 }
        LEADING_SCENE_TAG_REGEX.matchAt(text, pos)?.let { return it.range.last + 1 }
        CLOSED_THINKING_BLOCK_REGEX.matchAt(text, pos)?.let { return it.range.last + 1 }
        LEADING_WRAPPER_TAG_REGEX.matchAt(text, pos)?.let { return it.range.last + 1 }
    }
    return pos
}

private fun isAtLineStart(text: String, pos: Int): Boolean {
    var i = pos - 1
    while (i >= 0 && text[i] != '\n') {
        if (text[i] != ' ' && text[i] != '\t') return false
        i--
    }
    return true
}

private data class FencedBlock(
    val language: String,
    val body: String,
    val endExclusive: Int,
    val closed: Boolean,
)

private fun parseFencedCodeBlock(text: String, start: Int): FencedBlock? {
    val firstLineEnd = text.indexOf('\n', start).let { if (it < 0) text.length else it }
    val firstLine = text.substring(start, firstLineEnd).trimEnd('\r')
    val openMatch = FENCE_OPEN_LINE_REGEX.matchEntire(firstLine) ?: return null

    val fenceToken = openMatch.groupValues[1]
    val fenceChar = fenceToken[0]
    val fenceLen = fenceToken.length
    val info = openMatch.groupValues[2].trim()
    // CommonMark: 反引号围栏的 info string 不能包含反引号（避免误判行内 ```foo```）
    if (fenceChar == '`' && info.contains('`')) return null
    val language = info.substringBefore(' ').substringBefore('\t').lowercase()

    val bodyStart = if (firstLineEnd < text.length) firstLineEnd + 1 else text.length
    var cursor = bodyStart
    while (cursor < text.length) {
        val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
        val line = text.substring(cursor, lineEnd).trimEnd('\r')
        if (isClosingFenceLine(line, fenceChar, fenceLen)) {
            val endExclusive = if (lineEnd < text.length) lineEnd + 1 else lineEnd
            return FencedBlock(
                language = language,
                body = text.substring(bodyStart, cursor),
                endExclusive = endExclusive,
                closed = true,
            )
        }
        cursor = if (lineEnd < text.length) lineEnd + 1 else text.length
    }

    return FencedBlock(
        language = language,
        body = text.substring(bodyStart),
        endExclusive = text.length,
        closed = false,
    )
}

private fun isClosingFenceLine(line: String, fenceChar: Char, minLen: Int): Boolean {
    var i = 0
    var leadingSpaces = 0
    while (i < line.length && (line[i] == ' ' || line[i] == '\t') && leadingSpaces < 3) {
        leadingSpaces++
        i++
    }
    var count = 0
    while (i < line.length && line[i] == fenceChar) {
        count++
        i++
    }
    if (count < minLen) return false
    while (i < line.length) {
        if (line[i] != ' ' && line[i] != '\t') return false
        i++
    }
    return true
}

private fun extractCritiqueFromFence(
    fence: FencedBlock,
    inLeadingRegion: Boolean,
    nearStart: Boolean,
): String? {
    val trimmedBody = fence.body.trim()

    // 1. 显式 ```pre 围栏（闭合或位于开头流式输出中）
    if (fence.language == "pre") {
        if (!fence.closed && !inLeadingRegion) return null
        return stripInnerPreTags(trimmedBody)
    }

    if (fence.language !in FENCE_CRITIQUE_LANGS) return null

    // 2. 围栏内部本身用 <pre>...</pre> 包裹
    val openPre = PRE_OPEN_REGEX.matchAt(trimmedBody, 0)
    if (openPre != null) {
        val innerStart = openPre.range.last + 1
        val closePre = PRE_CLOSE_REGEX.find(trimmedBody, innerStart)
        if (closePre != null && trimmedBody.substring(closePre.range.last + 1).isBlank()) {
            val inner = trimmedBody.substring(innerStart, closePre.range.first).trim()
            if (nearStart || looksLikeAutoRewriteCritique(inner)) {
                return inner
            }
        } else if (closePre == null && inLeadingRegion) {
            return trimmedBody.substring(innerStart).trim()
        }
    }

    // 3. 位于正文顶端的无语言/纯文本/Markdown 围栏，且内容明显是二次生成批评重写分析
    if (nearStart && looksLikeAutoRewriteCritique(trimmedBody)) {
        return trimmedBody
    }

    return null
}

private fun stripInnerPreTags(trimmed: String): String {
    val openPre = PRE_OPEN_REGEX.matchAt(trimmed, 0) ?: return trimmed
    val innerStart = openPre.range.last + 1
    val closePre = PRE_CLOSE_REGEX.find(trimmed, innerStart)
    return if (closePre != null && trimmed.substring(closePre.range.last + 1).isBlank()) {
        trimmed.substring(innerStart, closePre.range.first).trim()
    } else if (closePre == null) {
        trimmed.substring(innerStart).trim()
    } else {
        trimmed
    }
}

internal fun looksLikeAutoRewriteCritique(text: String): Boolean {
    if (text.isBlank()) return false
    val lower = text.lowercase()
    val hasNumberedSection = CRITIQUE_SECTION_NUMBER_REGEX.containsMatchIn(text)
    val matchedMarkers = CRITIQUE_RUBRIC_MARKERS.count { lower.contains(it) }

    if (CRITIQUE_STRONG_MARKERS.any { lower.contains(it) } && (hasNumberedSection || matchedMarkers >= 2)) {
        return true
    }
    return hasNumberedSection && matchedMarkers >= 2
}

private fun findInlineCodeEnd(text: String, start: Int): Int {
    var ticks = 0
    while (start + ticks < text.length && text[start + ticks] == '`') ticks++
    var cursor = start + ticks
    while (cursor < text.length) {
        if (text[cursor] == '`') {
            var closeTicks = 0
            while (cursor + closeTicks < text.length && text[cursor + closeTicks] == '`') closeTicks++
            if (closeTicks == ticks) return cursor + closeTicks
            cursor += closeTicks
        } else {
            cursor++
        }
    }
    return start + ticks
}

private fun findNextInterestingIndex(text: String, start: Int): Int {
    var i = start
    while (i < text.length) {
        when (text[i]) {
            '<', '＜', '`' -> return i
            '\n' -> {
                // 让下一次循环停在下一行行首，以便识别行首围栏
                return i + 1
            }
        }
        i++
    }
    return text.length
}

private fun trimTrailingLineIndent(kept: StringBuilder) {
    var i = kept.length
    while (i > 0 && (kept[i - 1] == ' ' || kept[i - 1] == '\t' || kept[i - 1] == '\u3000')) {
        i--
    }
    if (i < kept.length && (i == 0 || kept[i - 1] == '\n')) {
        kept.setLength(i)
    }
}

private fun consumeTrailingBlankLines(text: String, start: Int, kept: StringBuilder): Int {
    var i = start
    while (i < text.length && (text[i] == ' ' || text[i] == '\t' || text[i] == '\r' || text[i] == '\n')) {
        i++
    }
    // 若前面已有保留下来的非空标签行（如 <scene>林若薇</scene>）且后面还有正文，补回单个换行分隔
    if (i < text.length && kept.isNotEmpty() && !kept.last().isWhitespace()) {
        kept.append('\n')
    }
    return i
}

private fun cleanRemainingText(raw: String): String {
    val trimmedLeading = raw.trimStart('\r', '\n')
    // 若全文只剩空白，直接置空让气泡过滤逻辑跳过
    return if (trimmedLeading.isBlank()) "" else trimmedLeading.trimEnd('\r', '\n')
}
