package me.rerere.rikkahub.ui.pages.assistant.detail.tavernregex

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.data.model.RegexValidation
import me.rerere.rikkahub.data.model.bothLayersActive
import me.rerere.rikkahub.data.model.runRegexPreview
import me.rerere.rikkahub.data.model.validateFindRegex
import me.rerere.rikkahub.data.model.withPromptOnly
import me.rerere.rikkahub.data.model.withVisualOnly
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.ui.components.RikkaConfirmDialog

/**
 * 正则条目卡（折叠式）——**本仓库自有实现**，从扩展规范 `AssistantPromptPage.kt:693-941`
 * 的 `AssistantRegexCard` 逐控件搬过来，并补上目标仓库缺的两块：
 *
 * 1. `promptOnly` 开关（酒馆三态层级里「只改发给 AI 的内容」那一态，引擎早就支持，界面一直没有入口）。
 *    与 `visualOnly` 互斥，规则见 `AssistantRegexLayers.kt`。
 * 2. 「测试这段正则」预览区：一个输入框 → 显示替换结果，纯本地跑 `AssistantRegexEngine`，
 *    不请求模型（源仓库条目卡没有这一块）。
 *
 * 为什么不直接复用 `AssistantPromptPage.kt` 里那张卡：那张是 `private` 且回调是
 * `(Assistant) -> Unit`（整卡写回），而这里的列表是「按助手分组」的子列表，
 * 需要 `(List<AssistantRegex>) -> Unit` 这种只回写正则列表的回调，避免把助手其它字段一起覆盖。
 * 改上游那张卡的可见性会让 `AssistantPromptPage.kt` 每次 rebase 都冲突，所以另起一份。
 *
 * `findRegex` 的 **实时校验**：输入非法正则时只在框下给红字，不抛异常、不阻塞输入
 * （源仓库同位置没有校验，输入 `([` 会静默失效）。
 */
