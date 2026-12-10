package me.rerere.rikkahub.ui.pages.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.Fullscreen
import me.rerere.hugeicons.stroke.Tools
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.SelectiveLogic
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.Tag
import me.rerere.rikkahub.ui.components.ui.TagType
import me.rerere.rikkahub.ui.hooks.useEditState
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.ProvideTextFieldFocusScrollFix
import me.rerere.ui.components.FormItem
import me.rerere.ui.components.RikkaConfirmDialog
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

/**
 * 世界书管理界面（照扩展规范 `ui/pages/extensions/PromptPage.kt` 的 Lorebook 分页补齐）。
 *
 * 分三块：
 * 1. [WorldbookEditSheet]      —— 书级编辑器：名称/描述/启用 + 分组化的条目列表
 * 2. [WorldbookGroupSection]   —— 单个分组：折叠、组设置、加条目、批量启用/禁用/删除
 * 3. [WorldbookEntryEditDialog]—— 条目编辑器：酒馆 30+ 字段全部可编辑
 *
 * 逻辑（分组切分、排序、批量、模板应用）都在 [WorldbookGrouping]，映射在 [WorldbookEntryForm]，
 * 这两个文件是纯 Kotlin，单测直接覆盖；本文件只负责画界面。
 */
@Composable
internal fun WorldbookEditSheet(
    book: Lorebook,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    onEdit: (Lorebook) -> Unit,
    onPersistEntries: (Lorebook) -> Unit = onEdit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()

    // 条目编辑器直接持 WorldbookEntryForm：确认时一次映射回模型并立即持久化，无需再点世界书页面底部保存
    val entryEditState = useEditState<WorldbookEntryForm> { form ->
        onPersistEntries(book.copy(entries = upsertWorldbookEntry(book.entries, form.toEntry())))
    }
    var groupEditing by remember { mutableStateOf<WorldbookGroup?>(null) }
    var groupToDelete by remember { mutableStateOf<WorldbookGroup?>(null) }

    val grouped = groupWorldbookEntries(book.entries)
    val knownGroups = existingWorldbookGroupNames(book.entries)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = {
            IconButton(onClick = {
                scope.launch {
                    sheetState.hide()
                    onDismiss()
                }
            }) {
                Icon(HugeIcons.ArrowDown01, null)
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.95f)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.prompt_page_edit_lorebook),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                OutlinedTextField(
                    value = book.name,
                    onValueChange = { onEdit(book.copy(name = it)) },
                    label = { Text(stringResource(R.string.prompt_page_name)) },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = book.description,
                    onValueChange = { onEdit(book.copy(description = it)) },
                    label = { Text(stringResource(R.string.prompt_page_description)) },
                    modifier = Modifier.fillMaxWidth()
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_enabled)) },
                    tail = {
                        Switch(
                            checked = book.enabled,
                            onCheckedChange = { onEdit(book.copy(enabled = it)) }
                        )
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.prompt_page_entries_format, book.entries.size),
                        style = MaterialTheme.typography.titleSmall
                    )
                    FilledTonalIconButton(onClick = {
                        entryEditState.open(WorldbookEntryForm())
                    }) {
                        Icon(HugeIcons.Add01, stringResource(R.string.prompt_page_add_entry))
                    }
                }

                // 有名字的分组
                grouped.groups.forEach { group ->
                    WorldbookGroupSection(
                        group = group,
                        canMoveUp = { id -> canMoveWorldbookEntryWithinGroup(book.entries, id, -1) },
                        canMoveDown = { id -> canMoveWorldbookEntryWithinGroup(book.entries, id, 1) },
                        onGroupSettings = { groupEditing = group },
                        onAddEntry = {
                            entryEditState.open(WorldbookEntryForm(group = group.name))
                        },
                        onEditEntry = { entryEditState.open(it.toForm()) },
                        onToggleEntry = { entry, enabled ->
                            onPersistEntries(
                                book.copy(
                                    entries = setWorldbookEntryEnabled(
                                        book.entries,
                                        setOf(entry.id),
                                        enabled,
                                    )
                                )
                            )
                        },
                        onMoveEntry = { entry, delta ->
                            onPersistEntries(book.copy(entries = moveWorldbookEntryWithinGroup(book.entries, entry.id, delta)))
                        },
                        onDeleteEntry = {
                            onPersistEntries(book.copy(entries = book.entries - it))
                        },
                        onEnableAll = {
                            onPersistEntries(book.copy(entries = setWorldbookGroupEnabled(book.entries, group.name, true)))
                        },
                        onDisableAll = {
                            onPersistEntries(book.copy(entries = setWorldbookGroupEnabled(book.entries, group.name, false)))
                        },
                        onDeleteAll = { groupToDelete = group },
                    )
                }

                // 未分组条目
                if (grouped.ungrouped.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.prompt_page_no_group),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                        grouped.ungrouped.forEach { entry ->
                            WorldbookEntryCard(
                                entry = entry,
                                canMoveUp = canMoveWorldbookEntryWithinGroup(book.entries, entry.id, -1),
                                canMoveDown = canMoveWorldbookEntryWithinGroup(book.entries, entry.id, 1),
                                onEdit = { entryEditState.open(entry.toForm()) },
                                onDelete = { onPersistEntries(book.copy(entries = book.entries - entry)) },
                                onToggleEnabled = { enabled ->
                                    onPersistEntries(
                                        book.copy(
                                            entries = setWorldbookEntryEnabled(
                                                book.entries,
                                                setOf(entry.id),
                                                enabled,
                                            )
                                        )
                                    )
                                },
                                onMoveUp = {
                                    onPersistEntries(book.copy(entries = moveWorldbookEntryWithinGroup(book.entries, entry.id, -1)))
                                },
                                onMoveDown = {
                                    onPersistEntries(book.copy(entries = moveWorldbookEntryWithinGroup(book.entries, entry.id, 1)))
                                },
                            )
                        }
                    }
                }

                if (book.entries.isEmpty()) {
                    Text(
                        text = stringResource(R.string.prompt_page_no_entries),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.prompt_page_cancel))
                }
                Button(onClick = onConfirm) {
                    Text(stringResource(R.string.prompt_page_confirm))
                }
            }
        }
    }

    entryEditState.currentState?.takeIf { entryEditState.isEditing }?.let { form ->
        WorldbookEntryEditDialog(
            form = form,
            knownGroups = knownGroups,
            onDismiss = { entryEditState.dismiss() },
            onConfirm = { entryEditState.confirm() },
            onEdit = { entryEditState.currentState = it },
        )
    }

    groupEditing?.let { group ->
        WorldbookGroupSettingsDialog(
            group = group,
            onDismiss = { groupEditing = null },
            onConfirm = { newName, template ->
                onPersistEntries(
                    book.copy(
                        entries = applyWorldbookGroupTemplate(
                            entries = book.entries,
                            sourceGroup = group.name,
                            newGroupName = newName,
                            template = template,
                        )
                    )
                )
                groupEditing = null
            },
        )
    }

    RikkaConfirmDialog(
        show = groupToDelete != null,
        title = stringResource(R.string.prompt_page_batch_delete_all),
        confirmText = stringResource(R.string.prompt_page_delete),
        dismissText = stringResource(R.string.prompt_page_cancel),
        onConfirm = {
            groupToDelete?.let { group ->
                onPersistEntries(book.copy(entries = removeWorldbookGroup(book.entries, group.name)))
            }
            groupToDelete = null
        },
        onDismiss = { groupToDelete = null },
    ) {
        Text(
            stringResource(
                R.string.prompt_page_batch_delete_message,
                groupToDelete?.entries?.size ?: 0,
            )
        )
    }
}

