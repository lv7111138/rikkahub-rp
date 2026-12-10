package me.rerere.rikkahub.ui.pages.assistant.detail.taverncard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.MusicNote03
import me.rerere.hugeicons.stroke.FileScript
import me.rerere.hugeicons.stroke.Video01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.card.TavernCardForm
import me.rerere.rikkahub.data.card.withAlternateGreetingAdded
import me.rerere.rikkahub.data.card.withAlternateGreetingRemoved
import me.rerere.rikkahub.data.card.withAlternateGreetingUpdated
import me.rerere.rikkahub.data.card.withAssetAdded
import me.rerere.rikkahub.data.card.withAssetRemoved
import me.rerere.rikkahub.data.card.withAssetUpdated
import me.rerere.rikkahub.data.card.withGroupOnlyGreetingAdded
import me.rerere.rikkahub.data.card.withGroupOnlyGreetingRemoved
import me.rerere.rikkahub.data.card.withGroupOnlyGreetingUpdated
import me.rerere.rikkahub.data.card.withTagsReplaced
import me.rerere.rikkahub.data.model.TavernAsset
import me.rerere.rikkahub.ui.components.ui.CardGroup

/**
 * 角色卡页里除了「内嵌世界书」之外的几个可编辑区块。
 *
 * 字段集合对着源仓库 `TavernCharacterCard.kt` 的 `FieldCardGroup` 与元数据区：
 * 角色信息 9 个字面字段、备选/群聊开场白（可增删改）、深度提示（prompt/depth/role）、
 * 标签、作者与版本、资源文件（assets）。
 *
 * 与源仓库的**一处刻意差别**：源仓库会隐藏空字段（`if (tav.systemPrompt.isNotBlank())`），
 * 于是「导入时没填的字段」在页面上根本没有入口，永远补不上。这里全部恒常显示，
 * 空的显示「未填写」，点开就能填。
 */

/** 角色信息：description / personality / scenario / first_mes / mes_example / 系统提示词 / PHI / 作者备注 / 角色名。 */
@Composable
fun CharacterCardInfoSection(
    form: TavernCardForm,
    onFormChange: (TavernCardForm) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fields = listOf(
        FieldSpec(
            label = stringResource(R.string.tavern_field_name),
            value = form.name,
            previewLines = 1,
            onSave = { onFormChange(form.copy(name = it)) },
        ),
        FieldSpec(
            label = stringResource(R.string.tavern_field_description),
            value = form.description,
            onSave = { onFormChange(form.copy(description = it)) },
        ),
        FieldSpec(
            label = stringResource(R.string.tavern_field_personality),
            value = form.personality,
            onSave = { onFormChange(form.copy(personality = it)) },
        ),
        FieldSpec(
            label = stringResource(R.string.tavern_field_scenario),
            value = form.scenario,
            onSave = { onFormChange(form.copy(scenario = it)) },
        ),
        FieldSpec(
            label = stringResource(R.string.tavern_field_first_message),
            value = form.firstMessage,
            previewLines = 1,
            onSave = { onFormChange(form.copy(firstMessage = it)) },
        ),
        FieldSpec(
            label = stringResource(R.string.tavern_field_mes_example),
            value = form.mesExample,
            onSave = { onFormChange(form.copy(mesExample = it)) },
        ),
        FieldSpec(
            label = stringResource(R.string.tavern_field_system_prompt),
            value = form.systemPrompt,
            onSave = { onFormChange(form.copy(systemPrompt = it)) },
        ),
        FieldSpec(
            label = stringResource(R.string.tavern_field_phi),
            value = form.postHistoryInstructions,
            onSave = { onFormChange(form.copy(postHistoryInstructions = it)) },
        ),
        FieldSpec(
            label = stringResource(R.string.tavern_field_creator_notes),
            value = form.creatorNotes,
            onSave = { onFormChange(form.copy(creatorNotes = it)) },
        ),
    )
    FieldCardGroup(
        title = stringResource(R.string.tavern_group_char_info),
        fields = fields,
        modifier = modifier,
    )
}

/** 开场白编辑目标：备选（alternate）或群聊专用（group_only）。 */
private data class GreetingTarget(
    val groupOnly: Boolean,
    /** null = 新增 */
    val index: Int?,
)

