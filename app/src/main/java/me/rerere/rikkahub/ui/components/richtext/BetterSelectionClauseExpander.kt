package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * 本项目：左闭右开字符范围 `[start, end)`。
 */
internal data class ClauseSpan(
    val start: Int,
    val end: Int,
)

/**
 * 本项目：将 BetterText 长按起选得到的中文短词 `[start, end)`（ICU 词典分词通常只选 1~2 字），
 * 扩展为相邻标点/换行之间的完整分句，与原生 Compose `SelectionContainer` 的中文长按体验一致。
 *
 * - 仅在中文（含中日韩字符或紧邻中文的嵌入数字/外文词）场景扩展；
 *   纯英文段落或代码块保持单词级起选，不整行乱扩。
 * - 长按直接落在标点、空白或行内元素占位符（`\uFFFC`）上时保持原样。
 */
internal fun expandChineseClauseRange(
    text: CharSequence,
    start: Int,
    end: Int,
): ClauseSpan? {
    if (text.isEmpty() || start < 0 || end > text.length || start >= end) return null

    var hasWordContent = false
    var hasCjk = false
    for (i in start until end) {
        val ch = text[i]
        if (ch == OBJECT_REPLACEMENT_CHAR) return null
        if (isCjkChar(ch)) {
            hasCjk = true
            hasWordContent = true
        } else if (!ch.isWhitespace() && !isClauseBoundaryAt(text, i)) {
            hasWordContent = true
        }
    }
    if (!hasWordContent) return null

    // 嵌入在中文句子里的数字或英文词（如「第3章」「叫Alice的女孩」）同样按中文分句扩展
    if (!hasCjk) {
        val leftIsCjk = start > 0 && isCjkChar(text[start - 1])
        val rightIsCjk = end < text.length && isCjkChar(text[end])
        if (!leftIsCjk && !rightIsCjk) return null
    }

    var left = start
    while (left > 0 && !isClauseBoundaryAt(text, left - 1)) {
        left--
    }
    var right = end
    while (right < text.length && !isClauseBoundaryAt(text, right)) {
        right++
    }

    while (left < start && text[left].isWhitespace()) left++
    while (right > end && text[right - 1].isWhitespace()) right--

    return if (left == start && right == end) null else ClauseSpan(left, right)
}

private fun isCjkChar(ch: Char): Boolean {
    val code = ch.code
    return code in 0x4E00..0x9FFF ||
        code in 0x3400..0x4DBF ||
        code in 0xF900..0xFAFF ||
        code in 0x3040..0x30FF
}

private fun isClauseBoundaryAt(text: CharSequence, index: Int): Boolean {
    val ch = text[index]
    if (ch == '\n' || ch == '\r' || ch == '\t' || ch == OBJECT_REPLACEMENT_CHAR || ch == '\u0000') {
        return true
    }
    if (ch in CLAUSE_BOUNDARY_CHARS) return true

    // 小数点（36.5 / v3.3.0）与时间冒号（14:30）不截断分句，其余半角句点/冒号按标点断开
    if (ch == '.' || ch == ':') {
        val prevDigit = index > 0 && text[index - 1] in '0'..'9'
        val nextDigit = index + 1 < text.length && text[index + 1] in '0'..'9'
        return !(prevDigit && nextDigit)
    }

    // 英文撇号（Alice's / don't）不截断词，孤立单引号按标点断开
    if (ch == '\'') {
        val prevAsciiLetter = index > 0 && isAsciiLetter(text[index - 1])
        val nextAsciiLetter = index + 1 < text.length && isAsciiLetter(text[index + 1])
        return !(prevAsciiLetter && nextAsciiLetter)
    }

    return false
}

private fun isAsciiLetter(ch: Char): Boolean = ch in 'a'..'z' || ch in 'A'..'Z'

private const val OBJECT_REPLACEMENT_CHAR = '\uFFFC'

private val CLAUSE_BOUNDARY_CHARS: Set<Char> = hashSetOf(
    // 中文标点与分隔符
    '，', '。', '！', '？', '；', '：', '、', '…', '—', '～', '〜',
    // 中英文成对引号与括号
    '“', '”', '‘', '’', '「', '」', '『', '』',
    '《', '》', '（', '）', '【', '】', '〔', '〕', '〈', '〉', '〖', '〗', '〝', '〞',
    '"', '(', ')', '[', ']', '{', '}', '<', '>',
    // 其余半角分隔标点
    ',', '!', '?', ';', '|', '\\', '/',
)

/**
 * 本项目：以引用相等比较文本块身份、按值比较偏移的选区快照
 * （BetterText 的 `Selection` / `SelectionPoint` 未重写 `equals`）。
 */
internal class TrackedSelection(
    val startText: Any,
    val startOffset: Int,
    val endText: Any,
    val endOffset: Int,
) {
    fun sameAs(other: TrackedSelection?): Boolean =
        other != null &&
            startText === other.startText &&
            startOffset == other.startOffset &&
            endText === other.endText &&
            endOffset == other.endOffset

    fun sharesEndpointWith(other: TrackedSelection): Boolean =
        samePoint(startText, startOffset, other.startText, other.startOffset) ||
            samePoint(startText, startOffset, other.endText, other.endOffset) ||
            samePoint(endText, endOffset, other.startText, other.startOffset) ||
            samePoint(endText, endOffset, other.endText, other.endOffset)

    private fun samePoint(t1: Any, o1: Int, t2: Any, o2: Int): Boolean =
        t1 === t2 && o1 == o2
}

