package me.rerere.rikkahub.ui.pages.assistant.detail.taverncard

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Book01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.Tools
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.TavernBookEntry
import me.rerere.rikkahub.data.model.TavernEmbeddedBook
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.theme.CustomColors

/**
 * 内嵌世界书区块：书头 + 分组折叠 + 逐条编辑 + 组批量设置。
 *
 * 移植自源仓库 `TavernCharacterCard.kt:541-963`，**去掉**了 :614-840 那段
 * 「全局世界书参数」（`Settings.worldInfo*` × 9 + `InsertionStrategySelector`）：
 * 本仓库 `Settings` 还没有这些字段，本批约定不动 `Settings.kt` / `SettingsFields.kt`，
 * 整段跳过（源仓库那边本来也是 `settings != null && onSettingsUpdate != null` 才显示）。
 *
 * 另外加了「去世界书页」入口：卡里的 `character_book` 导入时会落成全局世界书
 * （`CardCharacterBookImporter`），真正被注入用的是那份，页面里给个跳转省得用户找。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmbeddedBookSection(
    book: TavernEmbeddedBook,
    onEntryUpdate: (TavernBookEntry) -> Unit,
    onOpenWorldBook: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var showEntries by rememberSaveable(book.name) { mutableStateOf(false) }
    var groupSettingsTarget by remember { mutableStateOf<Pair<String, List<TavernBookEntry>>?>(null) }

    Column(modifier = modifier) {
        CollapsibleHeader(
            expanded = showEntries,
            title = stringResource(R.string.tavern_book_title),
            onClick = { showEntries = !showEntries },
            trailing = {
                Spacer(Modifier.width(6.dp))
                Icon(
                    HugeIcons.Book01,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(
                        text = book.entries.size.toString(),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                if (book.name.isNotBlank()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "· ${book.name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
        )

        if (onOpenWorldBook != null) {
            TextButton(onClick = onOpenWorldBook) {
                Icon(HugeIcons.Book01, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.tavern_book_open_page), style = MaterialTheme.typography.labelSmall)
            }
        }

        CollapsibleContent(visible = showEntries) {
            Column(
                modifier = Modifier.padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val grouped = book.entries.groupBy { it.group }
                val namedGroups = grouped.filterKeys { it.isNotBlank() }
                val ungrouped = grouped[""] ?: emptyList()

                namedGroups.forEach { (groupName, groupEntries) ->
                    var groupExpanded by rememberSaveable(book.name, groupName) { mutableStateOf(false) }
                    Surface(
                        onClick = { groupExpanded = !groupExpanded },
                        color = CustomColors.listItemColors.containerColor,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FolderArrow(expanded = groupExpanded)
                            Icon(
                                HugeIcons.Folder01,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                groupName,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${groupEntries.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            IconButton(
                                onClick = { groupSettingsTarget = groupName to groupEntries },
                                modifier = Modifier.size(24.dp),
                            ) {
                                Icon(
                                    HugeIcons.Tools,
                                    contentDescription = stringResource(R.string.tavern_book_group_settings_action),
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    CollapsibleContent(visible = groupExpanded) {
                        Column(modifier = Modifier.padding(start = 8.dp, top = 2.dp)) {
                            groupEntries.forEach { entry ->
                                CollapsibleEntryCard(entry = entry, onUpdate = onEntryUpdate)
                            }
                        }
                    }
                }

                if (ungrouped.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.tavern_book_ungrouped),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                    ungrouped.forEach { entry ->
                        CollapsibleEntryCard(entry = entry, onUpdate = onEntryUpdate)
                    }
                }
            }
        }
    }

    groupSettingsTarget?.let { (groupName, entries) ->
        EmbeddedGroupSettingsDialog(
            groupName = groupName,
            entries = entries,
            onDismiss = { groupSettingsTarget = null },
            onConfirm = { newName, template ->
                entries.forEach { entry ->
                    onEntryUpdate(
                        entry.copy(
                            group = newName,
                            disable = template.disable,
                            probability = template.probability,
                            position = template.position,
                            priority = template.priority,
                            role = template.role,
                            constant = template.constant,
                            selective = template.selective,
                            selectiveLogic = template.selectiveLogic,
                            sticky = template.sticky,
                            cooldown = template.cooldown,
                            delay = template.delay,
                            depth = template.depth,
                            scanDepth = template.scanDepth,
                            caseSensitive = template.caseSensitive,
                            useRegex = template.useRegex,
                            matchWholeWords = template.matchWholeWords,
                            excludeRecursion = template.excludeRecursion,
                            preventRecursion = template.preventRecursion,
                            delayUntilRecursion = template.delayUntilRecursion,
                            useProbability = template.useProbability,
                            inclusionGroup = template.inclusionGroup,
                            useGroupScoring = template.useGroupScoring,
                            groupPriority = template.groupPriority,
                            automationId = template.automationId,
                            displayIndex = template.displayIndex,
                            displayPosition = template.displayPosition,
                            triggers = template.triggers,
                            matchPersonaDescription = template.matchPersonaDescription,
                            matchCharacterDescription = template.matchCharacterDescription,
                            matchCharacterPersonality = template.matchCharacterPersonality,
                            matchCharacterDepthPrompt = template.matchCharacterDepthPrompt,
                            matchScenario = template.matchScenario,
                            matchCreatorNotes = template.matchCreatorNotes,
                            ignoreBudget = template.ignoreBudget,
                            groupWeight = template.groupWeight,
                            groupOverride = template.groupOverride,
                        )
                    )
                }
                groupSettingsTarget = null
            },
        )
    }
}

@Composable
private fun FolderArrow(expanded: Boolean) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(200),
    )
    Icon(
        HugeIcons.ArrowRight01,
        contentDescription = null,
        modifier = Modifier
            .size(14.dp)
            .graphicsLayer { rotationZ = rotation },
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * 内嵌世界书「组设置」弹窗：把组内所有条目的**共有属性**一次改掉。
 * 源 :968-1348。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmbeddedGroupSettingsDialog(
    groupName: String,
    entries: List<TavernBookEntry>,
    onDismiss: () -> Unit,
    onConfirm: (String, TavernBookEntry) -> Unit,
) {
    val template = remember(entries) { entries.first() }
    var editGroupName by remember { mutableStateOf(groupName) }
    var enabled by remember { mutableStateOf(!template.disable) }
    var probability by remember { mutableStateOf(template.probability.toFloat()) }
    var position by remember { mutableStateOf(template.position) }
    var priority by remember { mutableStateOf(template.priority.toString()) }
    var sticky by remember { mutableStateOf(template.sticky.toString()) }
    var cooldown by remember { mutableStateOf(template.cooldown.toString()) }
    var delay by remember { mutableStateOf(template.delay.toString()) }
    var depth by remember { mutableStateOf(template.depth.toString()) }
    var scanDepth by remember { mutableStateOf(template.scanDepth?.toString() ?: "") }
    var groupWeight by remember { mutableStateOf(template.groupWeight.toString()) }
    var groupOverride by remember { mutableStateOf(template.groupOverride) }
    var constant by remember { mutableStateOf(template.constant) }
    var selective by remember { mutableStateOf(template.selective) }
    var useProbability by remember { mutableStateOf(template.useProbability) }
    var selectiveLogic by remember { mutableStateOf(template.selectiveLogic) }
    var caseSensitive by remember { mutableStateOf(template.caseSensitive) }
    var useRegex by remember { mutableStateOf(template.useRegex) }
    var matchWholeWords by remember { mutableStateOf(template.matchWholeWords) }
    var excludeRecursion by remember { mutableStateOf(template.excludeRecursion) }
    var preventRecursion by remember { mutableStateOf(template.preventRecursion) }
    var delayUntilRecursion by remember { mutableStateOf(template.delayUntilRecursion) }
    var inclusionGroupStr by remember { mutableStateOf(template.inclusionGroup) }
    var useGroupScoring by remember { mutableStateOf(template.useGroupScoring) }
    var groupPriority by remember { mutableStateOf(template.groupPriority) }
    var automationIdStr by remember { mutableStateOf(template.automationId) }
    var displayIndexStr by remember { mutableStateOf(template.displayIndex.toString()) }
    var displayPositionStr by remember { mutableStateOf(template.displayPosition.toString()) }
    var triggersStr by remember { mutableStateOf(template.triggers.joinToString(", ")) }
    var matchPersonaDescription by remember { mutableStateOf(template.matchPersonaDescription) }
    var matchCharacterDescription by remember { mutableStateOf(template.matchCharacterDescription) }
    var matchCharacterPersonality by remember { mutableStateOf(template.matchCharacterPersonality) }
    var matchCharacterDepthPrompt by remember { mutableStateOf(template.matchCharacterDepthPrompt) }
    var matchScenario by remember { mutableStateOf(template.matchScenario) }
    var matchCreatorNotes by remember { mutableStateOf(template.matchCreatorNotes) }
    var ignoreBudget by remember { mutableStateOf(template.ignoreBudget) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.tavern_book_group_settings, groupName),
                style = MaterialTheme.typography.titleMedium,
            )
            TavernTextField(
                value = editGroupName,
                onValueChange = { editGroupName = it },
                label = stringResource(R.string.tavern_entry_group),
                modifier = Modifier.fillMaxWidth(),
            )

            CardGroup {
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_enabled), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = enabled, onCheckedChange = { enabled = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_constant), style = MaterialTheme.typography.bodyMedium) },
                    supportingContent = {
                        Text(
                            stringResource(R.string.tavern_entry_constant_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = { Switch(checked = constant, onCheckedChange = { constant = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_keyword_trigger), style = MaterialTheme.typography.bodyMedium) },
                    supportingContent = {
                        Text(
                            stringResource(R.string.tavern_entry_vector_trigger_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = { Switch(checked = selective, onCheckedChange = { selective = it }) },
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                FieldCaption(stringResource(R.string.tavern_entry_probability), Modifier.weight(1f))
                Switch(checked = useProbability, onCheckedChange = { useProbability = it })
            }
            if (useProbability) {
                Text("${probability.toInt()}%", style = MaterialTheme.typography.labelMedium)
                Slider(value = probability, onValueChange = { probability = it }, valueRange = 0f..100f, steps = 99)
            }

            // 插入位置
            val positionLabels = listOf(
                stringResource(R.string.tavern_entry_pos_before_char),
                stringResource(R.string.tavern_entry_pos_after_char),
                stringResource(R.string.tavern_entry_pos_an_top),
                stringResource(R.string.tavern_entry_pos_an_bottom),
                stringResource(R.string.tavern_entry_pos_at_depth),
                stringResource(R.string.tavern_entry_pos_em_top),
                stringResource(R.string.tavern_entry_pos_em_bottom),
                stringResource(R.string.tavern_entry_pos_outlet),
            )
            CardGroup(title = { Text(stringResource(R.string.tavern_entry_insertion_position)) }) {
                positionLabels.forEachIndexed { index, label ->
                    item(
                        onClick = { position = index },
                        headlineContent = { Text(label, style = MaterialTheme.typography.bodyMedium) },
                        trailingContent = {
                            RadioButton(selected = position == index, onClick = { position = index })
                        },
                    )
                }
            }

            // 数值字段：两列一行
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_priority))
                    NumberInput(priority) { priority = it }
                }
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_depth))
                    NumberInput(depth) { depth = it }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_sticky))
                    NumberInput(sticky) { sticky = it }
                }
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_cooldown))
                    NumberInput(cooldown) { cooldown = it }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_scan_depth))
                    NumberInput(scanDepth) { scanDepth = it }
                }
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_group_weight))
                    NumberInput(groupWeight) { groupWeight = it }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_delay))
                    NumberInput(delay) { delay = it }
                }
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_display_index))
                    NumberInput(displayIndexStr) { displayIndexStr = it }
                }
            }

            CardGroup {
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_case_sensitive), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = caseSensitive, onCheckedChange = { caseSensitive = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_use_regex), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = useRegex, onCheckedChange = { useRegex = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_group_override), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = groupOverride, onCheckedChange = { groupOverride = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_match_whole_words), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = matchWholeWords, onCheckedChange = { matchWholeWords = it }) },
                )
            }

            val logicLabels = listOf(
                stringResource(R.string.tavern_entry_logic_and_any) to 0,
                stringResource(R.string.tavern_entry_logic_and_all) to 3,
                stringResource(R.string.tavern_entry_logic_not_all) to 1,
                stringResource(R.string.tavern_entry_logic_not_any) to 2,
            )
            CardGroup(title = { Text(stringResource(R.string.tavern_entry_selective_logic)) }) {
                logicLabels.forEach { (label, value) ->
                    item(
                        onClick = { selectiveLogic = value },
                        headlineContent = { Text(label, style = MaterialTheme.typography.bodyMedium) },
                        trailingContent = {
                            RadioButton(selected = selectiveLogic == value, onClick = { selectiveLogic = value })
                        },
                    )
                }
            }

            CardGroup(title = { Text(stringResource(R.string.tavern_entry_recursion_control)) }) {
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_exclude_recursion), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = excludeRecursion, onCheckedChange = { excludeRecursion = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_prevent_recursion), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = preventRecursion, onCheckedChange = { preventRecursion = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_delay_until_recursion), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = {
                        Switch(
                            checked = delayUntilRecursion > 0,
                            onCheckedChange = { delayUntilRecursion = if (it) 1 else 0 },
                        )
                    },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_ignore_budget), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = ignoreBudget, onCheckedChange = { ignoreBudget = it }) },
                )
            }
            if (delayUntilRecursion > 0) {
                TavernIntField(
                    value = delayUntilRecursion,
                    onValueChange = { if (it > 0) delayUntilRecursion = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.tavern_entry_delay_until_recursion_level),
                )
            }

            SectionTitle(stringResource(R.string.tavern_entry_official_advanced))
            CardGroup {
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_use_group_scoring), style = MaterialTheme.typography.bodyMedium) },
                    supportingContent = {
                        Text(
                            stringResource(R.string.tavern_entry_use_group_scoring_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = { Switch(checked = useGroupScoring, onCheckedChange = { useGroupScoring = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_group_priority), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = groupPriority, onCheckedChange = { groupPriority = it }) },
                )
            }
            TavernTextField(
                value = automationIdStr,
                onValueChange = { automationIdStr = it },
                label = stringResource(R.string.tavern_entry_automation_id),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_display_position))
                    NumberInput(displayPositionStr) { displayPositionStr = it }
                }
                Column(modifier = Modifier.weight(1f)) {
                    FieldCaption(stringResource(R.string.tavern_entry_inclusion_group))
                    TavernTextField(
                        value = inclusionGroupStr,
                        onValueChange = { inclusionGroupStr = it },
                        label = null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            TavernTextField(
                value = triggersStr,
                onValueChange = { triggersStr = it },
                label = stringResource(R.string.tavern_entry_triggers),
                modifier = Modifier.fillMaxWidth(),
            )

            SectionTitle(stringResource(R.string.tavern_entry_match_scope))
            CardGroup {
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_match_char_description), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = matchCharacterDescription, onCheckedChange = { matchCharacterDescription = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_match_char_personality), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = matchCharacterPersonality, onCheckedChange = { matchCharacterPersonality = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_match_char_depth_prompt), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = matchCharacterDepthPrompt, onCheckedChange = { matchCharacterDepthPrompt = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_match_scenario), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = matchScenario, onCheckedChange = { matchScenario = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_match_creator_notes), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = matchCreatorNotes, onCheckedChange = { matchCreatorNotes = it }) },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.tavern_entry_match_persona), style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Switch(checked = matchPersonaDescription, onCheckedChange = { matchPersonaDescription = it }) },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                TextButton(
                    onClick = {
                        onConfirm(
                            editGroupName,
                            template.copy(
                                disable = !enabled,
                                probability = probability.toInt(),
                                position = position,
                                priority = priority.toIntOrNull() ?: 100,
                                sticky = sticky.toIntOrNull() ?: 0,
                                cooldown = cooldown.toIntOrNull() ?: 0,
                                delay = delay.toIntOrNull() ?: 0,
                                depth = depth.toIntOrNull() ?: 4,
                                scanDepth = scanDepth.toIntOrNull(),
                                groupWeight = groupWeight.toIntOrNull() ?: 100,
                                groupOverride = groupOverride,
                                constant = constant,
                                selective = selective,
                                useProbability = useProbability,
                                selectiveLogic = selectiveLogic,
                                caseSensitive = caseSensitive,
                                useRegex = useRegex,
                                matchWholeWords = matchWholeWords,
                                excludeRecursion = excludeRecursion,
                                preventRecursion = preventRecursion,
                                delayUntilRecursion = delayUntilRecursion,
                                inclusionGroup = inclusionGroupStr.trim(),
                                useGroupScoring = useGroupScoring,
                                groupPriority = groupPriority,
                                automationId = automationIdStr.trim(),
                                displayIndex = displayIndexStr.toIntOrNull() ?: 0,
                                displayPosition = displayPositionStr.toIntOrNull() ?: 0,
                                triggers = triggersStr.split(",").map { it.trim() }.filter { it.isNotBlank() },
                                matchPersonaDescription = matchPersonaDescription,
                                matchCharacterDescription = matchCharacterDescription,
                                matchCharacterPersonality = matchCharacterPersonality,
                                matchCharacterDepthPrompt = matchCharacterDepthPrompt,
                                matchScenario = matchScenario,
                                matchCreatorNotes = matchCreatorNotes,
                                ignoreBudget = ignoreBudget,
                            ),
                        )
                    },
                ) {
                    Text(stringResource(R.string.tavern_book_apply_to_entries, entries.size))
                }
            }
        }
    }
}

/** 只有数字的输入框（组设置里的数值项）。 */
@Composable
private fun NumberInput(value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { input -> if (input.all(Char::isDigit)) onValueChange(input) },
        textStyle = MaterialTheme.typography.bodySmall,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}