/**
 * 备选开场白 / 群聊开场白：增删改齐全。
 *
 * 源仓库只支持「点开改文本」（`FieldCardGroup` 的 G1/G2… 行），没有增删；
 * 这里补上新增与删除——`alternate_greetings` 是数组，页面上必须能改数组长度。
 */
@Composable
fun GreetingsSection(
    form: TavernCardForm,
    onFormChange: (TavernCardForm) -> Unit,
    modifier: Modifier = Modifier,
) {
    var target by remember { mutableStateOf<GreetingTarget?>(null) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CardGroup(title = { Text(stringResource(R.string.tavern_greeting_alternate_title)) }) {
            form.alternateGreetings.forEachIndexed { index, greeting ->
                item(
                    onClick = { target = GreetingTarget(groupOnly = false, index = index) },
                    headlineContent = {
                        Text(
                            text = stringResource(R.string.tavern_greeting_number, index + 1),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                    supportingContent = { GreetingPreview(greeting) },
                    trailingContent = {
                        IconButton(onClick = { onFormChange(form.withAlternateGreetingRemoved(index)) }) {
                            Icon(
                                HugeIcons.Delete01,
                                contentDescription = stringResource(R.string.tavern_greeting_delete),
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                )
            }
            item(
                onClick = { target = GreetingTarget(groupOnly = false, index = null) },
                leadingContent = {
                    Icon(
                        HugeIcons.Add01,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                headlineContent = { Text(stringResource(R.string.tavern_greeting_add), style = MaterialTheme.typography.labelLarge) },
            )
        }

        CardGroup(title = { Text(stringResource(R.string.tavern_greeting_group_only_title)) }) {
            form.groupOnlyGreetings.forEachIndexed { index, greeting ->
                item(
                    onClick = { target = GreetingTarget(groupOnly = true, index = index) },
                    headlineContent = {
                        Text(
                            text = stringResource(R.string.tavern_greeting_number, index + 1),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                    supportingContent = { GreetingPreview(greeting) },
                    trailingContent = {
                        IconButton(onClick = { onFormChange(form.withGroupOnlyGreetingRemoved(index)) }) {
                            Icon(
                                HugeIcons.Delete01,
                                contentDescription = stringResource(R.string.tavern_greeting_delete),
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                )
            }
            item(
                onClick = { target = GreetingTarget(groupOnly = true, index = null) },
                leadingContent = {
                    Icon(
                        HugeIcons.Add01,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                headlineContent = { Text(stringResource(R.string.tavern_greeting_add), style = MaterialTheme.typography.labelLarge) },
            )
        }
    }

    target?.let { editing ->
        val existing = when {
            editing.groupOnly && editing.index != null -> form.groupOnlyGreetings.getOrNull(editing.index)
            !editing.groupOnly && editing.index != null -> form.alternateGreetings.getOrNull(editing.index)
            else -> null
        }
        GreetingEditDialog(
            initial = existing ?: "",
            onDismiss = { target = null },
            onConfirm = { text ->
                onFormChange(
                    when {
                        editing.groupOnly && editing.index != null -> form.withGroupOnlyGreetingUpdated(editing.index, text)
                        editing.groupOnly -> form.withGroupOnlyGreetingAdded(text)
                        editing.index != null -> form.withAlternateGreetingUpdated(editing.index, text)
                        else -> form.withAlternateGreetingAdded(text)
                    }
                )
                target = null
            },
        )
    }
}

@Composable
private fun GreetingPreview(text: String) {
    Text(
        text = text.lineSequence().firstOrNull().orEmpty().ifBlank {
            stringResource(R.string.tavern_card_field_empty)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun GreetingEditDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tavern_greeting_edit)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium,
                minLines = 6,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) { Text(stringResource(R.string.tavern_card_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** 深度提示：prompt / depth / role（官方 `extensions.depth_prompt`）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DepthPromptSection(
    form: TavernCardForm,
    onFormChange: (TavernCardForm) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CardGroup(title = { Text(stringResource(R.string.tavern_group_depth_prompt)) }) {
            formItem(
                headlineContent = { Text(stringResource(R.string.tavern_depth_prompt_text)) },
                supportingContent = { Text(stringResource(R.string.tavern_depth_prompt_hint)) },
            ) {
                OutlinedTextField(
                    value = form.depthPrompt,
                    onValueChange = { onFormChange(form.copy(depthPrompt = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodySmall,
                    minLines = 3,
                )
            }
            formItem(
                headlineContent = { Text(stringResource(R.string.tavern_depth_prompt_depth)) },
                supportingContent = { Text(stringResource(R.string.tavern_depth_prompt_depth_hint)) },
            ) {
                TavernIntField(
                    value = form.depthPromptDepth,
                    onValueChange = { onFormChange(form.copy(depthPromptDepth = it)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            formItem(
                headlineContent = { Text(stringResource(R.string.tavern_depth_prompt_role)) },
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TavernCardForm.DEPTH_ROLES.forEach { role ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = form.depthPromptRole == role,
                                onClick = { onFormChange(form.copy(depthPromptRole = role)) },
                            )
                            Text(
                                text = when (role) {
                                    TavernCardForm.DEPTH_ROLE_USER -> stringResource(R.string.tavern_role_user)
                                    TavernCardForm.DEPTH_ROLE_ASSISTANT -> stringResource(R.string.tavern_role_assistant)
                                    else -> stringResource(R.string.tavern_role_system)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 标签：逗号分隔输入 → 列表，导出时按数组写到 `tags`。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagsSection(
    form: TavernCardForm,
    onFormChange: (TavernCardForm) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.tavern_field_tags)) }) {
        formItem(
            supportingContent = { Text(stringResource(R.string.tavern_tags_hint)) },
            headlineContent = { Text(stringResource(R.string.tavern_field_tags)) },
        ) {
            var text by remember(form.tags) { mutableStateOf(TavernCardForm.joinList(form.tags)) }
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    onFormChange(form.withTagsReplaced(it))
                },
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium,
                singleLine = true,
            )
        }
        if (form.tags.isNotEmpty()) {
            item(
                headlineContent = {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        form.tags.forEach { tag ->
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
            )
        }
    }
}

/** 元数据：作者 / 版本 / 扩展字段数 / 资源数（作者与版本可编辑）。 */
@Composable
fun MetaSection(
    form: TavernCardForm,
    extensionsCount: Int,
    onFormChange: (TavernCardForm) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.tavern_group_meta)) }) {
        formItem(
            headlineContent = { Text(stringResource(R.string.tavern_card_author)) },
        ) {
            TavernTextField(
                value = form.creator,
                onValueChange = { onFormChange(form.copy(creator = it)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        formItem(
            headlineContent = { Text(stringResource(R.string.tavern_card_version)) },
        ) {
            TavernTextField(
                value = form.characterVersion,
                onValueChange = { onFormChange(form.copy(characterVersion = it)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (extensionsCount > 0) {
            item(
                headlineContent = { Text(stringResource(R.string.tavern_card_extensions)) },
                supportingContent = {
                    Text(stringResource(R.string.tavern_card_extensions_count, extensionsCount))
                },
            )
        }
        item(
            headlineContent = { Text(stringResource(R.string.tavern_card_assets)) },
            supportingContent = { Text(stringResource(R.string.tavern_card_assets_count, form.assets.size)) },
        )
    }
}

/**
 * 资源文件（assets）：列表 + 增删改。
 *
 * 源仓库只读展示（:347-399）。`assets` 是 V3 spec 的数组字段，页面上不给编辑就没法建卡，
 * 所以这里补上编辑：类型 / 名称 / URI / 扩展名。
 */
@Composable
fun AssetsSection(
    form: TavernCardForm,
    onFormChange: (TavernCardForm) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf<Int?>(null) }
    var creating by remember { mutableStateOf(false) }

    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.tavern_card_assets)) }) {
        form.assets.forEachIndexed { index, asset ->
            item(
                onClick = { editing = index },
                leadingContent = {
                    Icon(
                        imageVector = when (asset.type.lowercase()) {
                            "image" -> HugeIcons.Image02
                            "audio" -> HugeIcons.MusicNote03
                            "video" -> HugeIcons.Video01
                            else -> HugeIcons.File02
                        },
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                headlineContent = {
                    Text(
                        text = asset.name.ifBlank {
                            asset.type.ifBlank { stringResource(R.string.tavern_asset_unnamed) }
                        },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                supportingContent = {
                    val typeLabel = stringResource(R.string.tavern_asset_type)
                    val extLabel = stringResource(R.string.tavern_asset_ext)
                    val detail = buildList {
                        add("$typeLabel: ${asset.type.ifBlank { "-" }}")
                        add("$extLabel: ${asset.ext.ifBlank { "-" }}")
                        asset.uri.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                    Text(
                        text = detail.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    IconButton(onClick = { onFormChange(form.withAssetRemoved(index)) }) {
                        Icon(
                            HugeIcons.Delete01,
                            contentDescription = stringResource(R.string.tavern_asset_delete),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        }
        item(
            onClick = { creating = true },
            leadingContent = {
                Icon(
                    HugeIcons.Add01,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            headlineContent = { Text(stringResource(R.string.tavern_asset_add), style = MaterialTheme.typography.labelLarge) },
        )
    }

    if (creating) {
        AssetEditDialog(
            initial = TavernAsset(),
            isNew = true,
            onDismiss = { creating = false },
            onConfirm = { asset ->
                onFormChange(form.withAssetAdded(asset))
                creating = false
            },
        )
    }
    editing?.let { index ->
        form.assets.getOrNull(index)?.let { asset ->
            AssetEditDialog(
                initial = asset,
                isNew = false,
                onDismiss = { editing = null },
                onConfirm = { updated ->
                    onFormChange(form.withAssetUpdated(index, updated))
                    editing = null
                },
            )
        }
    }
}

@Composable
private fun AssetEditDialog(
    initial: TavernAsset,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (TavernAsset) -> Unit,
) {
    var type by remember { mutableStateOf(initial.type) }
    var name by remember { mutableStateOf(initial.name) }
    var uri by remember { mutableStateOf(initial.uri) }
    var ext by remember { mutableStateOf(initial.ext) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (isNew) R.string.tavern_asset_add else R.string.tavern_asset_edit
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TavernTextField(
                    value = type,
                    onValueChange = { type = it },
                    label = stringResource(R.string.tavern_asset_type),
                    modifier = Modifier.fillMaxWidth(),
                )
                TavernTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.tavern_asset_name),
                    modifier = Modifier.fillMaxWidth(),
                )
                TavernTextField(
                    value = uri,
                    onValueChange = { uri = it },
                    label = stringResource(R.string.tavern_asset_uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                TavernTextField(
                    value = ext,
                    onValueChange = { ext = it },
                    label = stringResource(R.string.tavern_asset_ext),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        TavernAsset(
                            type = type.trim(),
                            name = name.trim(),
                            uri = uri.trim(),
                            ext = ext.trim(),
                        )
                    )
                },
            ) { Text(stringResource(R.string.tavern_card_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * 角色卡自带正则（`extensions.regex_scripts`）：只读计数 + 跳转。
 *
 * 正则本身在导入时已经并进 `Assistant.regexes`（`TavernRegexScriptImporter`），
 * 卡页只负责告诉用户「这张卡带了几条」并给个入口。
 */
@Composable
fun RegexScriptsSection(
    count: Int,
    onOpenRegexPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier) {
        item(
            onClick = onOpenRegexPage,
            leadingContent = {
                Icon(
                    HugeIcons.FileScript,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            headlineContent = { Text(stringResource(R.string.tavern_card_regex)) },
            supportingContent = {
                Text(
                    if (count > 0) {
                        stringResource(R.string.tavern_card_regex_count, count)
                    } else {
                        stringResource(R.string.tavern_card_regex_empty)
                    }
                )
            },
        )
    }
}

/** 空态提示（没有角色卡数据时整页只剩它）。 */
@Composable
fun EmptyCardHint(modifier: Modifier = Modifier) {
    CardGroup(modifier = modifier) {
        item(
            headlineContent = { Text(stringResource(R.string.tavern_card_empty_title)) },
            supportingContent = { Text(stringResource(R.string.tavern_card_empty_desc)) },
        )
    }
}


