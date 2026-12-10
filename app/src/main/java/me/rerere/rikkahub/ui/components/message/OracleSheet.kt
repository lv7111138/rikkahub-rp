package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiPhone01
import me.rerere.hugeicons.stroke.AllBookmark
import me.rerere.hugeicons.stroke.BookOpen02
import me.rerere.hugeicons.stroke.Bookmark02
import me.rerere.hugeicons.stroke.Bubbles
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Idea01
import me.rerere.hugeicons.stroke.MessageMultiple01
import me.rerere.hugeicons.stroke.ModernTv
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.hugeicons.stroke.Theater
import me.rerere.rikkahub.data.model.DramaType
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.pages.chat.oracle.OracleVM

/**
 * 小手机面板：两个标签页——小剧场 / 小助手（问剧情）。
 *
 * 参谋与节拍列表不在这里了：各自分层（[AdvisorSheet] / [BeatPlanSheet]），
 * 从输入框上方的节拍状态条进。
 *
 * 面板本身没有状态：内容全在 [OracleVM] 上，所以关掉再打开不丢，
 * 切标签也不会串（小剧场的四种形态各存一格）。
 *
 * 容器：页面内蒙版 [SheetOverlay]，**不用 ModalBottomSheet / Dialog**（原因见该文件头注释）。
 */
