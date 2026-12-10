package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.ListTodo
import me.rerere.hugeicons.stroke.PlayCircle
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.data.model.BeatPlan

/**
 * 输入框上方那条紧凑的节拍状态条，点整条打开节拍列表弹层（[BeatPlanSheet]）。
 *
 * **常驻**：没有计划时显示「剧情规划」（此时点进去是规划入口），
 * 有计划后这一行变成「第 N / M 节拍 · 标题」，右侧配「下一节拍」（末节拍为「完成」）胶囊。
 * **不自动推进**，切换节拍永远由人点。
 */
@Composable
fun BeatPlanBar(
    plan: BeatPlan?,
    onOpen: () -> Unit,
    onAdvance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = plan?.takeIf { it.isActive }

    if (active == null) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SubtleOverlayTextButton(
                label = "剧情规划",
                leadingIcon = HugeIcons.ListTodo,
                onClick = onOpen,
            )
        }
        return
    }

    val title = active.current?.title.orEmpty()
    val label = if (title.isBlank()) active.progressLabel else "${active.progressLabel} · $title"

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubtleOverlayTextButton(
            label = label,
            leadingIcon = if (active.isFinished) HugeIcons.Tick01 else HugeIcons.PlayCircle,
            onClick = onOpen,
            modifier = Modifier.weight(1f, fill = false),
            containerColor = if (active.isFinished) {
                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
            } else {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
            },
            contentColor = if (active.isFinished) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            },
        )
        if (!active.isFinished) {
            val isLast = active.isOnLast
            SubtleOverlayTextButton(
                label = if (isLast) "完成" else "下一节拍",
                leadingIcon = if (isLast) HugeIcons.Tick01 else HugeIcons.ArrowRight01,
                onClick = onAdvance,
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f),
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}