@Composable
internal fun TavernRegexScriptCard(
    regex: AssistantRegex,
    regexes: List<AssistantRegex>,
    index: Int,
    count: Int,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onUpdate: (List<AssistantRegex>) -> Unit,
    onDuplicate: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
) {
    var showDeleteDialog by remember { mutableStateOf(false) }

    // 只替换这一条：其余条目保持顺序与内容不变
    fun update(updated: AssistantRegex) {
        onUpdate(regexes.map { if (it.id == updated.id) updated else it })
    }

    val validation = remember(regex.findRegex) { validateFindRegex(regex.findRegex) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = CustomColors.listItemColors.containerColor,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.large)
                    .clickable { onExpandedChange(!expanded) }
                    .padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val arrowRotation by animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                )
                Icon(
                    imageVector = HugeIcons.ArrowDown01,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .rotate(arrowRotation),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = regex.name.ifBlank { stringResource(R.string.extension_content_unnamed) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = regex.summaryLine(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = regex.enabled,
                    onCheckedChange = { enabled -> update(regex.copy(enabled = enabled)) },
                    modifier = Modifier.padding(start = 8.dp),
                )
                ItemActionMenu(
                    actions = buildList {
                        add(
                            ItemAction(
                                text = stringResource(R.string.tavern_regex_duplicate),
                                icon = HugeIcons.Copy01,
                            ) { onDuplicate() },
                        )
                        if (onMoveUp != null) {
                            add(
                                ItemAction(
                                    text = stringResource(R.string.tavern_regex_move_up),
                                    icon = HugeIcons.ArrowUp01,
                                    enabled = index > 0,
                                ) { onMoveUp() },
                            )
                        }
                        if (onMoveDown != null) {
                            add(
                                ItemAction(
                                    text = stringResource(R.string.tavern_regex_move_down),
                                    icon = HugeIcons.ArrowDown01,
                                    enabled = index < count - 1,
                                ) { onMoveDown() },
                            )
                        }
                        add(
                            ItemAction(
                                text = stringResource(R.string.delete),
                                icon = HugeIcons.Delete01,
                                destructive = true,
                            ) { showDeleteDialog = true },
                        )
                    },
                )
            }

            if (expanded) {
                Column(
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = regex.name,
                        onValueChange = { name -> update(regex.copy(name = name)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.assistant_page_regex_name)) },
                    )

                    OutlinedTextField(
                        value = regex.findRegex,
                        // 保留源仓库的 trim：正则尾部的空格几乎总是误输入
                        onValueChange = { findRegex -> update(regex.copy(findRegex = findRegex.trim())) },
                        modifier = Modifier.fillMaxWidth(),
                        // 正则可能是整段 HTML，限制行数避免无界增高
                        maxLines = 8,
                        isError = validation.isError,
                        label = { Text(stringResource(R.string.assistant_page_regex_find_regex)) },
                        placeholder = { Text("e.g., \\b\\w+@\\w+\\.\\w+\\b") },
                        supportingText = when (validation) {
                            is RegexValidation.Invalid -> {
                                { Text(stringResource(R.string.tavern_regex_invalid, validation.message)) }
                            }

                            is RegexValidation.Warning -> {
                                { Text(validation.message) }
                            }

                            else -> null
                        },
                    )

                    OutlinedTextField(
                        value = regex.replaceString,
                        onValueChange = { replaceString -> update(regex.copy(replaceString = replaceString)) },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 8,
                        label = { Text(stringResource(R.string.assistant_page_regex_replace_string)) },
                        placeholder = { Text("e.g., [EMAIL]") },
                    )

                    Text(
                        text = stringResource(R.string.assistant_page_regex_affecting_scopes),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistantAffectScope.entries.forEach { scope ->
                            val selected = scope in regex.affectingScope
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val newScopes = if (selected) {
                                        regex.affectingScope - scope
                                    } else {
                                        regex.affectingScope + scope
                                    }
                                    update(regex.copy(affectingScope = newScopes))
                                },
                                label = { Text(scope.label()) },
                                leadingIcon = if (selected) {
                                    {
                                        Icon(
                                            imageVector = HugeIcons.Tick01,
                                            contentDescription = null,
                                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                    if (regex.affectingScope.isEmpty()) {
                        Text(
                            text = stringResource(R.string.tavern_regex_scope_missing_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.assistant_page_regex_visual_only),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = regex.visualOnly,
                            onCheckedChange = { visualOnly -> update(regex.withVisualOnly(visualOnly)) },
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(
                            checked = regex.promptOnly,
                            onCheckedChange = { promptOnly -> update(regex.withPromptOnly(promptOnly)) },
                        )
                        Text(
                            text = stringResource(R.string.assistant_page_regex_prompt_only),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Text(
                        text = when {
                            regex.bothLayersActive -> stringResource(R.string.tavern_regex_layer_both)
                            regex.visualOnly -> stringResource(R.string.tavern_regex_layer_visual)
                            else -> stringResource(R.string.tavern_regex_layer_prompt)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    regex.depthRange()?.let { range ->
                        // 深度两仓库都没有编辑入口（只有导入会带进来），这里只做只读展示，
                        // 否则用户看到「导入了却不生效」无从判断。
                        Text(
                            text = stringResource(R.string.tavern_regex_depth_badge, range),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    RegexTester(regex = regex)
                }
            }
        }
    }

    RikkaConfirmDialog(
        show = showDeleteDialog,
        title = stringResource(R.string.confirm_delete),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            showDeleteDialog = false
            onUpdate(regexes.filterNot { it.id == regex.id })
        },
        onDismiss = { showDeleteDialog = false },
    ) {
        Text(stringResource(R.string.common_delete_confirm_message, regex.name))
    }
}

/**
 * 「测试这段正则」：示例文本 → 替换结果。纯本地，不请求模型。
 *
 * 走 [runRegexPreview]，与聊天里真正出稿用的是同一套编译/替换代码，
 * 所以这里看到的结果与关掉开关后的实际表现一致。
 */
@Composable
private fun RegexTester(regex: AssistantRegex) {
    var input by rememberSaveable(regex.id.toString()) { mutableStateOf("") }
    val preview = remember(regex, input) { runRegexPreview(regex, input) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.tavern_regex_test_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            label = { Text(stringResource(R.string.tavern_regex_test_input)) },
        )
        if (input.isEmpty()) {
            Text(
                text = stringResource(R.string.tavern_regex_test_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = stringResource(R.string.tavern_regex_test_output),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = preview.output,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetbrainsMono),
                )
            }
            val statusText = when {
                preview.error != null -> stringResource(R.string.tavern_regex_invalid, preview.error.orEmpty())
                preview.hasMatch -> stringResource(R.string.tavern_regex_test_matches, preview.matchCount)
                else -> stringResource(R.string.tavern_regex_test_no_match)
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (preview.error != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun AssistantAffectScope.label(): String = when (this) {
    AssistantAffectScope.USER -> stringResource(R.string.tavern_regex_scope_user)
    AssistantAffectScope.ASSISTANT -> stringResource(R.string.tavern_regex_scope_assistant)
}

/** 折叠行上的摘要：作用域 + 层级（+ 导入带来的深度）。 */
@Composable
private fun AssistantRegex.summaryLine(): String {
    val scopes = buildList {
        if (AssistantAffectScope.USER in affectingScope) add(stringResource(R.string.tavern_regex_scope_user))
        if (AssistantAffectScope.ASSISTANT in affectingScope) add(stringResource(R.string.tavern_regex_scope_assistant))
    }.joinToString(" + ").ifEmpty { stringResource(R.string.tavern_regex_scope_none) }
    val layer = when {
        bothLayersActive -> stringResource(R.string.tavern_regex_layer_both)
        visualOnly -> stringResource(R.string.tavern_regex_layer_visual)
        else -> stringResource(R.string.tavern_regex_layer_prompt)
    }
    return "$scopes · $layer"
}

/** `minDepth`–`maxDepth` 的展示文本；都为 0（= 不过滤）时返回 null。 */
private fun AssistantRegex.depthRange(): String? {
    if (minDepth <= 0 && maxDepth <= 0) return null
    return when {
        minDepth > 0 && maxDepth > 0 -> "$minDepth–$maxDepth"
        minDepth > 0 -> "≥$minDepth"
        else -> "≤$maxDepth"
    }
}