/**
 * 本项目：识别 BetterText 的「长按首次起选」并屏蔽抬手前的 1px 抖动回弹，
 * 绝不干扰全选、长按连拖以及抬手后的左右水滴微调。
 */
internal class SelectionClauseExpandTracker {
    private var lastSeen: TrackedSelection? = null
    private var pendingInitialWord: TrackedSelection? = null
    private var pendingExpanded: TrackedSelection? = null

    /** 浮动菜单一旦弹出，说明本次长按已抬手，释放防抖锁，后续任意水滴拖拽均原样放行。 */
    fun onMenuShown() {
        pendingInitialWord = null
        pendingExpanded = null
    }

    /**
     * 每次 `registry.selection` 变化时调用；需要改写选区时返回目标 [ClauseSpan]，否则返回 null。
     */
    fun onSelectionChanged(
        current: TrackedSelection?,
        isAllSelected: Boolean,
        computeExpanded: () -> ClauseSpan?,
    ): ClauseSpan? {
        if (current == null) {
            lastSeen = null
            pendingInitialWord = null
            pendingExpanded = null
            return null
        }

        // 自己刚刚扩写后的回声
        if (current.sameAs(pendingExpanded)) {
            lastSeen = current
            return null
        }

        // 长按尚未抬手（菜单未弹出）时手指微抖触发 BetterText.extend() 把选区写回原短词：保持扩选结果
        val activeExpanded = pendingExpanded
        if (activeExpanded != null && current.sameAs(pendingInitialWord)) {
            lastSeen = activeExpanded
            return ClauseSpan(activeExpanded.startOffset, activeExpanded.endOffset)
        }

        if (isAllSelected || current.startText !== current.endText || current.startOffset >= current.endOffset) {
            pendingInitialWord = null
            pendingExpanded = null
            lastSeen = current
            return null
        }

        val prev = lastSeen
        val initial = pendingInitialWord
        // 共享任一端点说明正在拖水滴或长按连拖，放行不干预
        if ((prev != null && current.sharesEndpointWith(prev)) ||
            (initial != null && current.sharesEndpointWith(initial))
        ) {
            pendingInitialWord = null
            pendingExpanded = null
            lastSeen = current
            return null
        }

        // 新一次长按起选：按标点边界扩展分句
        val expanded = computeExpanded()
        if (expanded == null || (expanded.start == current.startOffset && expanded.end == current.endOffset)) {
            pendingInitialWord = null
            pendingExpanded = null
            lastSeen = current
            return null
        }

        val expandedTracked = TrackedSelection(
            startText = current.startText,
            startOffset = expanded.start,
            endText = current.endText,
            endOffset = expanded.end,
        )
        pendingInitialWord = current
        pendingExpanded = expandedTracked
        lastSeen = expandedTracked
        return expanded
    }
}

/**
 * 本项目：透传系统默认 [TextToolbar]，仅在菜单弹出时通知 [onMenuShown]（供非校正容器的扩选状态机解锁）。
 */
internal class ObservingTextToolbar(
    private val delegate: TextToolbar,
    private val onMenuShown: () -> Unit,
) : TextToolbar {
    override val status: TextToolbarStatus
        get() = delegate.status

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) {
        onMenuShown()
        delegate.showMenu(
            rect = rect,
            onCopyRequested = onCopyRequested,
            onPasteRequested = onPasteRequested,
            onCutRequested = onCutRequested,
            onSelectAllRequested = onSelectAllRequested,
        )
    }

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
        onAutofillRequested: (() -> Unit)?,
    ) {
        onMenuShown()
        delegate.showMenu(
            rect = rect,
            onCopyRequested = onCopyRequested,
            onPasteRequested = onPasteRequested,
            onCutRequested = onCutRequested,
            onSelectAllRequested = onSelectAllRequested,
            onAutofillRequested = onAutofillRequested,
        )
    }

    override fun hide() {
        delegate.hide()
    }
}

/**
 * 本项目：挂在 `BetterSelectionContainer` 内部，监听初始长按起选并自动扩展为标点之间的整段分句。
 */
@Composable
internal fun ExpandBetterSelectionToClause(
    tracker: SelectionClauseExpandTracker,
) {
    val registry = BetterSelectionBridge.localRegistry().current ?: return
    LaunchedEffect(registry, tracker) {
        snapshotFlow { BetterSelectionBridge.readSelection(registry) }.collect { snapshot ->
            val tracked = snapshot?.let {
                TrackedSelection(
                    startText = it.startText,
                    startOffset = it.startOffset,
                    endText = it.endText,
                    endOffset = it.endOffset,
                )
            }
            val targetSpan = tracker.onSelectionChanged(
                current = tracked,
                isAllSelected = snapshot != null && BetterSelectionBridge.isAllSelected(registry),
                computeExpanded = {
                    val snap = snapshot ?: return@onSelectionChanged null
                    val layoutText = BetterSelectionBridge.layoutTextOf(snap.startText)
                        ?: return@onSelectionChanged null
                    val raw = expandChineseClauseRange(
                        text = layoutText,
                        start = snap.startOffset,
                        end = snap.endOffset,
                    ) ?: return@onSelectionChanged null
                    BetterSelectionBridge.snapRange(snap.startText, raw.start, raw.end)
                },
            )
            if (targetSpan != null && snapshot != null) {
                BetterSelectionBridge.setSingleTextSelection(
                    registry,
                    snapshot.startText,
                    targetSpan.start,
                    targetSpan.end,
                )
            }
        }
    }
}
