package me.rerere.rikkahub.ui.components.richtext

import android.content.ClipboardManager
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * 本项目：从气泡长按选区捕获的文本及其位置信息。
 *
 * - [verticalRatio]：选区在气泡渲染区域中的纵向相对位置（`0f..1f`），
 *   当同一句短文本（如「她点了点头」）在两三千字长气泡里出现多次时，用来精准定位用户选中的那一处。
 * - [prefixContext] / [suffixContext]：可选前后文线索（单测或有上下文时进一步消歧）。
 */
data class SelectedBubbleText(
    val selectedText: String,
    val verticalRatio: Float? = null,
    val prefixContext: String = "",
    val suffixContext: String = "",
)

/** 本项目：气泡长按划选后的校正模式——AI 改写或直接手动修改。 */
enum class SelectionFixMode {
    AI,
    MANUAL,
}

/**
 * 本项目：包装 [Clipboard] 用于在不污染系统剪贴板的前提下，从 `BetterSelectionContainer`
 * 的原生复制通道截获当前选中文本交给「AI校正 / 手动校正」。
 *
 * 普通点击「复制」时完全透传给 [delegate]；点击「AI校正」或「手动校正」时先 [armNextCapture] 再触发
 * `BetterSelectionContainer` 自己的 `onCopyRequested`，既能拿到完整选区文本又能自动清掉高亮，
 * 且全程只依赖 Compose 公开 API，不碰 BetterText 内部类。
 */
internal class SelectionFixClipboard(
    private val delegate: Clipboard,
) : Clipboard {
    private var pendingCapture: ((String) -> Unit)? = null

    fun armNextCapture(onCaptured: (String) -> Unit) {
        pendingCapture = onCaptured
    }

    fun clearPendingCapture() {
        pendingCapture = null
    }

    override suspend fun getClipEntry(): ClipEntry? = delegate.getClipEntry()

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val capture = pendingCapture
        if (capture != null) {
            pendingCapture = null
            val text = clipEntry?.clipData?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.text?.toString()
            if (!text.isNullOrBlank()) {
                capture(text)
            }
            return
        }
        delegate.setClipEntry(clipEntry)
    }

    @Deprecated("Delegates to deprecated Clipboard.nativeClipboard")
    @Suppress("DEPRECATION")
    override val nativeClipboard: ClipboardManager
        get() = delegate.nativeClipboard
}

/**
 * 本项目：替换聊天气泡内 BetterSelectionContainer 的 [TextToolbar]，
 * 在系统长按浮动菜单里加入「AI校正」与「手动校正」（位于复制与全选之间）。
 */
internal class SelectionFixTextToolbar(
    private val view: View,
    private val onMenuShown: () -> Unit = {},
    private val onFixSelectionRequested: (
        mode: SelectionFixMode,
        selectionRect: Rect,
        triggerCopy: () -> Unit,
    ) -> Unit,
) : TextToolbar {
    private var actionMode: ActionMode? = null
    private var contentRect: Rect = Rect.Zero
    private var onCopy: (() -> Unit)? = null
    private var onPaste: (() -> Unit)? = null
    private var onCut: (() -> Unit)? = null
    private var onSelectAll: (() -> Unit)? = null

    override var status: TextToolbarStatus = TextToolbarStatus.Hidden
        private set

    private val callback = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            if (mode == null || menu == null) return false
            populateMenu(menu)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            if (mode == null || menu == null) return false
            menu.clear()
            populateMenu(menu)
            return true
        }

        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
            when (item?.itemId) {
                MENU_COPY -> onCopy?.invoke()
                MENU_AI_FIX -> {
                    val copy = onCopy
                    if (copy != null) {
                        onFixSelectionRequested(SelectionFixMode.AI, contentRect, copy)
                    }
                }
                MENU_MANUAL_FIX -> {
                    val copy = onCopy
                    if (copy != null) {
                        onFixSelectionRequested(SelectionFixMode.MANUAL, contentRect, copy)
                    }
                }
                MENU_PASTE -> onPaste?.invoke()
                MENU_CUT -> onCut?.invoke()
                MENU_SELECT_ALL -> onSelectAll?.invoke()
                else -> return false
            }
            mode?.finish()
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode?) {
            if (actionMode === mode) {
                actionMode = null
                status = TextToolbarStatus.Hidden
            }
        }

        override fun onGetContentRect(mode: ActionMode?, view: View?, outRect: android.graphics.Rect?) {
            outRect?.set(
                contentRect.left.toInt(),
                contentRect.top.toInt(),
                contentRect.right.toInt(),
                contentRect.bottom.toInt(),
            )
        }
    }

    private fun populateMenu(menu: Menu) {
        if (onCopy != null) {
            menu.add(0, MENU_COPY, ORDER_COPY, android.R.string.copy)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            // 有选区（可复制）时才显示「AI校正」与「手动校正」
            menu.add(0, MENU_AI_FIX, ORDER_AI_FIX, LABEL_AI_FIX)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            menu.add(0, MENU_MANUAL_FIX, ORDER_MANUAL_FIX, LABEL_MANUAL_FIX)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        if (onPaste != null) {
            menu.add(0, MENU_PASTE, ORDER_PASTE, android.R.string.paste)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        if (onCut != null) {
            menu.add(0, MENU_CUT, ORDER_CUT, android.R.string.cut)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        if (onSelectAll != null) {
            menu.add(0, MENU_SELECT_ALL, ORDER_SELECT_ALL, android.R.string.selectAll)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
    }

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) {
        onMenuShown()
        contentRect = rect
        onCopy = onCopyRequested
        onPaste = onPasteRequested
        onCut = onCutRequested
        onSelectAll = onSelectAllRequested

        val current = actionMode
        if (current == null) {
            status = TextToolbarStatus.Shown
            actionMode = view.startActionMode(callback, ActionMode.TYPE_FLOATING)
        } else {
            current.invalidate()
            current.invalidateContentRect()
        }
    }

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
        onAutofillRequested: (() -> Unit)?,
    ) {
        showMenu(
            rect = rect,
            onCopyRequested = onCopyRequested,
            onPasteRequested = onPasteRequested,
            onCutRequested = onCutRequested,
            onSelectAllRequested = onSelectAllRequested,
        )
    }

    override fun hide() {
        status = TextToolbarStatus.Hidden
        actionMode?.finish()
        actionMode = null
    }

    internal companion object {
        const val MENU_COPY = 1
        const val MENU_AI_FIX = 2
        const val MENU_MANUAL_FIX = 3
        const val MENU_PASTE = 4
        const val MENU_CUT = 5
        const val MENU_SELECT_ALL = 6

        const val ORDER_COPY = 0
        const val ORDER_AI_FIX = 1
        const val ORDER_MANUAL_FIX = 2
        const val ORDER_PASTE = 3
        const val ORDER_CUT = 4
        const val ORDER_SELECT_ALL = 5

        const val LABEL_AI_FIX = "AI校正"
        const val LABEL_MANUAL_FIX = "手动校正"
    }
}
