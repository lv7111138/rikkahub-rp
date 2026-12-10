package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.BookBookmark02
import me.rerere.hugeicons.stroke.BubbleChatSpark01
import me.rerere.hugeicons.stroke.Circle
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.DragDropVertical
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.PlayCircle
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.data.ai.prompts.OutlineAdvisorPrompt
import me.rerere.rikkahub.data.ai.prompts.OutlinePatchApplier
import me.rerere.rikkahub.data.ai.prompts.forOutlineAdvisorDisplay
import me.rerere.rikkahub.data.model.OutlinePlot
import me.rerere.rikkahub.data.model.OutlinePlotStatus
import me.rerere.rikkahub.data.model.StoryOutline
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.components.ui.longPressReorder
import me.rerere.rikkahub.ui.pages.chat.oracle.OracleVM
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private enum class OutlineTab(val label: String, val icon: ImageVector) {
    OUTLINE("大纲", HugeIcons.BookBookmark02),
    ADVISOR("大纲参谋", HugeIcons.BubbleChatSpark01),
}

/**
 * 故事大纲弹层（本项目自定义功能）：双页签「大纲 | 大纲参谋」。
 *
 * - 大纲页：顶部手写「核心梗」卡片 + 可长按拖动排序的情节列表（每条仅含标题 / 矛盾 / 目标），
 *   进行中情节前面的自动算已完成；大纲永不注入主聊天正文。
 * - 大纲参谋页：多轮对话室，结合主聊天最新剧情分阶段生成或滚动微调未写情节，
 *   支持变更预览与一键「应用到大纲」。
 */
