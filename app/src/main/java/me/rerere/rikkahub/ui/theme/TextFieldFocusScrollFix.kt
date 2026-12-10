package me.rerere.rikkahub.ui.theme

import android.os.SystemClock
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration

/**
 * 修复 Compose `CoreTextField` 在未获焦时首次点击/长按会自动滚回顶部的问题（本项目）。
 *
 * 成因：未获焦的多行 `OutlinedTextField` 初始选区为 `TextRange(0)`。用户先往下滚动，
 * 再首次点击或长按文本时，`CoreTextField` 的 `onFocusChanged` 会在选区更新之前触发
 * `bringSelectionEndIntoView(TextRange(0))`，把输入框自身以及外层滚动容器一并拉回顶部。
 *
 * 做法：在根容器监听 `PointerEventPass.Initial`（不消费任何事件），记录最近一次按下时刻
 * 与是否正在拖拽；在随后 600ms 内的非拖拽状态下，若触发了向上回滚（`distance < 0f`），
 * 将本次滚动距离抑制为 `0f`。正常拖拽选区手柄与键盘弹起（向下滚出遮挡）不受影响。
 */
private class TextFieldFocusScrollFixState {
    var isPressed: Boolean = false
    var lastPressUptimeMs: Long = 0L
    var pressPosition: Offset = Offset.Unspecified
    var isDragging: Boolean = false
}

@Composable
internal fun ProvideTextFieldFocusScrollFix(
    content: @Composable () -> Unit,
) {
    val defaultSpec = LocalBringIntoViewSpec.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val touchState = remember { TextFieldFocusScrollFixState() }

    val fixedSpec = remember(defaultSpec, touchState) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(
                offset: Float,
                size: Float,
                containerSize: Float,
            ): Float {
                val distance = defaultSpec.calculateScrollDistance(offset, size, containerSize)
                val sincePress = SystemClock.uptimeMillis() - touchState.lastPressUptimeMs
                if (distance < 0f && !touchState.isDragging && (touchState.isPressed || sincePress in 0L..800L)) {
                    return 0f
                }
                return distance
            }
        }
    }

    Box(
        propagateMinConstraints = true,
        modifier = Modifier.pointerInput(touchSlop, touchState) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    when (event.type) {
                        PointerEventType.Press -> {
                            touchState.isPressed = true
                            touchState.lastPressUptimeMs = SystemClock.uptimeMillis()
                            touchState.pressPosition = event.changes.firstOrNull()?.position ?: Offset.Unspecified
                            touchState.isDragging = false
                        }

                        PointerEventType.Move -> {
                            val pos = event.changes.firstOrNull()?.position
                            if (pos != null && touchState.pressPosition != Offset.Unspecified) {
                                if ((pos - touchState.pressPosition).getDistance() > touchSlop) {
                                    touchState.isDragging = true
                                }
                            }
                        }

                        PointerEventType.Release -> {
                            touchState.isPressed = false
                            touchState.isDragging = false
                        }
                    }
                }
            }
        },
    ) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides fixedSpec) {
            content()
        }
    }
}
