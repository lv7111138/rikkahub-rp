package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem

/**
 * 聊天页列表顶部渐隐的开关。
 *
 * 渐隐本身是上游 [ChatList] 里的 `Modifier.topFadingEdge`（让内容自己变透明，而不是盖一层背景色，
 * 这样背景图和动态渐变背景不会被盖住）。
 *
 * 列表布局跟着开关走**两套**（照扩展规范 `ChatList.kt:578-597`）：
 * - 开 = 标题栏透明、消息滚进它下面并在顶部渐隐（留白走 `contentPadding`）；
 * - 关（默认）= 旧版：列表整体让出标题栏高度（`padding`），消息止步于标题栏下沿、不渐隐。
 *   这一档 [ChatList] 不会调用本修饰符（`chatTopFade(false, …)` 等价于不挂），
 *   但预览搜索页仍然把它当"开关"用，所以保留 enabled 参数。
 */
fun Modifier.chatTopFade(
    enabled: Boolean,
    height: Dp,
): Modifier = if (enabled) topFadingEdge(height) else this

/** 「聊天页顶部渐隐」的设置卡片，放在设置 → 偏好设置 → 界面 里。 */
@Composable
fun ChatTopFadeCard(
    displaySetting: DisplaySetting,
    updateDisplaySetting: (DisplaySetting) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(
        modifier = modifier,
        title = { Text("聊天页（自定义）") },
    ) {
        switchItem(
            checked = displaySetting.chatTopFadeEnabled,
            onCheckedChange = { updateDisplaySetting(displaySetting.copy(chatTopFadeEnabled = it)) },
            supportingContent = { Text("消息滚到标题栏下面时逐渐淡出；关掉则消息停在标题栏下沿，不再淡出") },
            headlineContent = { Text("顶部渐隐") },
        )
    }
}
