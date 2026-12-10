package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiEditing
import me.rerere.hugeicons.stroke.AlertCircle
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState

/**
 * 页面内底部弹层（**不用 ModalBottomSheet，也不用 Dialog**）。
 *
 * 起因（实测踩过的坑）：拍列表弹层用 ModalBottomSheet 时，打开期间会持续收到点击事件，
 * 把整条拍列表一路推进到结束；换成 Dialog 后，切出应用再切回来的瞬间又会重新开始一串点击。
 * 两种容器的共同点是它们都引入了额外的窗口/手势层（scrim、sheet 拖拽状态、独立 window），
 * 系统侧的指针流被打断后会被重放。
 *
 * 这里退回到最朴素的做法：就在当前组合里画一层蒙版 + 底部卡片，
 * 没有额外窗口、没有 scrim 手势状态，指针事件只走这一棵视图树。
 *
 * 键盘与导航栏：蒙版铺满全屏（含状态栏/导航栏下方的遮罩），卡片通过外层 `ime` inset
 * 整体抬高到键盘上沿，内部再用 `navigationBars.exclude(ime)` 避开手势条，避免键盘弹出时
 * 出现双倍留白。
 */
@Composable
fun SheetOverlay(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    fullScreen: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (fullScreen) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 8.dp)
                    .windowInsetsPadding(
                        WindowInsets.ime
                            .union(WindowInsets.navigationBars)
                            .only(WindowInsetsSides.Bottom),
                    ),
                content = content,
            )
        }
        return
    }

    val interaction = remember { MutableInteractionSource() }
    Box(modifier = modifier.fillMaxSize()) {
        // 全屏蒙版：点击关闭
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.48f))
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 16.dp)
                .windowInsetsPadding(WindowInsets.ime.only(WindowInsetsSides.Bottom)),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 2.dp,
                border = BorderStroke(
                    0.5.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .windowInsetsPadding(
                            WindowInsets.navigationBars
                                .exclude(WindowInsets.ime)
                                .only(WindowInsetsSides.Bottom),
                        ),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 10.dp)
                            .width(36.dp)
                            .height(4.dp)
                            .background(
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
                                shape = RoundedCornerShape(2.dp),
                            ),
                    )
                    content()
                }
            }
        }
    }
}

/**
 * 剧情辅助系弹层统一顶栏：图标徽章 + 标题 + 副标题 + 右侧附加槽/关闭按钮。
 */
@Composable
internal fun OracleSheetHeader(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onDismiss: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(36.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMediumEmphasized,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null || onDismiss != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                trailing?.invoke(this)
                if (onDismiss != null) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = HugeIcons.Cancel01,
                            contentDescription = "关闭",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 本项目：参谋顶栏用的紧凑「辅助模型」快捷选择胶囊。
 *
 * 直接复用全局 [Settings.advanceModelId] 与 [ModelListSheet]，放在 [OracleSheetHeader] 右侧 `trailing`
 * 槽位，不额外增加聊天区垂直占用，键盘弹出时也能随时查看和切换。
 */
@Composable
internal fun AdvanceModelPickerChip(
    settings: Settings,
    onSelect: (Model?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val advanceModelListState = rememberModelListState(
        modelId = settings.advanceModelId,
        providers = settings.providers,
        type = ModelType.CHAT,
    )
    val advanceModel = advanceModelListState.currentModel
    val label = advanceModel?.displayName ?: stringResource(R.string.setting_model_page_advance_model_follow_fast)

    Surface(
        onClick = { advanceModelListState.open() },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        border = BorderStroke(
            0.5.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 5.dp)
                .widthIn(max = 112.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = HugeIcons.AiEditing,
                contentDescription = stringResource(R.string.setting_model_page_advance_model),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                imageVector = HugeIcons.ArrowDown01,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
            )
        }
    }

    ModelListSheet(
        state = advanceModelListState,
        title = stringResource(R.string.setting_model_page_advance_model),
        clearLabel = stringResource(R.string.setting_model_page_advance_model_follow_fast),
        onClear = { onSelect(null) },
        onSelect = { onSelect(it) },
    )
}

/**
 * 本项目：未设置设定摘要时的统一提示横幅（小手机 / 故事大纲 / 剧情参谋共用）。
 */
@Composable
internal fun DigestMissingBanner(
    onOpenAssistantPrompt: () -> Unit,
    title: String = "这个角色卡还没有设定摘要",
    body: String = "小手机、故事大纲与剧情参谋依赖设定摘要，建议先去角色卡提示词页生成",
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            0.5.dp,
            MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = HugeIcons.AlertCircle,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                )
            }
            FilledTonalButton(
                onClick = onOpenAssistantPrompt,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) { Text("去生成") }
        }
    }
}