@Composable
fun OracleSheet(
    vm: OracleVM,
    onOpenAssistantPrompt: () -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableStateOf(OracleTab.DRAMA) }
    val digestMissing by vm.digestMissing.collectAsStateWithLifecycle()

    // 双保险：SheetOverlay 里也有一层；这里再拦一次，确保返回手势只收弹层不退应用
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
                icon = HugeIcons.AiPhone01,
                title = "小手机",
                subtitle = tab.subtitle,
                onDismiss = onDismiss,
            )

            ConnectedChoiceButtons(
                options = OracleTab.entries,
                selected = tab,
                onSelect = { tab = it },
                minHeight = 40.dp,
            ) { option, selected ->
                ConnectedChoiceLabel(
                    text = option.label,
                    selected = selected,
                    icon = option.icon,
                )
            }

            if (digestMissing) {
                DigestMissingBanner(onOpenAssistantPrompt = onOpenAssistantPrompt)
            }

            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                when (tab) {
                    OracleTab.DRAMA -> DramaSection(vm = vm)
                    OracleTab.STORY -> {
                        val storyState by vm.storyQa.collectAsStateWithLifecycle()
                        AdvisorChat(
                            state = storyState,
                            placeholder = "问点什么：这段关系现在到哪一步了？她为什么不说话？",
                            runningLabel = "分析中…",
                            emptyTitle = "聊聊现在的剧情",
                            emptyIcon = HugeIcons.Idea01,
                            assistantLabel = "小助手",
                            onSend = vm::askStory,
                            onRegenerateAt = vm::regenerateStoryAt,
                            onEditMessage = vm::editStoryMessage,
                            onSelectVersion = vm::selectStoryVersion,
                            onDeleteMessage = vm::deleteStoryMessage,
                            onStop = vm::stopStory,
                            onDismissError = vm::dismissStoryError,
                            actions = {
                                // 历史现在落库，「清空」得有入口，否则旧对话会一直跟着这个会话
                                AdvisorActionButton(
                                    text = "清空",
                                    icon = HugeIcons.Delete01,
                                    enabled = !storyState.running && storyState.messages.isNotEmpty(),
                                    onClick = { vm.clearStory() },
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

private enum class OracleTab(
    val label: String,
    val subtitle: String,
    val icon: ImageVector,
) {
    DRAMA("小剧场", "旁观视角 · 朋友圈 / 论坛 / 日记 / 弹幕", HugeIcons.Theater),
    STORY("小助手", "戏外分析人物动机与当前局势", HugeIcons.Idea01),
}

// ---- 小剧场 ----

@Composable
private fun DramaSection(
    vm: OracleVM,
) {
    var type by remember { mutableStateOf(DramaType.MOMENTS) }
    // 留档是"看回放"，不是另一份状态：切过去只是换一块内容区
    var showSaved by remember { mutableStateOf(false) }
    // 四种形态各自的预览互不影响：状态按类型分开存
    val states by vm.drama.collectAsStateWithLifecycle()
    val saved by vm.dramaSaved.collectAsStateWithLifecycle()
    val playerName by vm.playerDisplayName.collectAsStateWithLifecycle()
    val state = states[type] ?: OracleVM.DramaTabState()
    var savedJustNow by remember(type, state.scene) { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DramaType.entries.forEach { option ->
                val selected = type == option && !showSaved
                ToggleButton(
                    checked = selected,
                    onCheckedChange = {
                        type = option
                        showSaved = false
                    },
                    colors = ToggleButtonDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    AnimatedVisibility(
                        visible = selected,
                        enter = expandHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(),
                        exit = shrinkHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut(),
                    ) {
                        Row {
                            Icon(
                                imageVector = option.icon(),
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                        }
                    }
                    Text(option.label, maxLines = 1, softWrap = false)
                }
            }
            ToggleButton(
                checked = showSaved,
                onCheckedChange = { showSaved = !showSaved },
                colors = ToggleButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = HugeIcons.AllBookmark,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text("留档 ${saved.size}", maxLines = 1, softWrap = false)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = 10.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showSaved) {
                if (saved.isEmpty()) {
                    OracleEmptyState(
                        icon = HugeIcons.Bookmark02,
                        title = "还没有留档",
                        description = "生成小剧场后点左下角「留档」就能存进这里，关掉面板也不会丢失。",
                    )
                } else {
                    saved.forEach { item ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(
                                0.5.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = item.type.icon(),
                                            contentDescription = null,
                                            modifier = Modifier.size(17.dp),
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = item.scene.title.ifBlank { "未命名场景" },
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = item.type.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                FilledTonalButton(
                                    onClick = {
                                        // 回看：放回它自己那一格预览，切到对应形态（不动库里那份）
                                        vm.showDrama(item.type, item.scene)
                                        type = item.type
                                        showSaved = false
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) { Text("回看") }
                                IconButton(
                                    onClick = { vm.deleteSavedDrama(item.id) },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        imageVector = HugeIcons.Delete01,
                                        contentDescription = "删除",
                                        modifier = Modifier.size(17.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = state.hint,
                    onValueChange = { vm.updateDramaHint(type, it) },
                    label = { Text("想看什么内容？（可留空）") },
                    placeholder = { Text("例如：烘焙坊的同事在群里议论她今天早退") },
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    ),
                    // 键盘弹出后这个框会被顶到滚动区外面，聚焦时自己滚回来
                    modifier = Modifier
                        .fillMaxWidth()
                        .imeBringIntoView(),
                    minLines = 1,
                    maxLines = 3,
                )

                val scene = state.scene
                if (scene != null) {
                    DramaSceneContent(
                        type = type,
                        scene = scene,
                        playerName = playerName,
                        replyingPostIndex = state.replyingPostIndex,
                        replyError = state.replyError,
                        onDismissReplyError = { vm.dismissDramaReplyError(type) },
                        onToggleLike = { postIndex -> vm.togglePostLike(type, postIndex) },
                        onSubmitComment = { postIndex, comment ->
                            vm.replyToDramaPost(type, postIndex, comment)
                        },
                    )
                } else {
                    OracleEmptyState(
                        icon = type.icon(),
                        title = "${type.label}小剧场",
                        description = "生成一段旁观视角的内容：网友、同事、邻居怎么议论这件事。不会改动你的聊天记录。",
                    )
                }
            }
        }

        state.error?.let {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            ) {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        if (!showSaved) {
            HorizontalDivider(
                modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.running) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Text("正在生成${type.label}…", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                } else {
                    if (state.scene != null) {
                        FilledTonalButton(
                            onClick = {
                                vm.saveDrama(type)
                                savedJustNow = true
                            },
                            enabled = !savedJustNow,
                        ) {
                            Icon(
                                imageVector = HugeIcons.Bookmark02,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(if (savedJustNow) "已留档" else "留档")
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { vm.generateDrama(type, reset = true) }) {
                        Icon(
                            imageVector = if (state.scene == null) HugeIcons.Sparkles else HugeIcons.Refresh03,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(if (state.scene == null) "生成${type.label}" else "重新生成")
                    }
                }
            }
        }
    }
}

private fun DramaType.icon(): ImageVector = when (this) {
    DramaType.MOMENTS -> HugeIcons.Bubbles
    DramaType.FORUM -> HugeIcons.MessageMultiple01
    DramaType.DIARY -> HugeIcons.BookOpen02
    DramaType.DANMAKU -> HugeIcons.ModernTv
}

// ---- 共用：空状态与多轮对话 ----

@Composable
internal fun OracleEmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(
            0.5.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialShapes.Cookie9Sided.toShape(),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmallEmphasized,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 多轮窗口底部的次要操作：带小图标的紧凑胶囊按钮，不把主按钮挤出去。 */
@Composable
internal fun AdvisorActionButton(
    text: String,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    emphasized: Boolean = false,
    onClick: () -> Unit,
) {
    val container = when {
        !enabled -> Color.Transparent
        emphasized -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
    }
    val content = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.36f)
        emphasized -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
