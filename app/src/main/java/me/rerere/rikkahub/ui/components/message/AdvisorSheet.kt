package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.BookBookmark02
import me.rerere.hugeicons.stroke.BubbleChatSpark01
import me.rerere.hugeicons.stroke.Circle
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.LinkOff
import me.rerere.hugeicons.stroke.ListTodo
import me.rerere.hugeicons.stroke.PlayCircle
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.data.ai.prompts.BeatAdvisorPrompt
import me.rerere.rikkahub.data.model.Beat
import me.rerere.rikkahub.data.model.OutlinePlotStatus
import me.rerere.rikkahub.data.model.StoryOutline
import me.rerere.rikkahub.ui.pages.chat.oracle.OracleVM

/**
 * 剧情参谋弹层：先聊，聊拢了把节拍采用进节拍列表。
 *
 * 顶部新增紧凑的大纲情节选择条：
 * - 自动显示当前进行中的情节，并在对话时将其注入剧情参谋提示词；
 * - 支持点开选择任意情节（或暂不关联大纲做自由讨论）；
 * - 右侧提供一键「下一个」按钮：点击后大纲进行中的情节自动切到下一条，直接衔接下一套节拍规划。
 */
@Composable
fun AdvisorSheet(
    vm: OracleVM,
    onDismiss: () -> Unit,
    onOpenBeatPlan: () -> Unit,
    onOpenOutline: () -> Unit,
    onOpenAssistantPrompt: () -> Unit = {},
) {
    val state by vm.advisor.collectAsStateWithLifecycle()
    val outline by vm.outline.collectAsStateWithLifecycle()
    val beatPlan by vm.beatPlan.collectAsStateWithLifecycle()
    val linkOutline by vm.linkOutlineToAdvisor.collectAsStateWithLifecycle()
    val includePendingBeats by vm.includePendingBeats.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val currentAssistant by vm.currentAssistant.collectAsStateWithLifecycle()
    val digestMissing by vm.digestMissing.collectAsStateWithLifecycle()
    val beatCustomPrompt = currentAssistant?.beatAdvisorCustomPrompt.orEmpty()
    var showCustomPromptSheet by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    // 用 derivedStateOf 隔离每一帧的 IME 像素变化，只在显隐状态切换时重组一次，避免键盘动画期间每帧全页重组卡顿
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }

    LaunchedEffect(Unit) {
        vm.loadOutline()
        vm.loadBeatPlan()
    }

    val pendingBeats = remember(beatPlan) { beatPlan.pendingItems() }

    // 只有最近一条回复里真的抠出了节拍，才给「采用」——否则按钮点了没反应
    val adoptable = remember(state.lastReply?.text) {
        BeatAdvisorPrompt.extractBeats(state.lastReply?.text.orEmpty())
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
                icon = HugeIcons.BubbleChatSpark01,
                title = "剧情参谋",
                subtitle = if (adoptable.isNotEmpty()) {
                    "已整理 ${adoptable.size} 个节拍"
                } else {
                    "聊清走向 · 拆节拍"
                },
                trailing = {
                    AdvisorPromptTriggerChip(
                        configured = beatCustomPrompt.isNotBlank(),
                        onClick = { showCustomPromptSheet = true },
                    )
                    AdvanceModelPickerChip(
                        settings = settings,
                        onSelect = vm::setAdvanceModel,
                    )
                },
                onDismiss = onDismiss,
            )

            AnimatedVisibility(
                visible = digestMissing && !imeVisible,
                enter = expandVertically(tween(150)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(120)) + fadeOut(tween(100)),
            ) {
                DigestMissingBanner(onOpenAssistantPrompt = onOpenAssistantPrompt)
            }

            // 顶部大纲情节选择条与待演节拍带入条：输入法弹出时自动收起，留出更多聊天空间
            AnimatedVisibility(
                visible = !imeVisible,
                enter = expandVertically(tween(150)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(120)) + fadeOut(tween(100)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AdvisorOutlineBar(
                        outline = outline,
                        linked = linkOutline,
                        onSelectPlot = { index ->
                            vm.selectOutlinePlot(index)
                            vm.toggleAdvisorOutlineLink(true)
                        },
                        onToggleLinked = vm::toggleAdvisorOutlineLink,
                        onAdvanceNext = {
                            vm.advanceOutlineToNextPlot()
                            vm.toggleAdvisorOutlineLink(true)
                        },
                        onOpenOutline = onOpenOutline,
                    )
                    if (pendingBeats.isNotEmpty()) {
                        AdvisorPendingBeatsBar(
                            pendingBeats = pendingBeats,
                            enabled = includePendingBeats,
                            onToggle = { vm.toggleAdvisorPendingBeats(!includePendingBeats) },
                        )
                    }
                }
            }

            AdvisorChat(
                state = state,
                placeholder = if (linkOutline && outline.current != null) {
                    "围绕「${outline.current?.title.orEmpty()}」和参谋聊聊怎么拆成几个节拍"
                } else {
                    "和参谋聊聊接下来怎么走：先把想到的方向说出来，聊拢了再让它拆成节拍列表"
                },
                runningLabel = "参谋在想…",
                emptyTitle = "聊聊接下来的节奏",
                emptyIcon = HugeIcons.BubbleChatSpark01,
                assistantLabel = "剧情参谋",
                onSend = vm::sendAdvisor,
                onRegenerateAt = vm::regenerateAdvisorAt,
                onEditMessage = vm::editAdvisorMessage,
                onSelectVersion = vm::selectAdvisorVersion,
                onDeleteMessage = vm::deleteAdvisorMessage,
                onStop = vm::stopAdvisor,
                onDismissError = vm::dismissAdvisorError,
                modifier = Modifier.weight(1f),
                actions = {
                    AdvisorActionButton(
                        text = "清空讨论",
                        icon = HugeIcons.Delete01,
                        enabled = !state.running && state.messages.isNotEmpty(),
                        onClick = { vm.clearAdvisor() },
                    )
                    AdvisorActionButton(
                        text = if (adoptable.isEmpty()) "采用节拍列表" else "采用这 ${adoptable.size} 个节拍",
                        icon = HugeIcons.Tick01,
                        enabled = !state.running && adoptable.isNotEmpty(),
                        emphasized = !state.running && adoptable.isNotEmpty(),
                        onClick = {
                            // 采用成功就收掉参谋、直接翻到节拍列表；没抠出节拍就留在原地
                            if (vm.adoptBeatsFromAdvisor()) {
                                onDismiss()
                                onOpenBeatPlan()
                            }
                        },
                    )
                },
            )
        }
    }

    if (showCustomPromptSheet) {
        AdvisorCustomPromptSheet(
            title = "剧情参谋 · 自定义提示词",
            placeholder = "例如：节奏放慢一点，多写人物之间的试探和心理拉扯；每段拆成 4~6 个节拍；不要写苦大仇深……（留空则完全使用内置默认规则）",
            value = beatCustomPrompt,
            assistantName = currentAssistant?.name.orEmpty(),
            onSave = vm::updateBeatAdvisorCustomPrompt,
            onDismiss = { showCustomPromptSheet = false },
        )
    }
}

