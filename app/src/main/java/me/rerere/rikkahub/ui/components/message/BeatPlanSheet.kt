package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.BookBookmark02
import me.rerere.hugeicons.stroke.BubbleChatSpark01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Circle
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.DragDropVertical
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.ListTodo
import me.rerere.hugeicons.stroke.PlayCircle
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.data.model.Beat
import me.rerere.rikkahub.data.model.BeatPlan
import me.rerere.rikkahub.data.model.BeatStatus
import me.rerere.rikkahub.data.model.INTENSITY_NORMAL
import me.rerere.rikkahub.data.model.INTENSITY_PUSH
import me.rerere.rikkahub.data.model.INTENSITY_SEED
import me.rerere.rikkahub.data.model.StoryOutline
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.components.ui.longPressReorder
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * 节拍列表弹层（参考大纲列表结构）：
 * - 顶部：故事大纲入口条；
 * - 中间：空列表空状态 / 进度与推进强度卡 + 可长按拖动调序的节拍卡片列表（点卡片展开设为当前/编辑/删除）；
 * - 新增或编辑节拍统一拆成「标题 / 目标」两个输入框（仅目标注入正文，不再写入写作指导），点击左下角「新增节拍」即可添加；
 * - 底部固定栏：左下角「新增节拍」+「剧情参谋」（采用新节拍会直接覆盖现有列表，故无需清空列表按钮）+ 右侧「关闭」。
 */