// ==================== 分组 ====================

@Composable
private fun WorldbookGroupSection(
    group: WorldbookGroup,
    canMoveUp: (Uuid) -> Boolean,
    canMoveDown: (Uuid) -> Boolean,
    onGroupSettings: () -> Unit,
    onAddEntry: () -> Unit,
    onEditEntry: (PromptInjection.RegexInjection) -> Unit,
    onToggleEntry: (PromptInjection.RegexInjection, Boolean) -> Unit,
    onMoveEntry: (PromptInjection.RegexInjection, Int) -> Unit,
    onDeleteEntry: (PromptInjection.RegexInjection) -> Unit,
    onEnableAll: () -> Unit,
    onDisableAll: () -> Unit,
    onDeleteAll: () -> Unit,
) {
    var expanded by rememberSaveable(group.name) { mutableStateOf(true) }
    val rotationAngle by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(200),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = CustomColors.listItemColors.containerColor,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    HugeIcons.ArrowRight01,
                    contentDescription = null,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = rotationAngle },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    HugeIcons.Folder01,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.tertiary,
                )
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        "${group.entries.size}",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                IconButton(onClick = onGroupSettings, modifier = Modifier.size(32.dp)) {
                    Icon(HugeIcons.Tools, stringResource(R.string.prompt_page_group_settings, group.name), modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onAddEntry, modifier = Modifier.size(32.dp)) {
                    Icon(HugeIcons.Add01, stringResource(R.string.prompt_page_add_entry), modifier = Modifier.size(18.dp))
                }
                ItemActionMenu(
                    actions = listOf(
                        ItemAction(
                            text = stringResource(R.string.prompt_page_batch_enable_all),
                            icon = HugeIcons.Add01,
                            onClick = onEnableAll,
                        ),
                        ItemAction(
                            text = stringResource(R.string.prompt_page_batch_disable_all),
                            icon = HugeIcons.Cancel01,
                            onClick = onDisableAll,
                        ),
                        ItemAction(
                            text = stringResource(R.string.prompt_page_batch_delete_all),
                            icon = HugeIcons.Delete01,
                            destructive = true,
                            onClick = onDeleteAll,
                        ),
                    )
                )
            }
        }

        if (expanded) {
            Column(
                modifier = Modifier.padding(start = 6.dp, top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                group.entries.forEach { entry ->
                    WorldbookEntryCard(
                        entry = entry,
                        canMoveUp = canMoveUp(entry.id),
                        canMoveDown = canMoveDown(entry.id),
                        onEdit = { onEditEntry(entry) },
                        onDelete = { onDeleteEntry(entry) },
                        onToggleEnabled = { enabled -> onToggleEntry(entry, enabled) },
                        onMoveUp = { onMoveEntry(entry, -1) },
                        onMoveDown = { onMoveEntry(entry, 1) },
                    )
                }
            }
        }
    }
}

