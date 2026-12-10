package me.rerere.rikkahub.ui.components.richtext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * BetterText 长按分句扩选：边界切分规则 + 手势状态机回归单测。
 */
class BetterSelectionClauseExpanderTest {

    private fun expandSubstring(text: String, initial: String): String? {
        val start = text.indexOf(initial)
        require(start >= 0) { "Substring '$initial' not found in '$text'" }
        val span = expandChineseClauseRange(text, start, start + initial.length) ?: return null
        return text.substring(span.start, span.end)
    }

    @Test
    fun `expands short chinese word to full clause between punctuation`() {
        val text = "夜风起了，她顿了顿，低声道：“你走吧。”"

        assertEquals("夜风起了", expandSubstring(text, "夜风"))
        assertEquals("她顿了顿", expandSubstring(text, "顿"))
        assertEquals("低声道", expandSubstring(text, "低声"))
        assertEquals("你走吧", expandSubstring(text, "走"))
    }

    @Test
    fun `stops at ellipsis em-dash and newlines while preserving middle dots and decimals`() {
        val text = "艾莉丝·冯停下脚步——已经是 14:30 了，体温 36.5 度……\n第二行开头，继续往前走。"

        assertEquals("艾莉丝·冯停下脚步", expandSubstring(text, "脚步"))
        assertEquals("已经是 14:30 了", expandSubstring(text, "已经"))
        assertEquals("体温 36.5 度", expandSubstring(text, "体温"))
        assertEquals("第二行开头", expandSubstring(text, "开头"))
        assertEquals("继续往前走", expandSubstring(text, "往前"))
    }

    @Test
    fun `expands embedded english word or number inside chinese clause`() {
        val text = "他转头喊了声Alice便快步离开，留下她一个人。"

        assertEquals("他转头喊了声Alice便快步离开", expandSubstring(text, "Alice"))
    }

    @Test
    fun `keeps pure english and code at single word level`() {
        val english = "Hello world, this is a simple test."
        val code = "val result = computeValue(foo, bar)"

        assertNull(expandSubstring(english, "Hello"))
        assertNull(expandSubstring(english, "simple"))
        assertNull(expandSubstring(code, "computeValue"))
    }

    @Test
    fun `does not expand punctuation whitespace or inline replacement character`() {
        val text = "夜风起了，她\uFFFC顿了顿。"

        assertNull(expandSubstring(text, "，"))
        assertNull(expandSubstring(text, "\uFFFC"))
        // 碰到行内元素占位符应在其边界处停止，不吞入 \uFFFC
        assertEquals("顿了顿", expandSubstring(text, "顿"))
    }

    @Test
    fun `tracker expands initial long press and survives pre-release micro jitter`() {
        val textObj = Any()
        val tracker = SelectionClauseExpandTracker()

        val initialWord = TrackedSelection(textObj, 5, textObj, 7)
        val clause = ClauseSpan(5, 9)

        // 1. 初次长按起选：扩展为分句
        assertEquals(
            clause,
            tracker.onSelectionChanged(initialWord, isAllSelected = false) { clause },
        )

        // 2. 扩选写入后的回声：不重复改写
        val expandedTracked = TrackedSelection(textObj, 5, textObj, 9)
        assertNull(tracker.onSelectionChanged(expandedTracked, isAllSelected = false) { clause })

        // 3. 抬手前手指微抖触发 extend() 写回原短词：保持扩选结果不回弹
        assertEquals(
            clause,
            tracker.onSelectionChanged(initialWord, isAllSelected = false) { clause },
        )
        assertNull(tracker.onSelectionChanged(expandedTracked, isAllSelected = false) { clause })

        // 4. 抬手弹出浮动菜单后，用户拖水滴（哪怕单帧直接缩回原短词）绝不干涉
        tracker.onMenuShown()
        assertNull(tracker.onSelectionChanged(initialWord, isAllSelected = false) { clause })
    }

    @Test
    fun `tracker does not interfere with continuous drag handle move or selectAll`() {
        val textObj = Any()
        val tracker = SelectionClauseExpandTracker()

        val initialWord = TrackedSelection(textObj, 10, textObj, 12)
        val clause = ClauseSpan(8, 16)
        assertEquals(
            clause,
            tracker.onSelectionChanged(initialWord, isAllSelected = false) { clause },
        )
        tracker.onSelectionChanged(TrackedSelection(textObj, 8, textObj, 16), isAllSelected = false) { clause }

        // 长按不抬手直接往右拖到 22（共享 initialWord 起点 10）：放行连拖并清除挂起状态
        assertNull(
            tracker.onSelectionChanged(
                TrackedSelection(textObj, 10, textObj, 22),
                isAllSelected = false,
            ) { ClauseSpan(0, 30) }
        )

        // 之后微调左水滴（共享终点 22）：放行
        assertNull(
            tracker.onSelectionChanged(
                TrackedSelection(textObj, 14, textObj, 22),
                isAllSelected = false,
            ) { ClauseSpan(0, 30) }
        )

        // 全选：绝不改写
        assertNull(
            tracker.onSelectionChanged(
                TrackedSelection(textObj, 0, textObj, 50),
                isAllSelected = true,
            ) { ClauseSpan(0, 5) }
        )

        // 同一气泡内未取消直接长按另一处全新短词：重新触发分句扩选
        val newWord = TrackedSelection(textObj, 30, textObj, 32)
        val newClause = ClauseSpan(28, 38)
        assertEquals(
            newClause,
            tracker.onSelectionChanged(newWord, isAllSelected = false) { newClause },
        )
    }
}