@Composable
fun OutlineSheet(
    vm: OracleVM,
    onDismiss: () -> Unit,
    onOpenBeatAdvisor: () -> Unit,
    onOpenAssistantPrompt: () -> Unit = {},
) {
    var tab by remember { mutableStateOf(OutlineTab.OUTLINE) }
    val outline by vm.outline.collectAsStateWithLifecycle()
    val advisorState by vm.outlineAdvisor.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val currentAssistant by vm.currentAssistant.collectAsStateWithLifecycle()
    val digestMissing by vm.digestMissing.collectAsStateWithLifecycle()
    val outlineCustomPrompt = currentAssistant?.outlineAdvisorCustomPrompt.orEmpty()
    var showCustomPromptSheet by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }

    LaunchedEffect(Unit) {
        vm.loadOutline()
        vm.loadOutlineAdvisorHistory()
    }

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
                icon = HugeIcons.BookBookmark02,
                title = "故事大纲",
                subtitle = when {
                    tab == OutlineTab.ADVISOR -> "规划与调整未写情节"
                    outline.items.isEmpty() -> "先填核心梗，再规划本阶段的情节列表"
                    else -> "${outline.progressLabel} · 进行中之前的均为已完成"
                },
                trailing = if (tab == OutlineTab.ADVISOR) {
                    {
                        AdvisorPromptTriggerChip(
                            configured = outlineCustomPrompt.isNotBlank(),
                            onClick = { showCustomPromptSheet = true },
                        )
                        AdvanceModelPickerChip(
                            settings = settings,
                            onSelect = vm::setAdvanceModel,
                        )
                    }
                } else {
                    null
                },
                onDismiss = onDismiss,
            )

            ConnectedChoiceButtons(
                options = OutlineTab.entries,
                selected = tab,
                onSelect = { tab = it },
                minHeight = 38.dp,
            ) { option, selected ->
                ConnectedChoiceLabel(
                    text = option.label,
                    selected = selected,
                    icon = option.icon,
                )
            }

            AnimatedVisibility(
                visible = digestMissing && !imeVisible,
                enter = expandVertically(tween(150)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(120)) + fadeOut(tween(100)),
            ) {
                DigestMissingBanner(onOpenAssistantPrompt = onOpenAssistantPrompt)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when (tab) {
                    OutlineTab.OUTLINE -> OutlineListSection(
                        outline = outline,
                        onSaveCoreHook = vm::updateCoreHook,
                        onSelectCurrent = vm::selectOutlinePlot,
                        onMovePlot = vm::moveOutlinePlot,
                        onAddPlot = vm::addOutlinePlot,
                        onUpdatePlot = vm::updateOutlinePlot,
                        onRemovePlot = vm::removeOutlinePlot,
                        onGoToOutlineAdvisor = { tab = OutlineTab.ADVISOR },
                        onGoToBeatAdvisor = { plotIndex ->
                            vm.selectOutlinePlot(plotIndex)
                            vm.toggleAdvisorOutlineLink(true)
                            onOpenBeatAdvisor()
                        },
                        onDismiss = onDismiss,
                    )

                    OutlineTab.ADVISOR -> {
                        val proposal = remember(advisorState.lastReply?.text) {
                            OutlineAdvisorPrompt.extractProposal(advisorState.lastReply?.text.orEmpty())
                        }
                        val preview = remember(outline, proposal) {
                            proposal?.let { OutlinePatchApplier.preview(outline, it) }
                        }

                        AdvisorChat(
                            state = advisorState,
                            placeholder = if (outline.items.isEmpty()) {
                                "和大纲参谋聊聊：说说接下来想写多久、往哪走，让它循序渐进设计具体情节"
                            } else {
                                "根据最新剧情微调未写情节，或让参谋顺势续写下一段情节"
                            },
                            runningLabel = "大纲参谋在想…",
                            emptyTitle = "大纲参谋",
                            emptyIcon = HugeIcons.BookBookmark02,
                            assistantLabel = "大纲参谋",
                            displayFormatter = { text, md -> text.forOutlineAdvisorDisplay(md) },
                            onSend = vm::sendOutlineAdvisor,
                            onRegenerateAt = vm::regenerateOutlineAdvisorAt,
                            onEditMessage = vm::editOutlineAdvisorMessage,
                            onSelectVersion = vm::selectOutlineAdvisorVersion,
                            onDeleteMessage = vm::deleteOutlineAdvisorMessage,
                            onStop = vm::stopOutlineAdvisor,
                            onDismissError = vm::dismissOutlineAdvisorError,
                            aboveInput = {
                                if (preview != null && !advisorState.running) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(
                                            0.5.dp,
                                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f),
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = HugeIcons.Sparkles,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                Text(
                                                    text = preview.headline,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                )
                                                Text(
                                                    text = preview.detail,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            actions = {
                                AdvisorActionButton(
                                    text = "清空讨论",
                                    icon = HugeIcons.Delete01,
                                    enabled = !advisorState.running && advisorState.messages.isNotEmpty(),
                                    onClick = { vm.clearOutlineAdvisor() },
                                )
                                AdvisorActionButton(
                                    text = "应用到大纲",
                                    icon = HugeIcons.Tick01,
                                    enabled = !advisorState.running && proposal != null,
                                    emphasized = !advisorState.running && proposal != null,
                                    onClick = {
                                        if (vm.applyOutlineProposalFromAdvisor()) {
                                            tab = OutlineTab.OUTLINE
                                        }
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    if (showCustomPromptSheet) {
        AdvisorCustomPromptSheet(
            title = "大纲参谋 · 自定义提示词",
            placeholder = "例如：整体偏轻松日常与修罗场，多设计贴近生活的误会与反转；不要虐主；每个阶段节奏可以紧凑一点……（留空则完全使用内置默认规则）",
            value = outlineCustomPrompt,
            assistantName = currentAssistant?.name.orEmpty(),
            onSave = vm::updateOutlineAdvisorCustomPrompt,
            onDismiss = { showCustomPromptSheet = false },
        )
    }
}

@Composable
private fun OutlineListSection(
    outline: StoryOutline,
    onSaveCoreHook: (String) -> Unit,
    onSelectCurrent: (Int) -> Unit,
    onMovePlot: (Int, Int) -> Unit,
    onAddPlot: (String, String, String) -> Unit,
    onUpdatePlot: (Int, String, String, String) -> Unit,
    onRemovePlot: (Int) -> Unit,
    onGoToOutlineAdvisor: () -> Unit,
    onGoToBeatAdvisor: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var editingHook by remember { mutableStateOf(false) }
    var hookDraft by remember(outline.coreHook, editingHook) { mutableStateOf(outline.coreHook) }

    var expandedId by remember { mutableStateOf<String?>(null) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editConflict by remember { mutableStateOf("") }
    var editGoal by remember { mutableStateOf("") }

    var addingNew by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newConflict by remember { mutableStateOf("") }
    var newGoal by remember { mutableStateOf("") }

    val lazyListState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
        onMovePlot(from.index, to.index)
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (editingHook) {
            // 编辑核心梗时允许滚动：防止键盘弹起后多行文本框把「保存 / 取消」顶出屏幕
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CoreHookCard(
                    coreHook = outline.coreHook,
                    editing = true,
                    draft = hookDraft,
                    onDraftChange = { hookDraft = it },
                    onStartEdit = {},
                    onCancelEdit = { editingHook = false },
                    onSaveEdit = {
                        onSaveCoreHook(hookDraft)
                        editingHook = false
                    },
                )
            }
        } else if (addingNew) {
            // 新增情节时给表单独立滚动区，避免与下方列表争抢键盘上方空间
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PlotEditorCard(
                    header = "新增情节",
                    title = newTitle,
                    conflict = newConflict,
                    goal = newGoal,
                    onTitleChange = { newTitle = it },
                    onConflictChange = { newConflict = it },
                    onGoalChange = { newGoal = it },
                    onCancel = {
                        addingNew = false
                        newTitle = ""; newConflict = ""; newGoal = ""
                    },
                    onSave = {
                        onAddPlot(newTitle, newConflict, newGoal)
                        addingNew = false
                        newTitle = ""; newConflict = ""; newGoal = ""
                    },
                )
            }
        } else {
            // 1. 顶部：核心梗卡片（作者手动填写与维护）
            CoreHookCard(
                coreHook = outline.coreHook,
                editing = false,
                draft = hookDraft,
                onDraftChange = { hookDraft = it },
                onStartEdit = {
                    hookDraft = outline.coreHook
                    editingHook = true
                },
                onCancelEdit = { editingHook = false },
                onSaveEdit = {
                    onSaveCoreHook(hookDraft)
                    editingHook = false
                },
            )

            // 2. 情节列表（长按拖动排序）
            if (outline.items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    OracleEmptyState(
                        icon = HugeIcons.BookBookmark02,
                        title = "还没有大纲情节",
                        description = "先写下核心梗，再手动新增情节，或去「大纲参谋」让它帮你规划本阶段 3~6 个情节。",
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            } else {
                if (outline.items.size > 1) {
                    Text(
                        text = "长按情节卡片可上下拖动调序 · 点卡片可设为进行中或去拆节拍",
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
                        items = outline.items,
                        key = { _, item -> item.id },
                    ) { index, plot ->
                        val status = outline.statusOf(index)
                        val isEditingThis = editingId == plot.id
                        val isExpanded = expandedId == plot.id

                        ReorderableItem(
                            state = reorderableState,
                            key = plot.id,
                        ) { isDragging ->
                            val dragModifier = longPressReorder(
                                isDragging = isDragging,
                                enabled = editingId == null && !addingNew,
                            )
                            if (isEditingThis) {
                                PlotEditorCard(
                                    header = "编辑第 ${index + 1} 情节",
                                    title = editTitle,
                                    conflict = editConflict,
                                    goal = editGoal,
                                    onTitleChange = { editTitle = it },
                                    onConflictChange = { editConflict = it },
                                    onGoalChange = { editGoal = it },
                                    onCancel = { editingId = null },
                                    onSave = {
                                        onUpdatePlot(index, editTitle, editConflict, editGoal)
                                        editingId = null
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                OutlinePlotCard(
                                    index = index,
                                    plot = plot,
                                    status = status,
                                    expanded = isExpanded,
                                    isDragging = isDragging,
                                    onToggleExpand = {
                                        expandedId = if (isExpanded) null else plot.id
                                    },
                                    onSetCurrent = {
                                        onSelectCurrent(index)
                                        expandedId = null
                                    },
                                    onGoToBeatAdvisor = { onGoToBeatAdvisor(index) },
                                    onStartEdit = {
                                        editingId = plot.id
                                        editTitle = plot.title
                                        editConflict = plot.conflict
                                        editGoal = plot.goal
                                    },
                                    onDelete = {
                                        if (expandedId == plot.id) expandedId = null
                                        onRemovePlot(index)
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

        // 4. 底部固定栏（无「全部完成」按钮）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(
                onClick = { addingNew = !addingNew },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = HugeIcons.Add01,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text("新增情节")
            }
            if (outline.items.isEmpty()) {
                FilledTonalButton(
                    onClick = onGoToOutlineAdvisor,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = HugeIcons.BubbleChatSpark01,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("让参谋规划")
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    }
}

@Composable
private fun CoreHookCard(
    coreHook: String,
    editing: Boolean,
    draft: String,
    onDraftChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onSaveEdit: () -> Unit,
) {
    Surface(
        onClick = { if (!editing) onStartEdit() },
        enabled = !editing,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(
            width = if (editing) 1.dp else 0.5.dp,
            color = if (editing) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = HugeIcons.Sparkles,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        text = "核心梗",
                        style = MaterialTheme.typography.titleSmallEmphasized,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                if (!editing) {
                    Icon(
                        imageVector = HugeIcons.Edit01,
                        contentDescription = "编辑核心梗",
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
                    )
                }
            }

            if (editing) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    placeholder = {
                        Text("写下这个故事的核心卖点、金手指、核心关系或主线方向…")
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 260.dp)
                        .imeBringIntoView(),
                    minLines = 3,
                    maxLines = 10,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onCancelEdit) { Text("取消") }
                    Spacer(Modifier.width(6.dp))
                    FilledTonalButton(onClick = onSaveEdit) { Text("保存") }
                }
            } else {
                Text(
                    text = coreHook.ifBlank { "点击手动填写核心梗（指导每个情节的设计方向，大纲参谋只读不改）" },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (coreHook.isBlank()) {
                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OutlinePlotCard(
    index: Int,
    plot: OutlinePlot,
    status: OutlinePlotStatus,
    expanded: Boolean,
    isDragging: Boolean,
    onToggleExpand: () -> Unit,
    onSetCurrent: () -> Unit,
    onGoToBeatAdvisor: () -> Unit,
    onStartEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isActive = status == OutlinePlotStatus.ACTIVE
    val isDone = status == OutlinePlotStatus.DONE

    val containerColor = when {
        isDragging -> MaterialTheme.colorScheme.surfaceContainerHighest
        isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f)
        isDone -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val borderColor = when {
        isDragging -> MaterialTheme.colorScheme.primary
        isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)
    }

    Surface(
        onClick = onToggleExpand,
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(width = if (isActive || isDragging) 1.dp else 0.5.dp, color = borderColor),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlineStatusBadge(status = status)
                Text(
                    text = "${index + 1}. ${plot.title.ifBlank { "未命名情节" }}",
                    style = if (isActive) {
                        MaterialTheme.typography.titleSmallEmphasized
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                    color = when {
                        isActive -> MaterialTheme.colorScheme.onPrimaryContainer
                        isDone -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = CircleShape,
                    color = when (status) {
                        OutlinePlotStatus.ACTIVE -> MaterialTheme.colorScheme.primary
                        OutlinePlotStatus.DONE -> MaterialTheme.colorScheme.secondaryContainer
                        OutlinePlotStatus.PLANNED -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = when (status) {
                        OutlinePlotStatus.ACTIVE -> MaterialTheme.colorScheme.onPrimary
                        OutlinePlotStatus.DONE -> MaterialTheme.colorScheme.onSecondaryContainer
                        OutlinePlotStatus.PLANNED -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ) {
                    Text(
                        text = when (status) {
                            OutlinePlotStatus.ACTIVE -> "进行中"
                            OutlinePlotStatus.DONE -> "已完成"
                            OutlinePlotStatus.PLANNED -> "未写"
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

            if (plot.goal.isNotBlank()) {
                Text(
                    text = "目标：${plot.goal}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (plot.conflict.isNotBlank()) {
                Text(
                    text = "矛盾：${plot.conflict}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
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
                    if (!isActive) {
                        AdvisorActionButton(
                            text = "设为进行中",
                            icon = HugeIcons.PlayCircle,
                            emphasized = true,
                            onClick = onSetCurrent,
                        )
                    }
                    AdvisorActionButton(
                        text = "去拆节拍",
                        icon = HugeIcons.BubbleChatSpark01,
                        emphasized = isActive,
                        onClick = onGoToBeatAdvisor,
                    )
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
private fun OutlineStatusBadge(status: OutlinePlotStatus) {
    val (icon, bg, fg) = when (status) {
        OutlinePlotStatus.DONE -> Triple(
            HugeIcons.Tick01,
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        OutlinePlotStatus.ACTIVE -> Triple(
            HugeIcons.PlayCircle,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.onPrimary,
        )
        OutlinePlotStatus.PLANNED -> Triple(
            HugeIcons.Circle,
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Surface(
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        modifier = Modifier.size(24.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun PlotEditorCard(
    header: String,
    title: String,
    conflict: String,
    goal: String,
    onTitleChange: (String) -> Unit,
    onConflictChange: (String) -> Unit,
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
                placeholder = { Text("推动本情节往前走的动机，以及想达成的阶段结果或收获") },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .imeBringIntoView(),
                minLines = 2,
                maxLines = 8,
            )
            OutlinedTextField(
                value = conflict,
                onValueChange = onConflictChange,
                label = { Text("矛盾") },
                placeholder = { Text("横在目标面前的阻力、对立或戏剧张力") },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .imeBringIntoView(),
                minLines = 2,
                maxLines = 8,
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
                    enabled = title.isNotBlank() || conflict.isNotBlank() || goal.isNotBlank(),
                ) { Text("保存") }
            }
        }
    }
}