// ==================== 条目卡片 ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorldbookEntryCard(
    entry: PromptInjection.RegexInjection,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Surface(
        onClick = onEdit,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (entry.enabled) 1f else 0.6f),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 第一行：左侧标题与关键词，右侧放自然尺寸的开关，避免 Switch 强行压窄后溢出遮挡文字与标签
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = entry.name.ifEmpty { stringResource(R.string.prompt_page_unnamed_entry) },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (entry.keywords.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                R.string.prompt_page_keywords_format,
                                entry.keywords.joinToString(", ").let {
                                    if (it.length > 80) it.take(80) + "…" else it
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Switch(
                    checked = entry.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }

            // 第二行：左侧流式展示概率/常驻/重要度/状态标签，右侧展示排序、编辑与删除操作
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (entry.useProbability) {
                        Tag(type = TagType.DEFAULT) {
                            Text(
                                text = stringResource(R.string.prompt_page_probability, entry.probability),
                                maxLines = 1,
                            )
                        }
                    }
                    if (entry.constantActive) {
                        Tag(type = TagType.INFO) {
                            Text(
                                text = stringResource(R.string.prompt_page_constant_preview),
                                maxLines = 1,
                            )
                        }
                    }
                    if (entry.group.isNotBlank()) {
                        Tag(type = TagType.INFO) {
                            Text(
                                text = stringResource(R.string.prompt_page_group_weight_preview, entry.groupWeight),
                                maxLines = 1,
                            )
                        }
                    }
                    if (!entry.enabled) {
                        Tag(type = TagType.WARNING) {
                            Text(
                                text = stringResource(R.string.prompt_page_disabled),
                                maxLines = 1,
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(32.dp)) {
                        Icon(HugeIcons.ArrowUp01, null, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(32.dp)) {
                        Icon(HugeIcons.ArrowDown01, null, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                        Icon(HugeIcons.Tools, stringResource(R.string.prompt_page_edit), modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(HugeIcons.Delete01, stringResource(R.string.prompt_page_delete), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

// ==================== 分组设置（批量应用） ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorldbookGroupSettingsDialog(
    group: WorldbookGroup,
    onDismiss: () -> Unit,
    onConfirm: (String, PromptInjection.RegexInjection) -> Unit,
) {
    val template = remember(group) { group.entries.firstOrNull() ?: PromptInjection.RegexInjection() }
    var groupName by remember(group) { mutableStateOf(group.name) }
    var edit by remember(group) { mutableStateOf(template) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.prompt_page_group_settings, group.name)) },
        text = {
            ProvideTextFieldFocusScrollFix {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                OutlinedTextField(
                    value = groupName,
                    onValueChange = { groupName = it },
                    label = { Text(stringResource(R.string.prompt_page_group)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_enabled)) },
                    tail = {
                        Switch(checked = edit.enabled, onCheckedChange = { edit = edit.copy(enabled = it) })
                    }
                )

                WorldbookIntField(
                    value = edit.priority,
                    onValueChange = { edit = edit.copy(priority = it) },
                    label = stringResource(R.string.prompt_page_priority_label),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    stringResource(R.string.prompt_page_injection_position),
                    style = MaterialTheme.typography.titleSmall
                )
                InjectionPositionSelector(
                    position = edit.position,
                    onSelect = { edit = edit.copy(position = it) }
                )

                WorldbookIntField(
                    value = edit.injectDepth,
                    onValueChange = { edit = edit.copy(injectDepth = it) },
                    label = stringResource(R.string.prompt_page_inject_depth),
                    modifier = Modifier.fillMaxWidth(),
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_use_group_scoring)) },
                    description = { Text(stringResource(R.string.prompt_page_use_group_scoring_desc)) },
                    tail = {
                        Switch(
                            checked = edit.useGroupScoring,
                            onCheckedChange = { edit = edit.copy(useGroupScoring = it) }
                        )
                    }
                )

                OutlinedTextField(
                    value = edit.automationId,
                    onValueChange = { edit = edit.copy(automationId = it) },
                    label = { Text(stringResource(R.string.prompt_page_automation_id)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorldbookIntField(
                        value = edit.displayIndex,
                        onValueChange = { edit = edit.copy(displayIndex = clampWorldbookRound(it)) },
                        label = stringResource(R.string.prompt_page_display_index),
                        modifier = Modifier.weight(1f),
                    )
                    WorldbookIntField(
                        value = edit.displayPosition,
                        onValueChange = { edit = edit.copy(displayPosition = clampWorldbookRound(it)) },
                        label = stringResource(R.string.prompt_page_display_position),
                        modifier = Modifier.weight(1f),
                    )
                }

                WorldbookKeywordEditor(
                    label = stringResource(R.string.prompt_page_triggers),
                    keywords = edit.triggers,
                    onKeywordsChange = {
                        edit = edit.copy(triggers = it)
                    },
                )
                Text(
                    stringResource(R.string.prompt_page_triggers_desc),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        "normal" to stringResource(R.string.prompt_page_trigger_normal),
                        "continue" to stringResource(R.string.prompt_page_trigger_continue),
                        "impersonate" to stringResource(R.string.prompt_page_trigger_impersonate),
                        "swipe" to stringResource(R.string.prompt_page_trigger_swipe),
                        "regenerate" to stringResource(R.string.prompt_page_trigger_regenerate),
                        "quiet" to stringResource(R.string.prompt_page_trigger_quiet),
                    ).forEach { (value, label) ->
                        InputChip(
                            selected = value in edit.triggers,
                            onClick = {
                                val next = if (value in edit.triggers) {
                                    edit.triggers - value
                                } else {
                                    edit.triggers + value
                                }
                                edit = edit.copy(triggers = next)
                            },
                            label = { Text(label) },
                        )
                    }
                }

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_constant_active)) },
                    description = { Text(stringResource(R.string.prompt_page_constant_active_desc)) },
                    tail = {
                        Switch(
                            checked = edit.constantActive,
                            onCheckedChange = { edit = edit.copy(constantActive = it) }
                        )
                    }
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_probability_label)) },
                    tail = {
                        Switch(
                            checked = edit.useProbability,
                            onCheckedChange = { edit = edit.copy(useProbability = it) }
                        )
                    }
                )
                AnimatedVisibility(visible = edit.useProbability) {
                    Column {
                        Text(
                            stringResource(R.string.prompt_page_probability, edit.probability),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        var localProb by remember { mutableFloatStateOf(edit.probability.toFloat()) }
                        Slider(
                            value = localProb,
                            onValueChange = { localProb = it },
                            onValueChangeFinished = {
                                edit = edit.copy(probability = clampWorldbookProbability(localProb.roundToInt()))
                            },
                            valueRange = 0f..100f,
                            steps = 99,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorldbookIntField(
                        value = edit.groupWeight,
                        onValueChange = { edit = edit.copy(groupWeight = it) },
                        label = stringResource(R.string.prompt_page_group_weight),
                        modifier = Modifier.weight(1f),
                    )
                    FormItem(
                        modifier = Modifier.weight(1f),
                        label = { Text(stringResource(R.string.prompt_page_group_override)) },
                        tail = {
                            Switch(
                                checked = edit.groupOverride,
                                onCheckedChange = { edit = edit.copy(groupOverride = it) }
                            )
                        }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorldbookIntField(
                        value = edit.sticky,
                        onValueChange = { edit = edit.copy(sticky = clampWorldbookRound(it)) },
                        label = stringResource(R.string.prompt_page_sticky),
                        modifier = Modifier.weight(1f),
                    )
                    WorldbookIntField(
                        value = edit.cooldown,
                        onValueChange = { edit = edit.copy(cooldown = clampWorldbookRound(it)) },
                        label = stringResource(R.string.prompt_page_cooldown),
                        modifier = Modifier.weight(1f),
                    )
                    WorldbookIntField(
                        value = edit.delay,
                        onValueChange = { edit = edit.copy(delay = clampWorldbookRound(it)) },
                        label = stringResource(R.string.prompt_page_delay),
                        modifier = Modifier.weight(1f),
                    )
                }

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_ignore_budget)) },
                    description = { Text(stringResource(R.string.prompt_page_ignore_budget_desc)) },
                    tail = {
                        Switch(
                            checked = edit.ignoreBudget,
                            onCheckedChange = { edit = edit.copy(ignoreBudget = it) }
                        )
                    }
                )

                WorldbookNullableIntField(
                    value = edit.scanDepth,
                    onValueChange = { edit = edit.copy(scanDepth = it) },
                    label = stringResource(R.string.prompt_page_scan_depth),
                    placeholder = stringResource(R.string.prompt_page_scan_depth_global),
                    modifier = Modifier.fillMaxWidth(),
                )

                AnimatedVisibility(visible = edit.position.usesStandaloneMessage()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.prompt_page_injection_role),
                            style = MaterialTheme.typography.titleSmall
                        )
                        InjectionRoleSelector(
                            role = edit.role,
                            onSelect = { edit = edit.copy(role = it) }
                        )
                    }
                }

                WorldbookContentEditorField(
                    value = edit.content,
                    onValueChange = { edit = edit.copy(content = it) },
                    entryTitle = groupName,
                    minHeightDp = 120,
                )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(groupName, edit) }) {
                Text(stringResource(R.string.prompt_page_apply_to_group, group.entries.size))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.prompt_page_cancel))
            }
        },
    )
}

