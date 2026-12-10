package me.rerere.rikkahub.ui.components.message

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AlertCircle
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.ArrowUp02
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.CopyCheck
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Fullscreen
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.data.ai.prompts.forAdvisorDisplay
import me.rerere.rikkahub.data.model.AdvisorMessage
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.richtext.SelectableContent
import me.rerere.rikkahub.ui.pages.chat.oracle.AdvisorHistoryState
import me.rerere.rikkahub.ui.theme.ProvideTextFieldFocusScrollFix
import me.rerere.ui.components.RikkaConfirmDialog

private fun defaultAdvisorDisplayFormatter(text: String, markdown: Boolean): String =
    text.forAdvisorDisplay(markdown)

/** 非 Compose 状态的滚动锚点：更新吸底标记不触发任何重组。 */
private class AdvisorScrollAnchor(
    var stickToBottom: Boolean = true,
    var programmaticScroll: Boolean = false,
)

/** 配合 `verticalScroll(..., reverseScrolling = true)`：`value == 0` 即精确贴底。 */
private fun isScrollNearBottom(scrollState: ScrollState): Boolean =
    scrollState.value <= 64

/**
 * 剧情参谋 / 大纲参谋 / 剧情小助手共用的多轮聊天室（本项目自定义组件）。
 *
 * 交互对齐 RikkaHub 主聊天页：
 * - 气泡下方直接提供复制 / 重新生成 / 编辑 / 删除操作（助手回复还带 `< 1/2 >` 分支切换）；
 * - 轻点用户气泡可直接进入底部编辑栏，支持「保存」、「保存并重发」以及全屏编辑；
 * - 发送失败或手动中止时保留用户消息不丢失，支持错误条一键重试或直接点气泡下方重新生成；
 * - 生成中发送按钮切换为红色停止按钮，随时可中止请求；
 * - 滚动容器采用连续坐标的 `Column(verticalScroll)`，所有历史消息一次排布完成，
 *   彻底杜绝 `LazyColumn` 从底部向上微滑时因项高锚定与预取引发的抖动和回弹。
 */