@Composable
private fun AdvisorOutlineBar(
    outline: StoryOutline,
    linked: Boolean,
    onSelectPlot: (Int) -> Unit,
    onToggleLinked: (Boolean) -> Unit,
    onAdvanceNext: () -> Unit,
    onOpenOutline: () -> Unit,
) {
    var pickerExpanded by remember { mutableStateOf(false) }
    val current = outline.current
    val hasCoreHook = outline.coreHook.isNotBlank()
    val coreHookPreview = outline.coreHook.trim().lineSequence().firstOrNull().orEmpty()

    if (current == null) {
        Surface(
            onClick = onOpenOutline,
            shape = RoundedCornerShape(14.dp),
            color = if (hasCoreHook) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
            border = BorderStroke(
                0.5.dp,
                if (hasCoreHook) {
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = HugeIcons.BookBookmark02,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = if (hasCoreHook) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(
                    text = if (hasCoreHook) {
                        "已注入核心梗：$coreHookPreview"
                    } else {
                        "尚未建立大纲情节"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hasCoreHook) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "去管理大纲",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (linked) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.58f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
            border = BorderStroke(
                0.5.dp,
                if (linked) {
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 左侧：点开切换任意情节或关闭关联
                Surface(
                    onClick = { pickerExpanded = !pickerExpanded },
                    shape = RoundedCornerShape(10.dp),
                    color = androidx.compose.ui.graphics.Color.Transparent,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (linked) HugeIcons.BookBookmark02 else HugeIcons.LinkOff,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = if (linked) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Text(
                            text = if (linked) {
                                "情节${outline.activeIndex + 1} · ${current.title.ifBlank { "未命名" }}"
                            } else if (hasCoreHook) {
                                "已注入核心梗 · 暂不关联情节"
                            } else {
                                "暂不关联大纲（点击选情节）"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (linked) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            imageVector = if (pickerExpanded) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 右侧 1：一键切下一个（同时推进大纲进行中的情节）
                Surface(
                    onClick = {
                        pickerExpanded = false
                        onAdvanceNext()
                    },
                    enabled = outline.hasNext,
                    shape = CircleShape,
                    color = if (outline.hasNext) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (outline.hasNext) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "下一个",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Icon(
                            imageVector = HugeIcons.ArrowRight01,
                            contentDescription = "切换到下一个情节",
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }

                // 右侧 2：直达大纲弹层
                Surface(
                    onClick = onOpenOutline,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Text(
                        text = "大纲",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
        }

        // 展开的紧凑情节选择器
        AnimatedVisibility(visible = pickerExpanded) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    outline.items.forEachIndexed { index, plot ->
                        val status = outline.statusOf(index)
                        val isSelected = linked && status == OutlinePlotStatus.ACTIVE
                        Surface(
                            onClick = {
                                onSelectPlot(index)
                                pickerExpanded = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                            } else {
                                androidx.compose.ui.graphics.Color.Transparent
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = when (status) {
                                        OutlinePlotStatus.DONE -> HugeIcons.Tick01
                                        OutlinePlotStatus.ACTIVE -> HugeIcons.PlayCircle
                                        OutlinePlotStatus.PLANNED -> HugeIcons.Circle
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = when (status) {
                                        OutlinePlotStatus.ACTIVE -> MaterialTheme.colorScheme.primary
                                        OutlinePlotStatus.DONE -> MaterialTheme.colorScheme.secondary
                                        OutlinePlotStatus.PLANNED -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                Text(
                                    text = "${index + 1}. ${plot.title.ifBlank { "未命名情节" }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (status == OutlinePlotStatus.DONE) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = when (status) {
                                        OutlinePlotStatus.DONE -> "已完成"
                                        OutlinePlotStatus.ACTIVE -> "进行中"
                                        OutlinePlotStatus.PLANNED -> "未写"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // 暂不关联选项
                    Surface(
                        onClick = {
                            onToggleLinked(false)
                            pickerExpanded = false
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (!linked) {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        } else {
                            androidx.compose.ui.graphics.Color.Transparent
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = HugeIcons.LinkOff,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = if (hasCoreHook) "暂不关联情节（仍保留核心梗）" else "暂不关联大纲（自由讨论）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdvisorPendingBeatsBar(
    pendingBeats: List<Pair<Int, Beat>>,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val preview = remember(pendingBeats) {
        pendingBeats.joinToString("、") { (idx, beat) ->
            val name = beat.title.ifBlank { beat.goal.take(10).ifBlank { "未命名" } }
            "第${idx + 1}节拍·$name"
        }
    }
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(12.dp),
        color = if (enabled) {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.52f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            0.5.dp,
            if (enabled) {
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (enabled) HugeIcons.ListTodo else HugeIcons.LinkOff,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = if (enabled) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = if (enabled) {
                    "已带入待演节拍（${pendingBeats.size} 个）：$preview"
                } else {
                    "暂不带入待演节拍（${pendingBeats.size} 个）"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (enabled) "关闭" else "带入",
                style = MaterialTheme.typography.labelSmall,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.78f)
                } else {
                    MaterialTheme.colorScheme.primary
                },
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
