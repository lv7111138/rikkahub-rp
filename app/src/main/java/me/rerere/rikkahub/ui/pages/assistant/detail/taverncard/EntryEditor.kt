package me.rerere.rikkahub.ui.pages.assistant.detail.taverncard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.TavernBookEntry
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.theme.CustomColors

/**
 * 内嵌世界书的**单条编辑器**：`CollapsibleEntryCard` + `EntryEditor`。
 *
 * 逐字段移植自源仓库 `ui/pages/assistant/detail/TavernCharacterCard.kt:1350-1927`：
 * - 收起态 = 预览（触发词 / 概率 / 常驻 / 分组 / 内容摘要）；
 * - 展开态 = 38 个字段的本地状态（`remember(entry.id)`），**只有点「保存修改」才写回**；
 * - 高级设置再折一层（触发控制 / 插入控制 / 官方高级字段 / 扫描范围）。
 *
 * 三处结构性提醒（源仓库注释里也写了，这里保留）：
 * 1. `position` / `selectiveLogic` 用的是**官方数字枚举**（`TavernBookEntry`），
 *    不要「顺手」换成 `RegexInjection` 那套 `InjectionPosition`——那是另一份数据；
 * 2. `position = 7` 是出口（Outlet），本仓库注入器不实现，界面上保留「暂不支持」标注；
 * 3. 概率开关 `useProbability` 是**即时写回**（`onUpdate`），而 `probability` 走保存按钮，
 *    源仓库就是这个混搭行为，保持一致以免用户习惯被打断。
 */
@Composable
fun CollapsibleEntryCard(
    entry: TavernBookEntry,
    onUpdate: (TavernBookEntry) -> Unit,
) {
    var expanded by remember(entry.id) { mutableStateOf(false) }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (expanded) Modifier else Modifier.clickable { expanded = true }),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = CustomColors.listItemColors.containerColor),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
            if (!expanded) {
                EntrySummary(entry = entry, onOpen = { expanded = true })
            } else {
                EntryEditor(entry = entry, onUpdate = onUpdate, onCollapse = { expanded = false })
            }
        }
    }
}