@Composable
internal fun AdvisorChat(
    state: AdvisorHistoryState,
    placeholder: String,
    runningLabel: String,
    onSend: (String) -> Unit,
    onRegenerateAt: (Int) -> Unit,
    onEditMessage: (index: Int, newText: String, resend: Boolean) -> Unit,
    onSelectVersion: (index: Int, versionIndex: Int) -> Unit,
    onDeleteMessage: (Int) -> Unit,
    onStop: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
    emptyTitle: String = "开始对话",
    emptyIcon: ImageVector = HugeIcons.Sparkles,
    assistantLabel: String = "参谋",
    /** 助手回复按 Markdown 渲染；需要纯文本原样复制时可关闭。 */
    markdown: Boolean = true,
    /** 自定义助手回复的展示整理器（默认用于剧情参谋，大纲参谋可传专属整理器）。 */
    displayFormatter: (String, Boolean) -> String = ::defaultAdvisorDisplayFormatter,
    /** 输入区正上方的可选提示/预览条（例如大纲参谋的变更预览卡）。 */
    aboveInput: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
) {
    var input by remember { mutableStateOf("") }
    var savedDraft by remember { mutableStateOf("") }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var copiedIndex by remember { mutableStateOf<Int?>(null) }
    var isInputFocused by remember { mutableStateOf(false) }
    var isFullScreenEditor by remember { mutableStateOf(false) }

    var pendingRegenConfirm by remember { mutableStateOf<Int?>(null) }
    var pendingResendConfirm by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var pendingDeleteConfirm by remember { mutableStateOf<Int?>(null) }

    // 配合 verticalScroll(..., reverseScrolling = true)：value = 0 恒为精确底部。
    // 无论首帧冷启动异步加载、键盘弹出/收起，还是顶部大纲条随键盘显隐展开收缩，
    // 底部可见行都在同一测量布局帧内天然锁死在输入框上方，不会把底部几行挤出屏幕外。
    val scrollState = rememberScrollState(initial = 0)
    val scrollAnchor = remember { AdvisorScrollAnchor(stickToBottom = true) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }

    // 若编辑目标因清空或删除失效，自动退出编辑态
    LaunchedEffect(state.messages.size) {
        val idx = editingIndex
        if (idx != null && idx !in state.messages.indices) {
            editingIndex = null
            isFullScreenEditor = false
            input = savedDraft
            savedDraft = ""
        }
    }

    // 复制成功的勾选图标 2 秒后自动复原
    LaunchedEffect(copiedIndex) {
        if (copiedIndex != null) {
            delay(2_000)
            copiedIndex = null
        }
    }

    // 仅在滚动启停边界更新吸底状态，避免每帧滚动触发 snapshotFlow 与整页重组
    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.isScrollInProgress }.collect { scrolling ->
            if (!scrollAnchor.programmaticScroll) {
                scrollAnchor.stickToBottom = if (scrolling) {
                    false
                } else {
                    isScrollNearBottom(scrollState)
                }
            }
        }
    }

    // 用户向上翻阅旧消息（未吸底）期间，若底部有新内容到达导致总内容增高（且视口高度未变），
    // 同步补齐反向偏移量以锁住当前阅读位置；键盘与顶栏引起的视口伸缩不进入此分支，直接由 reverseScrolling 同帧保底。
    LaunchedEffect(scrollState) {
        var prevMax = scrollState.maxValue
        var prevViewport = scrollState.viewportSize
        snapshotFlow { scrollState.maxValue to scrollState.viewportSize }
            .collect { (currMax, currViewport) ->
                val contentDelta = (currMax + currViewport) - (prevMax + prevViewport)
                val sameViewport = prevViewport > 0 && currViewport == prevViewport
                val hadOverflow = prevMax > 0 && currMax > 0
                prevMax = currMax
                prevViewport = currViewport
                if (
                    sameViewport &&
                    hadOverflow &&
                    contentDelta > 0 &&
                    !scrollAnchor.stickToBottom &&
                    scrollState.value > 0 &&
                    !scrollState.isScrollInProgress
                ) {
                    val target = (scrollState.value + contentDelta).coerceIn(0, currMax)
                    if (target != scrollState.value) {
                        scrollAnchor.programmaticScroll = true
                        try {
                            scrollState.scrollTo(target)
                        } finally {
                            scrollAnchor.programmaticScroll = false
                        }
                    }
                }
            }
    }

    // 新消息/新回复到达时，若已标记吸底但当前停在底部上方，平滑滚回精确底部（value == 0 时已自动贴底）
    LaunchedEffect(
        state.messages.size,
        state.running,
        state.regeneratingIndex,
        state.lastReply?.text,
        state.error != null,
    ) {
        val hasContent = state.messages.isNotEmpty() || state.running
        if (!hasContent) return@LaunchedEffect
        if (scrollAnchor.stickToBottom && !scrollState.isScrollInProgress && scrollState.value > 0) {
            withFrameNanos { }
            if (scrollState.value > 0) {
                scrollAnchor.programmaticScroll = true
                try {
                    scrollState.animateScrollTo(0)
                } finally {
                    scrollAnchor.programmaticScroll = false
                }
            }
        }
    }

    fun beginEdit(index: Int) {
        if (state.running) return
        val target = state.messages.getOrNull(index) ?: return
        if (editingIndex == null) { savedDraft = input }
        editingIndex = index
        input = target.text
        scope.launch {
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
        }
    }

    fun cancelEdit() {
        editingIndex = null
        isFullScreenEditor = false
        input = savedDraft
        savedDraft = ""
    }

    fun commitEdit(resend: Boolean) {
        val idx = editingIndex ?: return
        val trimmed = input.trim()
        if (trimmed.isBlank()) return
        val target = state.messages.getOrNull(idx) ?: return
        if (resend && target.role == "user" && idx < state.messages.lastIndex) {
            pendingResendConfirm = idx to trimmed
            return
        }
        editingIndex = null
        isFullScreenEditor = false
        input = savedDraft
        savedDraft = ""
        if (resend) scrollAnchor.stickToBottom = true
        onEditMessage(idx, trimmed, resend)
    }

    val editingTarget = editingIndex?.let { state.messages.getOrNull(it) }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 消息列表区（连续 verticalScroll 坐标系 + 独立作用域的回到底部按钮）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState, reverseScrolling = true)
                    .padding(top = 4.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.messages.isEmpty() && !state.running) {
                    OracleEmptyState(
                        icon = emptyIcon,
                        title = emptyTitle,
                        description = placeholder,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                state.messages.forEachIndexed { index, entry ->
                    key("msg_${index}_${entry.role}") {
                        val isUser = entry.role == "user"
                        val isEditingThis = editingIndex == index
                        val isCopied = copiedIndex == index
                        val isFailedThis = state.error != null && state.failedIndex == index

                        if (isUser) {
                            UserAdvisorMessageItem(
                                message = entry,
                                isEditing = isEditingThis,
                                isFailed = isFailedThis,
                                isCopied = isCopied,
                                actionsEnabled = !state.running,
                                onCopy = {
                                    scope.launch {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("我的消息", entry.text)))
                                        copiedIndex = index
                                    }
                                },
                                onRegenerate = {
                                    if (index < state.messages.lastIndex) {
                                        pendingRegenConfirm = index
                                    } else {
                                        scrollAnchor.stickToBottom = true
                                        onRegenerateAt(index)
                                    }
                                },
                                onEdit = { beginEdit(index) },
                                onDelete = { pendingDeleteConfirm = index },
                            )
                        } else {
                            val displayed = remember(entry.text, markdown, displayFormatter) {
                                displayFormatter(entry.text, markdown)
                            }
                            val versions = entry.allVersions()
                            val activeVersion = entry.activeVersionIndex()
                            AssistantAdvisorMessageItem(
                                assistantLabel = assistantLabel,
                                assistantIcon = emptyIcon,
                                displayedText = displayed,
                                markdown = markdown,
                                versionCount = versions.size,
                                activeVersionIndex = activeVersion,
                                isRegenerating = state.running && state.regeneratingIndex == index,
                                isEditing = isEditingThis,
                                isFailed = isFailedThis,
                                isCopied = isCopied,
                                actionsEnabled = !state.running,
                                onCopy = {
                                    scope.launch {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(assistantLabel, displayed)))
                                        copiedIndex = index
                                    }
                                },
                                onRegenerate = {
                                    scrollAnchor.stickToBottom = true
                                    onRegenerateAt(index)
                                },
                                onEdit = { beginEdit(index) },
                                onDelete = { pendingDeleteConfirm = index },
                                onSelectVersion = { versionIdx -> onSelectVersion(index, versionIdx) },
                            )
                        }
                    }
                }

                // 新发消息 / 用户气泡重跑时，在列表底部直接显示 RikkaHub 风格加载指示器
                if (state.running && state.regeneratingIndex == null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ContainedLoadingIndicator(modifier = Modifier.size(28.dp))
                        Text(
                            text = runningLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 独立子组件：滚动时仅此 34dp 按钮响应，不触发 AdvisorChat 整页重组
            AdvisorScrollToBottomButton(
                scrollState = scrollState,
                hasMessages = state.messages.isNotEmpty(),
                onClick = {
                    scrollAnchor.stickToBottom = true
                    scope.launch {
                        scrollAnchor.programmaticScroll = true
                        try {
                            scrollState.animateScrollTo(0)
                        } finally {
                            scrollAnchor.programmaticScroll = false
                        }
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 6.dp, bottom = 6.dp),
            )
        }

        // 错误提示卡片：可展开查看完整错误、一键重试失败的消息、或手动关闭
        state.error?.let { errorText ->
            val retryTarget = state.failedIndex?.takeIf { it in state.messages.indices }
                ?: state.messages.lastIndex.takeIf { it >= 0 }
            AdvisorErrorBanner(
                errorText = errorText,
                canRetry = !state.running && retryTarget != null,
                onRetry = {
                    retryTarget?.let {
                        scrollAnchor.stickToBottom = true
                        onRegenerateAt(it)
                    }
                },
                onDismiss = onDismissError,
            )
        }

        aboveInput()

        // 底部统一输入卡片（对齐 RikkaHub ChatInput 风格：编辑状态条 + 输入框 + 全屏编辑 + 工具栏 + 发送/停止/保存圆钮）
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                width = if (editingTarget != null) 1.dp else 0.5.dp,
                color = if (editingTarget != null) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 编辑状态条
                AnimatedVisibility(visible = editingTarget != null) {
                    val isEditingUser = editingTarget?.role == "user"
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = HugeIcons.Edit01,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (isEditingUser) "正在编辑我的消息" else "正在编辑${assistantLabel}回复",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isEditingUser) {
                                Surface(
                                    onClick = { commitEdit(resend = true) },
                                    enabled = input.isNotBlank() && !state.running,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ) {
                                    Text(
                                        text = "保存并重发",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            ChatMessageActionButton(
                                icon = HugeIcons.Cancel01,
                                contentDescription = "取消编辑",
                                onClick = { cancelEdit() },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            text = if (editingTarget != null) "修改消息内容…" else placeholder,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingIcon = if (isInputFocused || editingTarget != null) {
                        {
                            IconButton(
                                onClick = { isFullScreenEditor = true },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    imageVector = HugeIcons.Fullscreen,
                                    contentDescription = "全屏编辑",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else null,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        disabledBorderColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { isInputFocused = it.isFocused }
                        .heightIn(min = 42.dp, max = 148.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    minLines = 1,
                    maxLines = 6,
                    // 保持输入框始终可编辑：避免发送切换 enabled 导致 TextInputSession 销毁收起软键盘
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        actions()
                    }

                    when {
                        editingTarget != null -> {
                            FilledIconButton(
                                onClick = { commitEdit(resend = false) },
                                enabled = input.isNotBlank() && !state.running,
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    imageVector = HugeIcons.Tick01,
                                    contentDescription = "保存修改",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        state.running -> {
                            FilledIconButton(
                                onClick = onStop,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                ),
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    imageVector = HugeIcons.Cancel01,
                                    contentDescription = "停止生成",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        else -> {
                            FilledIconButton(
                                onClick = {
                                    val text = input
                                    if (text.isBlank()) return@FilledIconButton
                                    input = ""
                                    scrollAnchor.stickToBottom = true
                                    onSend(text)
                                },
                                enabled = input.isNotBlank(),
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    imageVector = HugeIcons.ArrowUp02,
                                    contentDescription = "发送",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 全屏编辑弹层（对齐主聊天页 ChatInput FullScreenEditor）
    if (isFullScreenEditor) {
        val isEditing = editingTarget != null
        val isEditingUser = editingTarget?.role == "user"
        AdvisorFullScreenEditor(
            title = when {
                isEditingUser -> "编辑我的消息"
                isEditing -> "编辑${assistantLabel}回复"
                else -> "全屏输入"
            },
            text = input,
            onTextChange = { input = it },
            placeholder = if (isEditing) "修改消息内容…" else placeholder,
            isEditing = isEditing,
            isEditingUser = isEditingUser,
            canSave = input.isNotBlank() && !state.running,
            onSave = {
                isFullScreenEditor = false
                commitEdit(resend = false)
            },
            onSaveAndResend = {
                isFullScreenEditor = false
                commitEdit(resend = true)
            },
            onCollapse = { isFullScreenEditor = false },
        )
    }

    // 重新生成某条历史用户消息的截断确认
    val regenConfirmIdx = pendingRegenConfirm
    val regenDropCount = if (regenConfirmIdx != null) {
        (state.messages.lastIndex - regenConfirmIdx).coerceAtLeast(0)
    } else 0
    RikkaConfirmDialog(
        show = regenConfirmIdx != null,
        title = "从此处重新生成",
        confirmText = "重新生成",
        dismissText = "取消",
        onConfirm = {
            val idx = pendingRegenConfirm
            pendingRegenConfirm = null
            if (idx != null) {
                scrollAnchor.stickToBottom = true
                onRegenerateAt(idx)
            }
        },
        onDismiss = { pendingRegenConfirm = null },
    ) {
        Text("会清除这条消息之后的 $regenDropCount 条记录，并重新请求回复。")
    }

    // 编辑历史用户消息后「保存并重发」的截断确认
    val resendConfirm = pendingResendConfirm
    val resendDropCount = if (resendConfirm != null) {
        (state.messages.lastIndex - resendConfirm.first).coerceAtLeast(0)
    } else 0
    RikkaConfirmDialog(
        show = resendConfirm != null,
        title = "保存并重新发送",
        confirmText = "确定重发",
        dismissText = "取消",
        onConfirm = {
            val target = pendingResendConfirm
            pendingResendConfirm = null
            if (target != null) {
                editingIndex = null
                isFullScreenEditor = false
                input = savedDraft
                savedDraft = ""
                scrollAnchor.stickToBottom = true
                onEditMessage(target.first, target.second, true)
            }
        },
        onDismiss = { pendingResendConfirm = null },
    ) {
        Text("保存修改后，会清除这条消息之后的 $resendDropCount 条记录并重新请求回复。")
    }

    // 删除单条消息确认
    RikkaConfirmDialog(
        show = pendingDeleteConfirm != null,
        title = "删除这条消息",
        confirmText = "删除",
        dismissText = "取消",
        onConfirm = {
            val idx = pendingDeleteConfirm
            pendingDeleteConfirm = null
            if (idx != null) {
                if (editingIndex == idx) cancelEdit()
                onDeleteMessage(idx)
            }
        },
        onDismiss = { pendingDeleteConfirm = null },
    ) {
        Text("确定要删除这条消息吗？此操作无法撤销。")
    }
}

/**
 * 独立组合作用域的「回到底部」悬浮按钮：
 * 始终预挂载并通过 GPU `graphicsLayer` 显隐，既不导致外层 [AdvisorChat] 在滚动时重组，
 * 也不在拖动瞬间才创建按钮节点与矢量图标。
 */
@Composable
private fun AdvisorScrollToBottomButton(
    scrollState: ScrollState,
    hasMessages: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visible by remember(scrollState, hasMessages) {
        derivedStateOf {
            hasMessages && scrollState.value > 120
        }
    }
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(160),
        label = "advisorScrollToBottom",
    )
    val clickModifier = if (visible) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        tonalElevation = 2.dp,
        modifier = modifier
            .size(34.dp)
            .graphicsLayer {
                alpha = progress
                val scale = 0.85f + 0.15f * progress
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .then(clickModifier),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = HugeIcons.ArrowDown01,
                contentDescription = if (visible) "回到底部" else null,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun AdvisorFullScreenEditor(
    title: String,
    text: String,
    onTextChange: (String) -> Unit,
    placeholder: String,
    isEditing: Boolean,
    isEditingUser: Boolean,
    canSave: Boolean,
    onSave: () -> Unit,
    onSaveAndResend: () -> Unit,
    onCollapse: () -> Unit,
) {
    BasicAlertDialog(
        onDismissRequest = onCollapse,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // Dialog 独立窗口收不到主题根部的触摸事件，需在此重新挂接防跳顶监听
        ProvideTextFieldFocusScrollFix {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding(),
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 800.dp)
                        .fillMaxWidth()
                        .fillMaxHeight(0.9f),
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(
                        modifier = Modifier
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = onCollapse,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    imageVector = HugeIcons.ArrowDown01,
                                    contentDescription = "收起全屏",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isEditingUser) {
                                Surface(
                                    onClick = onSaveAndResend,
                                    enabled = canSave,
                                    shape = CircleShape,
                                    color = if (canSave) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                    contentColor = if (canSave) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                    },
                                ) {
                                    Text(
                                        text = "保存并重发",
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    )
                                }
                            }
                            TextButton(
                                onClick = if (isEditing) onSave else onCollapse,
                                enabled = !isEditing || canSave,
                            ) {
                                Text(if (isEditing) "保存" else "完成")
                            }
                        }

                        TextField(
                            value = text,
                            onValueChange = onTextChange,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            placeholder = {
                                Text(
                                    text = placeholder,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            },
                            textStyle = MaterialTheme.typography.bodyMedium,
                            colors = TextFieldDefaults.colors(
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                disabledIndicatorColor = Color.Transparent,
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UserAdvisorMessageItem(
    message: AdvisorMessage,
    isEditing: Boolean,
    isFailed: Boolean,
    isCopied: Boolean,
    actionsEnabled: Boolean,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressProgress by animatePressProgress(interactionSource)
    val baseCorner = lerp(20.dp, 10.dp, pressProgress).coerceAtLeast(4.dp)
    val tailCorner = lerp(6.dp, 10.dp, pressProgress).coerceAtLeast(4.dp)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Surface(
            onClick = { if (actionsEnabled) onEdit() },
            interactionSource = interactionSource,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = RoundedCornerShape(
                topStart = baseCorner,
                topEnd = tailCorner,
                bottomStart = baseCorner,
                bottomEnd = baseCorner,
            ),
            border = when {
                isEditing -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                isFailed -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.65f))
                else -> null
            },
            modifier = Modifier.widthIn(max = 310.dp),
        ) {
            SelectionContainer {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                )
            }
        }

        // 气泡下方操作栏（对齐 RikkaHub ChatMessageActions）
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isFailed) {
                Icon(
                    imageVector = HugeIcons.AlertCircle,
                    contentDescription = "发送失败",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(15.dp),
                )
            }
            ChatMessageActionButton(
                icon = if (isCopied) HugeIcons.CopyCheck else HugeIcons.Copy01,
                contentDescription = if (isCopied) "已复制" else "复制",
                onClick = onCopy,
            )
            ChatMessageActionButton(
                icon = HugeIcons.Refresh03,
                contentDescription = "重新生成",
                onClick = onRegenerate,
                enabled = actionsEnabled,
            )
            ChatMessageActionButton(
                icon = HugeIcons.Edit01,
                contentDescription = "编辑",
                onClick = onEdit,
                enabled = actionsEnabled,
            )
            ChatMessageActionButton(
                icon = HugeIcons.Delete01,
                contentDescription = "删除",
                onClick = onDelete,
                enabled = actionsEnabled,
            )
        }
    }
}

@Composable
private fun AssistantAdvisorMessageItem(
    assistantLabel: String,
    assistantIcon: ImageVector,
    displayedText: String,
    markdown: Boolean,
    versionCount: Int,
    activeVersionIndex: Int,
    isRegenerating: Boolean,
    isEditing: Boolean,
    isFailed: Boolean,
    isCopied: Boolean,
    actionsEnabled: Boolean,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSelectVersion: (Int) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(
                topStart = 6.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp,
            ),
            border = when {
                isEditing -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                isFailed -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
                else -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f))
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = assistantIcon,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = assistantLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    if (isRegenerating) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.75.dp,
                            )
                            Text(
                                text = "重新生成中…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (markdown) {
                    SelectableContent {
                        MarkdownBlock(
                            content = displayedText,
                            style = MaterialTheme.typography.bodySmall,
                            skipEmptyCodeBlocks = true,
                        )
                    }
                } else {
                    SelectionContainer {
                        Text(
                            text = displayedText,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        // 气泡下方操作栏：左侧 复制 / 重新生成 / 编辑 / 删除，右侧多版本分支切换 < 1/2 >
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatMessageActionButton(
                icon = if (isCopied) HugeIcons.CopyCheck else HugeIcons.Copy01,
                contentDescription = if (isCopied) "已复制" else "复制",
                onClick = onCopy,
            )
            ChatMessageActionButton(
                icon = HugeIcons.Refresh03,
                contentDescription = "重新生成",
                onClick = onRegenerate,
                enabled = actionsEnabled,
            )
            ChatMessageActionButton(
                icon = HugeIcons.Edit01,
                contentDescription = "编辑",
                onClick = onEdit,
                enabled = actionsEnabled,
            )
            ChatMessageActionButton(
                icon = HugeIcons.Delete01,
                contentDescription = "删除",
                onClick = onDelete,
                enabled = actionsEnabled,
            )

            Spacer(Modifier.weight(1f))

            if (versionCount > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChatMessageActionButton(
                        icon = HugeIcons.ArrowLeft01,
                        contentDescription = "上一版本",
                        onClick = { onSelectVersion(activeVersionIndex - 1) },
                        enabled = actionsEnabled && activeVersionIndex > 0,
                    )
                    Text(
                        text = "${activeVersionIndex + 1}/$versionCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ChatMessageActionButton(
                        icon = HugeIcons.ArrowRight01,
                        contentDescription = "下一版本",
                        onClick = { onSelectVersion(activeVersionIndex + 1) },
                        enabled = actionsEnabled && activeVersionIndex < versionCount - 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun AdvisorErrorBanner(
    errorText: String,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    var expanded by remember(errorText) { mutableStateOf(false) }
    Surface(
        onClick = { expanded = !expanded },
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = HugeIcons.AlertCircle,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (canRetry) {
                Surface(
                    onClick = onRetry,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ) {
                    Text(
                        text = "重试",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = HugeIcons.Cancel01,
                    contentDescription = "关闭错误提示",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