// ==================== 条目编辑器（30+ 字段） ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorldbookEntryEditDialog(
    form: WorldbookEntryForm,
    knownGroups: List<String>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    onEdit: (WorldbookEntryForm) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.prompt_page_edit_entry)) },
        text = {
            ProvideTextFieldFocusScrollFix {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                // ---------- 基础 ----------
                OutlinedTextField(
                    value = form.name,
                    onValueChange = { onEdit(form.copy(name = it)) },
                    label = { Text(stringResource(R.string.prompt_page_name)) },
                    modifier = Modifier.fillMaxWidth()
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_enabled)) },
                    tail = {
                        Switch(
                            checked = form.enabled,
                            onCheckedChange = { onEdit(form.copy(enabled = it)) }
                        )
                    }
                )

                WorldbookIntField(
                    value = form.priority,
                    onValueChange = { onEdit(form.copy(priority = it)) },
                    label = stringResource(R.string.prompt_page_priority_label),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    stringResource(R.string.prompt_page_injection_position),
                    style = MaterialTheme.typography.titleSmall
                )
                InjectionPositionSelector(
                    position = form.position,
                    onSelect = { onEdit(form.copy(position = it)) }
                )

                WorldbookIntField(
                    value = form.injectDepth,
                    onValueChange = { onEdit(form.copy(injectDepth = it)) },
                    label = stringResource(R.string.prompt_page_inject_depth),
                    modifier = Modifier.fillMaxWidth(),
                )

                // ---------- 触发条件 ----------
                WorldbookKeywordEditor(
                    label = stringResource(R.string.prompt_page_keywords_label),
                    keywords = form.keywords,
                    onKeywordsChange = { onEdit(form.copy(keywords = it)) },
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_use_regex)) },
                    tail = {
                        Switch(
                            checked = form.useRegex,
                            onCheckedChange = { onEdit(form.copy(useRegex = it)) }
                        )
                    }
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_case_sensitive)) },
                    tail = {
                        Switch(
                            checked = form.caseSensitive,
                            onCheckedChange = { onEdit(form.copy(caseSensitive = it)) }
                        )
                    }
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_match_whole_words)) },
                    tail = {
                        Switch(
                            checked = form.matchWholeWords,
                            onCheckedChange = { onEdit(form.copy(matchWholeWords = it)) }
                        )
                    }
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_constant_active)) },
                    description = { Text(stringResource(R.string.prompt_page_constant_active_desc)) },
                    tail = {
                        Switch(
                            checked = form.constantActive,
                            onCheckedChange = { onEdit(form.copy(constantActive = it)) }
                        )
                    }
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_vectorized)) },
                    description = { Text(stringResource(R.string.prompt_page_vectorized_desc)) },
                    tail = {
                        Switch(
                            checked = form.vectorized,
                            onCheckedChange = { onEdit(form.copy(vectorized = it)) }
                        )
                    }
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_selective)) },
                    description = { Text(stringResource(R.string.prompt_page_selective_desc)) },
                    tail = {
                        Switch(
                            checked = form.selective,
                            onCheckedChange = { onEdit(form.copy(selective = it)) }
                        )
                    }
                )

                AnimatedVisibility(visible = form.selective) {
                    CardGroup(title = { Text(stringResource(R.string.prompt_page_selective_logic)) }) {
                        listOf(
                            SelectiveLogic.AND_ANY,
                            SelectiveLogic.AND_ALL,
                            SelectiveLogic.NOT_ALL,
                            SelectiveLogic.NOT_ANY,
                            SelectiveLogic.OR_ANY,
                        ).forEach { logic ->
                            item(
                                onClick = { onEdit(form.copy(selectiveLogic = logic)) },
                                headlineContent = {
                                    Text(
                                        worldbookSelectiveLogicLabel(logic),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                },
                                trailingContent = {
                                    RadioButton(
                                        selected = form.selectiveLogic == logic,
                                        onClick = { onEdit(form.copy(selectiveLogic = logic)) },
                                    )
                                },
                            )
                        }
                    }
                }

                WorldbookKeywordEditor(
                    label = stringResource(R.string.prompt_page_secondary_keys_label),
                    keywords = form.secondaryKeys,
                    onKeywordsChange = { onEdit(form.copy(secondaryKeys = it)) },
                )

                WorldbookNullableIntField(
                    value = form.scanDepth,
                    onValueChange = { onEdit(form.copy(scanDepth = it)) },
                    label = stringResource(R.string.prompt_page_scan_depth),
                    placeholder = stringResource(R.string.prompt_page_scan_depth_global),
                    modifier = Modifier.fillMaxWidth(),
                )

                // ---------- 分组与概率 ----------
                OutlinedTextField(
                    value = form.group,
                    onValueChange = { onEdit(form.copy(group = it)) },
                    label = { Text(stringResource(R.string.prompt_page_group)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                if (knownGroups.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        knownGroups.forEach { name ->
                            InputChip(
                                selected = form.group.trim() == name,
                                onClick = { onEdit(form.copy(group = name)) },
                                label = { Text(name) },
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorldbookIntField(
                        value = form.groupWeight,
                        onValueChange = { onEdit(form.copy(groupWeight = it)) },
                        label = stringResource(R.string.prompt_page_group_weight),
                        modifier = Modifier.weight(1f),
                    )
                    FormItem(
                        modifier = Modifier.weight(1f),
                        label = { Text(stringResource(R.string.prompt_page_group_override)) },
                        tail = {
                            Switch(
                                checked = form.groupOverride,
                                onCheckedChange = { onEdit(form.copy(groupOverride = it)) }
                            )
                        }
                    )
                }

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_use_group_scoring)) },
                    description = { Text(stringResource(R.string.prompt_page_use_group_scoring_desc)) },
                    tail = {
                        Switch(
                            checked = form.useGroupScoring,
                            onCheckedChange = { onEdit(form.copy(useGroupScoring = it)) }
                        )
                    }
                )

                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_probability_label)) },
                    tail = {
                        Switch(
                            checked = form.useProbability,
                            onCheckedChange = { onEdit(form.copy(useProbability = it)) }
                        )
                    }
                )
                AnimatedVisibility(visible = form.useProbability) {
                    Column {
                        Text(
                            stringResource(R.string.prompt_page_probability, form.probability),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        var localProb by remember { mutableFloatStateOf(form.probability.toFloat()) }
                        Slider(
                            value = localProb,
                            onValueChange = { localProb = it },
                            onValueChangeFinished = {
                                onEdit(form.copy(probability = clampWorldbookProbability(localProb.roundToInt())))
                            },
                            valueRange = 0f..100f,
                            steps = 99,
                        )
                    }
                }

                // ---------- 时序 ----------
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorldbookIntField(
                        value = form.sticky,
                        onValueChange = { onEdit(form.copy(sticky = clampWorldbookRound(it))) },
                        label = stringResource(R.string.prompt_page_sticky),
                        modifier = Modifier.weight(1f),
                    )
                    WorldbookIntField(
                        value = form.cooldown,
                        onValueChange = { onEdit(form.copy(cooldown = clampWorldbookRound(it))) },
                        label = stringResource(R.string.prompt_page_cooldown),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    stringResource(R.string.prompt_page_sticky_desc),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                WorldbookIntField(
                    value = form.delay,
                    onValueChange = { onEdit(form.copy(delay = clampWorldbookRound(it))) },
                    label = stringResource(R.string.prompt_page_delay),
                    modifier = Modifier.fillMaxWidth(),
                )

                // ---------- 递归控制 ----------
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_exclude_recursion)) },
                    description = { Text(stringResource(R.string.prompt_page_prevent_recursion_desc)) },
                    tail = {
                        Switch(
                            checked = form.excludeRecursion,
                            onCheckedChange = { onEdit(form.copy(excludeRecursion = it)) }
                        )
                    }
                )
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_prevent_recursion)) },
                    tail = {
                        Switch(
                            checked = form.preventRecursion,
                            onCheckedChange = { onEdit(form.copy(preventRecursion = it)) }
                        )
                    }
                )
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_delay_until_recursion)) },
                    description = { Text(stringResource(R.string.prompt_page_delay_until_recursion_desc)) },
                    tail = {
                        Switch(
                            checked = form.delayUntilRecursion > 0,
                            onCheckedChange = {
                                onEdit(form.copy(delayUntilRecursion = if (it) 1 else 0))
                            }
                        )
                    }
                )
                AnimatedVisibility(visible = form.delayUntilRecursion > 0) {
                    WorldbookIntField(
                        value = form.delayUntilRecursion,
                        // 层级必须 ≥1：写回 0 等于把开关关掉，而开关本身还在"开"的位置
                        onValueChange = {
                            onEdit(form.copy(delayUntilRecursion = it.coerceAtLeast(1)))
                        },
                        label = stringResource(R.string.prompt_page_delay_until_recursion_level),
                        supportingText = stringResource(R.string.prompt_page_delay_until_recursion_level_desc),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // ---------- 预算与透传 ----------
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_ignore_budget)) },
                    description = { Text(stringResource(R.string.prompt_page_ignore_budget_desc)) },
                    tail = {
                        Switch(
                            checked = form.ignoreBudget,
                            onCheckedChange = { onEdit(form.copy(ignoreBudget = it)) }
                        )
                    }
                )

                OutlinedTextField(
                    value = form.automationId,
                    onValueChange = { onEdit(form.copy(automationId = it)) },
                    label = { Text(stringResource(R.string.prompt_page_automation_id)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                // displayIndex / displayPosition / triggers 照源仓库只在「分组设置」里批量改，
                // 条目编辑器不放（它们不参与关键词匹配，逐条改没有意义）。

                // ---------- 扫描范围 ----------
                Text(
                    stringResource(R.string.prompt_page_match_scope),
                    style = MaterialTheme.typography.titleSmall,
                )
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_match_persona)) },
                    tail = {
                        Switch(
                            checked = form.matchPersonaDescription,
                            onCheckedChange = { onEdit(form.copy(matchPersonaDescription = it)) }
                        )
                    }
                )
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_match_char_description)) },
                    tail = {
                        Switch(
                            checked = form.matchCharacterDescription,
                            onCheckedChange = { onEdit(form.copy(matchCharacterDescription = it)) }
                        )
                    }
                )
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_match_char_personality)) },
                    tail = {
                        Switch(
                            checked = form.matchCharacterPersonality,
                            onCheckedChange = { onEdit(form.copy(matchCharacterPersonality = it)) }
                        )
                    }
                )
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_match_char_depth_prompt)) },
                    tail = {
                        Switch(
                            checked = form.matchCharacterDepthPrompt,
                            onCheckedChange = { onEdit(form.copy(matchCharacterDepthPrompt = it)) }
                        )
                    }
                )
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_match_scenario)) },
                    tail = {
                        Switch(
                            checked = form.matchScenario,
                            onCheckedChange = { onEdit(form.copy(matchScenario = it)) }
                        )
                    }
                )
                FormItem(
                    label = { Text(stringResource(R.string.prompt_page_match_creator_notes)) },
                    tail = {
                        Switch(
                            checked = form.matchCreatorNotes,
                            onCheckedChange = { onEdit(form.copy(matchCreatorNotes = it)) }
                        )
                    }
                )

                // ---------- 注入角色与内容 ----------
                AnimatedVisibility(visible = form.position.usesStandaloneMessage()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            stringResource(R.string.prompt_page_injection_role),
                            style = MaterialTheme.typography.titleSmall
                        )
                        InjectionRoleSelector(
                            role = form.role,
                            onSelect = { onEdit(form.copy(role = it)) },
                            // 对话框底色和默认按钮底色一样，换一个能分开的
                            containerColor = MaterialTheme.colorScheme.surfaceBright,
                        )
                    }
                }

                WorldbookContentEditorField(
                    value = form.content,
                    onValueChange = { onEdit(form.copy(content = it)) },
                    entryTitle = form.name,
                )
                }
            }
        },
        confirmButton = {
            // 关键词 / 常驻 / 向量 至少占一个，否则条目永远不会触发（与源仓库同一条规则）
            val canSave = form.keywords.isNotEmpty() || form.constantActive || form.vectorized
            TextButton(onClick = onConfirm, enabled = canSave) {
                Text(stringResource(R.string.prompt_page_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.prompt_page_cancel))
            }
        }
    )
}