/** 收起态预览。源 :1371-1428。 */
@Composable
private fun EntrySummary(entry: TavernBookEntry, onOpen: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.keys.take(4).joinToString(" · ")
                    .let { if (entry.keys.size > 4) "$it +${entry.keys.size - 4}" else it }
                    .ifBlank { stringResource(R.string.tavern_entry_no_keywords) },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.padding(top = 2.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "P${entry.probability}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = if (entry.constant) {
                        stringResource(R.string.tavern_entry_constant)
                    } else {
                        stringResource(R.string.tavern_entry_trigger_preview)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
                if (entry.group.isNotBlank()) {
                    Text(
                        text = entry.group,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            if (entry.content.isNotBlank()) {
                Text(
                    text = entry.content.replace("\n", " ").take(60)
                        .let { if (it.length < entry.content.length) "$it…" else it },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        IconButton(onClick = onOpen, modifier = Modifier.size(24.dp)) {
            Icon(
                HugeIcons.ArrowRight01,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 展开态全字段编辑。源 :1438-1927。
 *
 * 38 个 `remember(entry.id)`：key 用 id，避免外部 `onUpdate` 后本地输入被重置。
 */
@Composable
private fun EntryEditor(
    entry: TavernBookEntry,
    onUpdate: (TavernBookEntry) -> Unit,
    onCollapse: () -> Unit,
) {
    var enabled by remember(entry.id) { mutableStateOf(!entry.disable) }
    var content by remember(entry.id) { mutableStateOf(entry.content) }
    var probability by remember(entry.id) { mutableStateOf(entry.probability.toFloat()) }
    var position by remember(entry.id) { mutableStateOf(entry.position) }
    var priority by remember(entry.id) { mutableStateOf(entry.priority.toString()) }
    var role by remember(entry.id) { mutableStateOf(entry.role) }
    var constant by remember(entry.id) { mutableStateOf(entry.constant) }
    var selective by remember(entry.id) { mutableStateOf(entry.selective) }
    var selectiveLogic by remember(entry.id) { mutableStateOf(entry.selectiveLogic) }
    var sticky by remember(entry.id) { mutableStateOf(entry.sticky.toString()) }
    var cooldown by remember(entry.id) { mutableStateOf(entry.cooldown.toString()) }
    var delay by remember(entry.id) { mutableStateOf(entry.delay.toString()) }
    var depth by remember(entry.id) { mutableStateOf(entry.depth.toString()) }
    var caseSensitive by remember(entry.id) { mutableStateOf(entry.caseSensitive) }
    var useRegex by remember(entry.id) { mutableStateOf(entry.useRegex) }
    var matchWholeWords by remember(entry.id) { mutableStateOf(entry.matchWholeWords) }
    var excludeRecursion by remember(entry.id) { mutableStateOf(entry.excludeRecursion) }
    var preventRecursion by remember(entry.id) { mutableStateOf(entry.preventRecursion) }
    var delayUntilRecursion by remember(entry.id) { mutableStateOf(entry.delayUntilRecursion) }
    var groupStr by remember(entry.id) { mutableStateOf(entry.group) }
    var groupWeight by remember(entry.id) { mutableStateOf(entry.groupWeight.toString()) }
    var groupOverride by remember(entry.id) { mutableStateOf(entry.groupOverride) }
    var groupPriority by remember(entry.id) { mutableStateOf(entry.groupPriority) }
    var scanDepthStr by remember(entry.id) { mutableStateOf(entry.scanDepth?.toString() ?: "") }
    var keysStr by remember(entry.id) { mutableStateOf(entry.keys.joinToString(", ")) }
    var secondaryKeysStr by remember(entry.id) { mutableStateOf(entry.secondaryKeys.joinToString(", ")) }
    var commentStr by remember(entry.id) { mutableStateOf(entry.comment) }
    var inclusionGroupStr by remember(entry.id) { mutableStateOf(entry.inclusionGroup) }
    var useGroupScoring by remember(entry.id) { mutableStateOf(entry.useGroupScoring) }
    var automationIdStr by remember(entry.id) { mutableStateOf(entry.automationId) }
    var displayIndexStr by remember(entry.id) { mutableStateOf(entry.displayIndex.toString()) }
    var displayPositionStr by remember(entry.id) { mutableStateOf(entry.displayPosition.toString()) }
    var triggersStr by remember(entry.id) { mutableStateOf(entry.triggers.joinToString(", ")) }
    var outletNameStr by remember(entry.id) { mutableStateOf(entry.outletName) }
    var matchPersonaDescription by remember(entry.id) { mutableStateOf(entry.matchPersonaDescription) }
    var matchCharacterDescription by remember(entry.id) { mutableStateOf(entry.matchCharacterDescription) }
    var matchCharacterPersonality by remember(entry.id) { mutableStateOf(entry.matchCharacterPersonality) }
    var matchCharacterDepthPrompt by remember(entry.id) { mutableStateOf(entry.matchCharacterDepthPrompt) }
    var matchScenario by remember(entry.id) { mutableStateOf(entry.matchScenario) }
    var matchCreatorNotes by remember(entry.id) { mutableStateOf(entry.matchCreatorNotes) }
    var ignoreBudget by remember(entry.id) { mutableStateOf(entry.ignoreBudget) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 顶部：标题 + 收起
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = entry.keys.firstOrNull()
                    ?: entry.comment.ifBlank { "Entry #${entry.id}" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = onCollapse, modifier = Modifier.size(28.dp)) {
                Icon(
                    HugeIcons.ArrowRight01,
                    contentDescription = stringResource(R.string.tavern_entry_collapse),
                    modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = 90f },
                )
            }
        }

        // 状态开关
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

        TavernTextField(
            value = commentStr,
            onValueChange = { commentStr = it },
            label = stringResource(R.string.tavern_entry_name),
            modifier = Modifier.fillMaxWidth(),
        )
        TavernTextField(
            value = keysStr,
            onValueChange = { keysStr = it },
            label = stringResource(R.string.tavern_entry_keywords),
            modifier = Modifier.fillMaxWidth(),
        )
        if (selective) {
            TavernTextField(
                value = secondaryKeysStr,
                onValueChange = { secondaryKeysStr = it },
                label = stringResource(R.string.tavern_entry_secondary_keys),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // 概率：开关即时写回，数值走保存按钮（与源一致）
        Row(verticalAlignment = Alignment.CenterVertically) {
            FieldCaption(
                text = stringResource(R.string.tavern_entry_probability),
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = entry.useProbability,
                onCheckedChange = { onUpdate(entry.copy(useProbability = it)) },
            )
        }
        if (entry.useProbability) {
            Slider(
                value = probability,
                onValueChange = { probability = it },
                valueRange = 0f..100f,
                steps = 99,
            )
            Text("${probability.toInt()}%", style = MaterialTheme.typography.labelSmall)
        }

        // 插入位置（8 档，出口标注不支持）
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

        OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 200.dp),
            textStyle = MaterialTheme.typography.bodySmall,
            label = { Text(stringResource(R.string.tavern_entry_content)) },
        )

        // 高级设置
        var showAdvanced by remember(entry.id) { mutableStateOf(false) }
        CollapsibleHeader(
            expanded = showAdvanced,
            title = stringResource(
                if (showAdvanced) R.string.tavern_entry_advanced_collapse else R.string.tavern_entry_advanced_expand
            ),
            onClick = { showAdvanced = !showAdvanced },
        )
        if (showAdvanced) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.tavern_entry_trigger_control))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberColumn(Modifier.weight(1f), stringResource(R.string.tavern_entry_priority), priority) { priority = it }
                    NumberColumn(Modifier.weight(1f), stringResource(R.string.tavern_entry_depth), depth) { depth = it }
                    NumberColumn(Modifier.weight(1f), stringResource(R.string.tavern_entry_cooldown), cooldown) { cooldown = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    NumberColumn(Modifier.weight(1f), stringResource(R.string.tavern_entry_sticky), sticky) { sticky = it }
                    NumberColumn(Modifier.weight(1f), stringResource(R.string.tavern_entry_delay), delay) { delay = it }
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
                        headlineContent = { Text(stringResource(R.string.tavern_entry_match_whole_words), style = MaterialTheme.typography.bodyMedium) },
                        trailingContent = { Switch(checked = matchWholeWords, onCheckedChange = { matchWholeWords = it }) },
                    )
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
                        headlineContent = { Text(stringResource(R.string.tavern_entry_group_override), style = MaterialTheme.typography.bodyMedium) },
                        trailingContent = { Switch(checked = groupOverride, onCheckedChange = { groupOverride = it }) },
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

                SectionTitle(stringResource(R.string.tavern_entry_insert_control))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        FieldCaption(stringResource(R.string.tavern_entry_group))
                        TavernTextField(
                            value = groupStr,
                            onValueChange = { groupStr = it },
                            label = null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    NumberColumn(Modifier.weight(1f), stringResource(R.string.tavern_entry_group_weight), groupWeight) { groupWeight = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        FieldCaption(stringResource(R.string.tavern_entry_scan_depth))
                        TavernNullableIntField(
                            value = scanDepthStr.toIntOrNull(),
                            onValueChange = { scanDepthStr = it?.toString() ?: "" },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
                val roleLabels = listOf(
                    "system" to stringResource(R.string.tavern_role_system),
                    "user" to stringResource(R.string.tavern_role_user),
                    "assistant" to stringResource(R.string.tavern_role_assistant),
                )
                CardGroup(title = { Text(stringResource(R.string.tavern_entry_injection_role)) }) {
                    roleLabels.forEach { (value, label) ->
                        item(
                            onClick = { role = value },
                            headlineContent = { Text(label, style = MaterialTheme.typography.bodyMedium) },
                            trailingContent = {
                                RadioButton(selected = role == value, onClick = { role = value })
                            },
                        )
                    }
                }
                val logicLabels = listOf(
                    // 官方 world-info.js：0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL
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

                // 官方高级字段（自动化 ID 本 App 暂不执行，仅保留数据）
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
                FieldCaption(stringResource(R.string.tavern_entry_automation_id_desc))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberColumn(Modifier.weight(1f), stringResource(R.string.tavern_entry_display_index), displayIndexStr) { displayIndexStr = it }
                    NumberColumn(Modifier.weight(1f), stringResource(R.string.tavern_entry_display_position), displayPositionStr) { displayPositionStr = it }
                }
                TavernTextField(
                    value = triggersStr,
                    onValueChange = { triggersStr = it },
                    label = stringResource(R.string.tavern_entry_triggers),
                    modifier = Modifier.fillMaxWidth(),
                )
                FieldCaption(stringResource(R.string.tavern_entry_triggers_desc))
                TavernTextField(
                    value = outletNameStr,
                    onValueChange = { outletNameStr = it },
                    label = stringResource(R.string.tavern_entry_outlet_name),
                    modifier = Modifier.fillMaxWidth(),
                )
                CardGroup {
                    item(
                        headlineContent = { Text(stringResource(R.string.tavern_entry_ignore_budget), style = MaterialTheme.typography.bodyMedium) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.tavern_entry_ignore_budget_desc),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        trailingContent = { Switch(checked = ignoreBudget, onCheckedChange = { ignoreBudget = it }) },
                    )
                }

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
            }
        }

        // 保存（一次性提交，与源一致）
        TextButton(
            onClick = {
                onUpdate(
                    entry.copy(
                        disable = !enabled,
                        content = content,
                        probability = probability.toInt(),
                        position = position,
                        priority = priority.toIntOrNull() ?: 100,
                        role = role,
                        constant = constant,
                        selective = selective,
                        selectiveLogic = selectiveLogic,
                        sticky = sticky.toIntOrNull() ?: 0,
                        cooldown = cooldown.toIntOrNull() ?: 0,
                        delay = delay.toIntOrNull() ?: 0,
                        depth = depth.toIntOrNull() ?: 4,
                        scanDepth = scanDepthStr.toIntOrNull(),
                        caseSensitive = caseSensitive,
                        useRegex = useRegex,
                        matchWholeWords = matchWholeWords,
                        excludeRecursion = excludeRecursion,
                        preventRecursion = preventRecursion,
                        delayUntilRecursion = delayUntilRecursion,
                        group = groupStr,
                        groupWeight = groupWeight.toIntOrNull() ?: 100,
                        groupOverride = groupOverride,
                        groupPriority = groupPriority,
                        inclusionGroup = inclusionGroupStr.trim(),
                        useGroupScoring = useGroupScoring,
                        automationId = automationIdStr.trim(),
                        displayIndex = displayIndexStr.toIntOrNull() ?: 0,
                        displayPosition = displayPositionStr.toIntOrNull() ?: 0,
                        triggers = triggersStr.split(",").map { it.trim() }.filter { it.isNotBlank() },
                        outletName = outletNameStr.trim(),
                        matchPersonaDescription = matchPersonaDescription,
                        matchCharacterDescription = matchCharacterDescription,
                        matchCharacterPersonality = matchCharacterPersonality,
                        matchCharacterDepthPrompt = matchCharacterDepthPrompt,
                        matchScenario = matchScenario,
                        matchCreatorNotes = matchCreatorNotes,
                        ignoreBudget = ignoreBudget,
                        keys = keysStr.split(",").map { it.trim() }.filter { it.isNotBlank() },
                        secondaryKeys = secondaryKeysStr.split(",").map { it.trim() }.filter { it.isNotBlank() },
                        comment = commentStr,
                    )
                )
                onCollapse()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.tavern_entry_save_changes))
        }
    }
}

/** 一列「小标题 + 数字输入框」（就地替代源里的 `Text + OutlinedTextField` 堆叠）。 */
@Composable
private fun NumberColumn(
    modifier: Modifier = Modifier,
    caption: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    Column(modifier = modifier) {
        FieldCaption(caption)
        OutlinedTextField(
            value = value,
            onValueChange = { input -> if (input.all(Char::isDigit)) onValueChange(input) },
            textStyle = MaterialTheme.typography.bodySmall,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