@Composable
fun BeatPlanSheet(
    plan: BeatPlan,
    outline: StoryOutline = StoryOutline(),
    onDismiss: () -> Unit,
    onJump: (Int) -> Unit,
    onMoveBeat: (Int, Int) -> Unit,
    onAddBeat: (String, String) -> Unit,
    onUpdateBeat: (Int, String, String) -> Unit,
    onRemoveBeat: (Int) -> Unit,
    onIntensity: (String) -> Unit,
    onOpenAdvisor: () -> Unit,
    onOpenOutline: () -> Unit = {},
) {
    var expandedId by remember { mutableStateOf<String?>(null) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editGoal by remember { mutableStateOf("") }

    var addingNew by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newGoal by remember { mutableStateOf("") }

    val active = plan.takeIf { it.isActive }
    val lazyListState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
        onMoveBeat(from.index, to.index)
    }

    // 返回手势只收弹层，不退应用（SheetOverlay 里也有一层）
    androidx.activity.compose.BackHandler(enabled = true) { onDismiss() }

    SheetOverlay(onDismiss = onDismiss, fullScreen = true) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OracleSheetHeader(
                icon = HugeIcons.ListTodo,
                title = "节拍列表",
                subtitle = if (active == null) {
                    "把一段情节拆成有序的几个节拍，按节奏推进"
                } else if (active.isFinished) {
                    "${active.progressLabel} · 全部演完，注入已停止"
                } else {
                    "${active.progressLabel} · 仅当前节拍注入主聊天"
                },
                onDismiss = onDismiss,
            )

            // 故事大纲入口条（节拍列表的上一层）
            if (!addingNew) {
                Surface(
                    onClick = onOpenOutline,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        0.5.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = HugeIcons.BookBookmark02,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                text = if (outline.current != null) {
                                    "故事大纲 · ${outline.progressLabel}"
                                } else {
                                    "故事大纲"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = outline.current?.title?.ifBlank { "未命名情节" }
                                    ?: outline.coreHook.takeIf { it.isNotBlank() }
                                    ?: "管理核心梗与情节列表，供剧情参谋拆节拍",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = HugeIcons.ArrowRight01,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ── 中间区 ──
            if (addingNew) {
                // 新增节拍时给表单独立滚动区，避免键盘弹出把保存/取消顶出屏幕
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BeatEditorCard(
                        header = "新增节拍",
                        title = newTitle,
                        goal = newGoal,
                        onTitleChange = { newTitle = it },
                        onGoalChange = { newGoal = it },
                        onCancel = {
                            addingNew = false
                            newTitle = ""; newGoal = ""
                        },
                        onSave = {
                            onAddBeat(newTitle, newGoal)
                            addingNew = false
                            newTitle = ""; newGoal = ""
                        },
                    )
                }
            } else if (active == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    OracleEmptyState(
                        icon = HugeIcons.ListTodo,
                        title = "还没有节拍",
                        description = "点左下角「新增节拍」逐条填写，或点「剧情参谋」让它帮你拆出一整套节拍。",
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val doneCount = active.beats.indices.count {
                        val s = active.statusOf(it)
                        s == BeatStatus.DONE || s == BeatStatus.SKIPPED
                    }
                    val progress = if (active.beats.isEmpty()) 0f
                    else doneCount.toFloat() / active.beats.size.toFloat()

                    // 顶部进度与推进强度卡片
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(
                            0.5.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (active.outlinePlotTitle.isNotBlank()) {
                                Text(
                                    text = "所属情节：${active.outlinePlotTitle}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (active.isFinished) {
                                        "全部节拍已演完"
                                    } else {
                                        active.current?.title.orEmpty().ifBlank { active.progressLabel }
                                    },
                                    style = MaterialTheme.typography.titleSmallEmphasized,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ) {
                                    Text(
                                        text = active.progressLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(CircleShape),
                            )
                            // 强度三档：seed 只铺垫 / normal 自然推进 / push 尽快引爆
                            val intensityOptions = listOf(
                                INTENSITY_SEED to "只铺垫",
                                INTENSITY_NORMAL to "自然推进",
                                INTENSITY_PUSH to "尽快引爆",
                            )
                            val selectedIntensity = intensityOptions.firstOrNull { it.first == active.intensity }
                                ?: intensityOptions[1]
                            ConnectedChoiceButtons(
                                options = intensityOptions,
                                selected = selectedIntensity,
                                onSelect = { onIntensity(it.first) },
                                minHeight = 36.dp,
                            ) { option, selected ->
                                ConnectedChoiceLabel(
                                    text = option.second,
                                    selected = selected,
                                )
                            }
                        }
                    }

                    if (active.beats.size > 1) {
                        Text(
                            text = "长按节拍卡片可上下拖动调序 · 点卡片可设为当前节拍或编辑",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }

                    LazyColumn(
                        state = lazyListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 4.dp),
                    ) {
                        itemsIndexed(
                            items = active.beats,
                            key = { _, beat -> beat.id },
                        ) { index, beat ->
                            val status = active.statusOf(index)
                            val isEditingThis = editingId == beat.id
                            val isExpanded = expandedId == beat.id

                            ReorderableItem(
                                state = reorderableState,
                                key = beat.id,
                            ) { isDragging ->
                                val dragModifier = longPressReorder(
                                    isDragging = isDragging,
                                    enabled = editingId == null && !addingNew,
                                )
                                if (isEditingThis) {
                                    BeatEditorCard(
                                        header = "编辑第 ${index + 1} 节拍",
                                        title = editTitle,
                                        goal = editGoal,
                                        onTitleChange = { editTitle = it },
                                        onGoalChange = { editGoal = it },
                                        onCancel = { editingId = null },
                                        onSave = {
                                            onUpdateBeat(index, editTitle, editGoal)
                                            editingId = null
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    BeatItemCard(
                                        index = index,
                                        beat = beat,
                                        status = status,
                                        expanded = isExpanded,
                                        isDragging = isDragging,
                                        onToggleExpand = {
                                            expandedId = if (isExpanded) null else beat.id
                                        },
                                        onSetCurrent = {
                                            onJump(index)
                                            expandedId = null
                                        },
                                        onStartEdit = {
                                            val (t, g) = beat.editableFields()
                                            editingId = beat.id
                                            editTitle = t
                                            editGoal = g
                                        },
                                        onDelete = {
                                            if (expandedId == beat.id) expandedId = null
                                            onRemoveBeat(index)
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(dragModifier),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // ── 底部：固定 ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = {
                        editingId = null
                        addingNew = !addingNew
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = HugeIcons.Add01,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("新增节拍")
                }
                FilledTonalButton(
                    onClick = onOpenAdvisor,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = HugeIcons.BubbleChatSpark01,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("剧情参谋")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    }
}

@Composable
private fun BeatItemCard(
    index: Int,
    beat: Beat,
    status: BeatStatus,
    expanded: Boolean,
    isDragging: Boolean,
    onToggleExpand: () -> Unit,
    onSetCurrent: () -> Unit,
    onStartEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCurrent = status == BeatStatus.CURRENT
    Surface(
        onClick = onToggleExpand,
        color = when {
            isDragging -> MaterialTheme.colorScheme.surfaceContainerHigh
            isCurrent -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
            else -> MaterialTheme.colorScheme.surfaceContainer
        },
        shape = RoundedCornerShape(16.dp),
        tonalElevation = if (isDragging) 4.dp else 0.dp,
        border = BorderStroke(
            width = if (isCurrent || isDragging) 1.dp else 0.5.dp,
            color = when {
                isDragging -> MaterialTheme.colorScheme.primary
                isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            },
        ),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BeatStatusBadge(status = status)
                Text(
                    text = "${index + 1}. ${beat.title.ifBlank { beat.goal.take(12).ifBlank { "未命名节拍" } }}",
                    style = if (isCurrent) {
                        MaterialTheme.typography.titleSmallEmphasized
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = CircleShape,
                    color = when (status) {
                        BeatStatus.CURRENT -> MaterialTheme.colorScheme.primary
                        BeatStatus.DONE -> MaterialTheme.colorScheme.secondaryContainer
                        BeatStatus.SKIPPED, BeatStatus.PENDING -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = when (status) {
                        BeatStatus.CURRENT -> MaterialTheme.colorScheme.onPrimary
                        BeatStatus.DONE -> MaterialTheme.colorScheme.onSecondaryContainer
                        BeatStatus.SKIPPED, BeatStatus.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ) {
                    Text(
                        text = when (status) {
                            BeatStatus.CURRENT -> "进行中"
                            BeatStatus.DONE -> "已完成"
                            BeatStatus.SKIPPED -> "已跳过"
                            BeatStatus.PENDING -> "待演"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Icon(
                    imageVector = HugeIcons.DragDropVertical,
                    contentDescription = "长按拖动排序",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                )
            }

            val bodyColor = if (isCurrent) {
                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            val goalText = beat.baseInjection()
            if (goalText.isNotBlank()) {
                Text(
                    text = "目标：$goalText",
                    style = MaterialTheme.typography.bodySmall,
                    color = bodyColor,
                    maxLines = if (expanded || isCurrent) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isCurrent) {
                        AdvisorActionButton(
                            text = "设为当前节拍",
                            icon = HugeIcons.PlayCircle,
                            emphasized = true,
                            onClick = onSetCurrent,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(
                        onClick = onStartEdit,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = HugeIcons.Edit01,
                            contentDescription = "编辑",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = HugeIcons.Delete01,
                            contentDescription = "删除",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BeatEditorCard(
    header: String,
    title: String,
    goal: String,
    onTitleChange: (String) -> Unit,
    onGoalChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = header,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            OutlinedTextField(
                value = title,
                onValueChange = onTitleChange,
                label = { Text("标题") },
                placeholder = { Text("4~10 字短标题，例如：廊下试探") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .imeBringIntoView(),
            )
            OutlinedTextField(
                value = goal,
                onValueChange = onGoalChange,
                label = { Text("目标") },
                placeholder = { Text("一句话写明本节拍要达成的具体结果（注入正文作引导目标）") },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .imeBringIntoView(),
                minLines = 2,
                maxLines = 6,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onCancel) { Text("取消") }
                Spacer(Modifier.width(6.dp))
                FilledTonalButton(
                    onClick = onSave,
                    enabled = title.isNotBlank() || goal.isNotBlank(),
                ) { Text("保存") }
            }
        }
    }
}

@Composable
private fun BeatStatusBadge(status: BeatStatus) {
    val (icon, bg, fg) = when (status) {
        BeatStatus.DONE -> Triple(
            HugeIcons.Tick01,
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        BeatStatus.CURRENT -> Triple(
            HugeIcons.PlayCircle,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.onPrimary,
        )
        BeatStatus.SKIPPED -> Triple(
            HugeIcons.Cancel01,
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BeatStatus.PENDING -> Triple(
            HugeIcons.Circle,
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Surface(
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        modifier = Modifier.size(26.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = statusMark(status),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * 状态记号。
 *
 * 只用常见字符：早前跳过用了 `⤫`（U+292B），部分设备字体缺字形会显示成叉，
 * 看着像「整排都被打叉了」；编辑按钮同理，`✏️` 在部分机型是豆腐块。
 */
internal fun statusMark(status: BeatStatus): String = when (status) {
    BeatStatus.DONE -> "✓"
    BeatStatus.CURRENT -> "▶"
    BeatStatus.SKIPPED -> "×"
    BeatStatus.PENDING -> "○"
}
