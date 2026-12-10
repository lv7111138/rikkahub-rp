package me.rerere.rikkahub.ui.components.message

import android.view.MotionEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.unit.dp

/**
 * 需要**真实触摸**才生效的文字按钮。
 *
 * 起因（实测）：拍列表面板里出现过"没有任何输入事件、但按钮的 onClick 被直接调用"的现象
 * （调试记录：plan(invoke) ← ChatVM.skipBeat，而同位置的输入探针一次事件都没收到），
 * 结果整条拍列表被一路跳过、注入被停掉。
 *
 * 这里加一道硬门槛：只有当按钮**真的收到 DOWN 并跟着 UP**（间隔 < 800ms）时才执行回调；
 * 没有触摸输入的调用一律丢弃。正常手点完全不受影响。
 */
@Composable
fun TouchOnlyTextButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var touchArmed by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(0L) }

    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        },
        modifier = modifier
            .pointerInteropFilter { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downAt = System.currentTimeMillis()
                        touchArmed = true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        touchArmed = touchArmed && System.currentTimeMillis() - downAt < 800L
                    }
                }
                false
            }
            .clickable(enabled = enabled) {
                if (touchArmed) {
                    touchArmed = false
                    onClick()
                }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}