@Composable
private fun worldbookSelectiveLogicLabel(logic: SelectiveLogic): String = when (logic) {
    SelectiveLogic.AND_ANY -> stringResource(R.string.prompt_page_logic_and_any)
    SelectiveLogic.AND_ALL -> stringResource(R.string.prompt_page_logic_and_all)
    SelectiveLogic.NOT_ALL -> stringResource(R.string.prompt_page_logic_not_all)
    SelectiveLogic.NOT_ANY -> stringResource(R.string.prompt_page_logic_not_any)
    SelectiveLogic.OR_ANY -> stringResource(R.string.prompt_page_logic_or_any)
}

// ==================== 输入控件 ====================

/**
 * 注入内容输入区：顶部带「全屏编辑」快捷入口，内联支持多行滚动输入，
 * 点击全屏后打开铺满视口的大编辑页（含字数统计与防跳顶监听），便于编写长段世界书设定。
 */
@Composable
private fun WorldbookContentEditorField(
    value: String,
    onValueChange: (String) -> Unit,
    entryTitle: String = "",
    minHeightDp: Int = 160,
) {
    var showFullScreen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.prompt_page_injection_content),
                style = MaterialTheme.typography.titleSmall,
            )
            Surface(
                onClick = { showFullScreen = true },
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = HugeIcons.Fullscreen,
                        contentDescription = stringResource(R.string.text_area_fullscreen_edit),
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.text_area_fullscreen_edit),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(stringResource(R.string.prompt_page_injection_content)) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeightDp.dp, max = 240.dp),
            minLines = 5,
        )
    }

    if (showFullScreen) {
        WorldbookFullScreenContentDialog(
            initialValue = value,
            entryTitle = entryTitle,
            onDismiss = { showFullScreen = false },
            onSave = { updated ->
                onValueChange(updated)
                showFullScreen = false
            },
        )
    }
}

