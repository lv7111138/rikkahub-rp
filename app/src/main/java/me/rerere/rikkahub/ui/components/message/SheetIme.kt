package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch

/**
 * 面板内输入框的「键盘别盖住我」。
 *
 * 背景：剧情助手面板和选段校正弹层用的是页面内蒙版 [SheetOverlay]，不是 Dialog，
 * 键盘弹出时系统不会替我们挪内容（Dialog / ModalBottomSheet 会）。
 * [SheetOverlay] 自己已经 `imePadding()` 把整块卡片顶到键盘上沿，
 * 但面板内部是「中间滚动、底部按钮固定」的布局：**聚焦的输入框可能在滚动区里被顶到外面**，
 * 光标那一行看不见，用户不知道自己打了什么字。
 *
 * 这个修饰符做两件事：
 * 1. 输入框拿到焦点时请求 `bringIntoView()`，把它滚进可视区；
 * 2. 键盘高度变化（弹出/收起）时再请求一次——第一次请求发生在键盘动画之前，
 *    算出来的可视区还是旧的，落位后必须重算，否则"滚进可视区"会被随后的顶起推翻。
 *
 * 用 `bringIntoViewRequester` 而不是自己算滚动量：外层可能是 verticalScroll，
 * 也可能是 LazyColumn，甚至不是滚动容器（那就什么都不做），交给 Compose 找最近的父级。
 */
@Composable
fun Modifier.imeBringIntoView(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    // 读一次 ime 的 bottom：键盘高度变了会重算这个 Composable，从而触发下面的 effect
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)

    LaunchedEffect(focused, imeBottom) {
        if (focused) requester.bringIntoView()
    }

    return this
        .bringIntoViewRequester(requester)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) {
                scope.launch { requester.bringIntoView() }
            }
        }
}
