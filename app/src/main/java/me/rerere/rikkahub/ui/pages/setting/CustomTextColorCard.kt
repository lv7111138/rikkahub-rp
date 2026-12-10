package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.ui.components.richtext.TextColoring
import me.rerere.rikkahub.ui.components.richtext.parseHexColor
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupScope
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.theme.LocalDarkMode

/**
 * 「文本着色」的设置卡片：总开关 + 对白/旁白/心理三种颜色。
 *
 * 颜色用十六进制输入，留空跟着默认值走（默认值随深浅色切换，见 [TextColoring]）；
 * 这样不用为每种颜色维护一套取色器，重开设置页也能一眼看出当前值。
 */
@Composable
fun CustomTextColorCard(
    displaySetting: DisplaySetting,
    updateDisplaySetting: (DisplaySetting) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(
        modifier = modifier,
        title = { Text("文本着色（自定义）") },
    ) {
        switchItem(
            checked = displaySetting.textColorEnabled,
            onCheckedChange = { updateDisplaySetting(displaySetting.copy(textColorEnabled = it)) },
            supportingContent = { Text("按类型给正文上色：引号对白、括号旁白、斜体心理") },
            headlineContent = { Text("启用文本着色") },
        )
        hexColorItem(
            title = "对白颜色",
            value = displaySetting.quoteColor,
            darkFallback = TextColoring.DEFAULT_DIALOGUE_COLOR_DARK,
            lightFallback = TextColoring.DEFAULT_DIALOGUE_COLOR_LIGHT,
            onValueChange = { updateDisplaySetting(displaySetting.copy(quoteColor = it)) },
        )
        hexColorItem(
            title = "旁白颜色",
            value = displaySetting.bracketColor,
            darkFallback = TextColoring.DEFAULT_NARRATION_COLOR_DARK,
            lightFallback = TextColoring.DEFAULT_NARRATION_COLOR_LIGHT,
            onValueChange = { updateDisplaySetting(displaySetting.copy(bracketColor = it)) },
        )
        hexColorItem(
            title = "心理颜色",
            value = displaySetting.italicsColor,
            darkFallback = TextColoring.DEFAULT_THOUGHT_COLOR_DARK,
            lightFallback = TextColoring.DEFAULT_THOUGHT_COLOR_LIGHT,
            onValueChange = { updateDisplaySetting(displaySetting.copy(italicsColor = it)) },
        )
    }
}

// CardGroup 的内容 lambda 不是 @Composable（它只是把条目收进列表），所以这里只组装条目，
// 真正的 UI 放进下面两个 @Composable 里
private fun CardGroupScope.hexColorItem(
    title: String,
    value: String,
    darkFallback: String,
    lightFallback: String,
    onValueChange: (String) -> Unit,
) {
    formItem(
        headlineContent = { Text(title) },
        trailingContent = { HexColorPreview(value = value, darkFallback = darkFallback, lightFallback = lightFallback) },
    ) {
        HexColorField(
            value = value,
            darkFallback = darkFallback,
            lightFallback = lightFallback,
            onValueChange = onValueChange,
        )
    }
}

@Composable
private fun HexColorPreview(value: String, darkFallback: String, lightFallback: String) {
    val darkMode = LocalDarkMode.current
    val fallback = if (darkMode) darkFallback else lightFallback
    val color = parseHexColor(value) ?: parseHexColor(fallback) ?: Color.Gray
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
private fun HexColorField(
    value: String,
    darkFallback: String,
    lightFallback: String,
    onValueChange: (String) -> Unit,
) {
    val darkMode = LocalDarkMode.current
    val fallback = if (darkMode) darkFallback else lightFallback
    // 输入途中（比如只打了 "#E1"）不往设置里写，本地留一份草稿
    var draft by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = draft,
        onValueChange = { input ->
            draft = input
            if (input.isBlank()) {
                onValueChange("")
            } else if (parseHexColor(input) != null) {
                onValueChange(input.trim())
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        singleLine = true,
        isError = draft.isNotBlank() && parseHexColor(draft) == null,
        placeholder = { Text("留空跟随默认（$fallback）") },
        supportingText = { Text("#RRGGBB，留空跟随默认色") },
    )
}