@Composable
private fun WorldbookFullScreenContentDialog(
    initialValue: String,
    entryTitle: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var editingText by remember(initialValue) { mutableStateOf(initialValue) }

    BasicAlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // Dialog 独立窗口收不到主题根部触摸事件，重新挂接防跳顶监听
        ProvideTextFieldFocusScrollFix {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .imePadding(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = HugeIcons.Cancel01,
                                contentDescription = stringResource(R.string.prompt_page_cancel),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                text = entryTitle.ifBlank { stringResource(R.string.prompt_page_injection_content) },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${stringResource(R.string.prompt_page_injection_content)} · ${editingText.length} 字",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Button(
                            onClick = { onSave(editingText) },
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Text(stringResource(R.string.text_area_save))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    TextField(
                        value = editingText,
                        onValueChange = { editingText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        placeholder = { Text(stringResource(R.string.prompt_page_injection_content)) },
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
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

/**
 * 整数输入框。内部保留原始文本，避免"输入 0 后前导零被吃掉""清空时立刻跳回 0"。
 */
@Composable
private fun WorldbookIntField(
    value: Int,
    onValueChange: (Int) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            val filtered = input.filter { it.isDigit() || it == '-' }
            text = filtered
            onValueChange(parseWorldbookIntOr(filtered, value))
        },
        label = { Text(label) },
        modifier = modifier,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        supportingText = supportingText?.let { { Text(it) } },
    )
}

/** 可空整数输入框（扫描深度）：留空 = 用全局默认。 */
@Composable
private fun WorldbookNullableIntField(
    value: Int?,
    onValueChange: (Int?) -> Unit,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    var text by remember(value) { mutableStateOf(formatWorldbookNullableInt(value)) }
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            val filtered = input.filter { it.isDigit() }
            text = filtered
            onValueChange(parseWorldbookNullableInt(filtered))
        },
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        modifier = modifier,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

/** 关键词编辑器：已有词做成可删的 chip，下面一行输入新词。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorldbookKeywordEditor(
    label: String,
    keywords: List<String>,
    onKeywordsChange: (List<String>) -> Unit,
) {
    var newKeyword by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        if (keywords.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                keywords.forEach { keyword ->
                    InputChip(
                        selected = false,
                        onClick = {},
                        label = { Text(keyword) },
                        trailingIcon = {
                            IconButton(
                                onClick = { onKeywordsChange(keywords - keyword) },
                                modifier = Modifier.size(16.dp)
                            ) {
                                Icon(HugeIcons.Cancel01, null, modifier = Modifier.size(12.dp))
                            }
                        }
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newKeyword,
                onValueChange = { newKeyword = it },
                label = { Text(stringResource(R.string.prompt_page_new_keyword)) },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
            IconButton(onClick = {
                if (newKeyword.isNotBlank()) {
                    onKeywordsChange(keywords + newKeyword.trim())
                    newKeyword = ""
                }
            }) {
                Icon(HugeIcons.Add01, stringResource(R.string.prompt_page_add))
            }
        }
    }
}
