package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import me.rerere.bettertext.text.BetterSelectionContainer

private val LocalInSelectionContainer = staticCompositionLocalOf { false }

private class ContainerVerticalBounds {
    var topInRoot: Float = 0f
    var height: Float = 0f
}

/**
 * 清空文字选中的票据：值一变，选择容器就重建一次，选中高亮与控制柄随之消失。
 *
 * 用它是因为 BetterText 的选择状态藏在容器内部，外部拿不到「清空」的入口；
 * 重建容器是唯一可靠且不依赖库内部实现的做法。聊天页点气泡（进/出沉浸模式）时 +1。
 */
val LocalTextSelectionEpoch = staticCompositionLocalOf { 0 }

/**
 * 让 [content] 里的 BetterText 可以长按选择。
 *
 * 已经在一个选择容器里时直接并入外层，比如消息里的代码块，这样代码能和正文连着选；
 * 不在时（如更新日志里的代码块）自己建一个。不要在这里面再套 `BetterSelectionContainer`，
 * 里层的容器会把文字从外层拿走。
 *
 * 本项目：传入 [onFixSelection] 时，在长按选字的浮动菜单中加入「AI校正」与「手动校正」按钮，
 * 点击后经剪贴板代理截获选中文本（不污染系统剪贴板）并记录选区纵向位置，直接弹出对应校正面板。
 */
@Composable
fun SelectableContent(
    onFixSelection: ((SelectedBubbleText, SelectionFixMode) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    if (LocalInSelectionContainer.current) {
        content()
    } else {
        val epoch = LocalTextSelectionEpoch.current
        key(epoch) {
            // 本项目：中文长按起选自动扩为标点间分句（与原生 SelectionContainer 一致）
            val clauseTracker = remember { SelectionClauseExpandTracker() }
            if (onFixSelection == null) {
                val baseToolbar = LocalTextToolbar.current
                val observingToolbar = remember(baseToolbar, clauseTracker) {
                    ObservingTextToolbar(
                        delegate = baseToolbar,
                        onMenuShown = clauseTracker::onMenuShown,
                    )
                }
                CompositionLocalProvider(LocalTextToolbar provides observingToolbar) {
                    BetterSelectionContainer {
                        ExpandBetterSelectionToClause(clauseTracker)
                        CompositionLocalProvider(LocalInSelectionContainer provides true, content)
                    }
                }
            } else {
                val view = LocalView.current
                val realClipboard = LocalClipboard.current
                val latestOnFix by rememberUpdatedState(onFixSelection)
                val bounds = remember { ContainerVerticalBounds() }
                val interceptingClipboard = remember(realClipboard) {
                    SelectionFixClipboard(realClipboard)
                }
                val customToolbar = remember(view, interceptingClipboard, clauseTracker) {
                    SelectionFixTextToolbar(
                        view = view,
                        onMenuShown = clauseTracker::onMenuShown,
                        onFixSelectionRequested = { mode, rect, triggerCopy ->
                            val yRatio = if (bounds.height > 1f) {
                                val midY = (rect.top + rect.bottom) * 0.5f
                                ((midY - bounds.topInRoot) / bounds.height).coerceIn(0f, 1f)
                            } else {
                                null
                            }
                            interceptingClipboard.armNextCapture { text ->
                                latestOnFix(
                                    SelectedBubbleText(
                                        selectedText = text,
                                        verticalRatio = yRatio,
                                    ),
                                    mode,
                                )
                            }
                            triggerCopy()
                        },
                    )
                }
                DisposableEffect(customToolbar, interceptingClipboard) {
                    onDispose {
                        customToolbar.hide()
                        interceptingClipboard.clearPendingCapture()
                    }
                }
                CompositionLocalProvider(
                    LocalTextToolbar provides customToolbar,
                    LocalClipboard provides interceptingClipboard,
                ) {
                    BetterSelectionContainer(
                        modifier = Modifier.onGloballyPositioned { coords ->
                            bounds.topInRoot = coords.positionInRoot().y
                            bounds.height = coords.size.height.toFloat()
                        },
                    ) {
                        ExpandBetterSelectionToClause(clauseTracker)
                        CompositionLocalProvider(LocalInSelectionContainer provides true, content)
                    }
                }
            }
        }
    }
}
