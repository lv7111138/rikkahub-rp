package me.rerere.rikkahub.ui.pages.assistant.detail.taverncard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue

/**
 * 角色卡页的「积木」—— 移植自源仓库 `TavernCharacterCard.kt:406-539` 的四个私有组件：
 * `IconStatBadge` / `SectionTitle` / `FieldSpec` / `FieldCardGroup`。
 *
 * 为什么单独一个文件：这些组件只服务角色卡页，放进 `ui/components/ui` 会变成共享组件，
 * 和别的移植线撞车（本批约定：新组件一律留在自己的文件里）。
 */

/** 头部统计徽章：有内容 = primaryContainer，无内容 = 灰。源 :406-449。 */
@Composable
fun IconStatBadge(
    icon: ImageVector,
    active: Boolean,
    count: Int? = null,
    modifier: Modifier = Modifier,
) {
    val tint = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    }
    val bgColor = if (active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    }
    val contentColor = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    }

    Surface(shape = RoundedCornerShape(4.dp), color = bgColor, modifier = modifier) {
        Row(
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = tint,
            )
            if (count != null) {
                Text(text = count.toString(), style = MaterialTheme.typography.labelSmall, color = contentColor)
            }
        }
    }
}

/** 分组小标题。源 :451-462。 */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 4.dp),
    )
}

/** 一行可编辑字段。源 :464-469。 */
data class FieldSpec(
    val label: String,
    val value: String,
    val previewLines: Int = 2,
    val onSave: (String) -> Unit,
)

/**
 * 可编辑字段分组卡：点整行展开成输入框，**收起时**才保存（值没变就不写）。
 * 源 :471-539。
 *
 * 两点必须保留：
 * - key 用「标签 + 当前值」，外部保存后值变了才重置本地编辑态，否则编辑框内容会被冲掉；
 * - 只有收起那一刻比较 `text != value`，避免每敲一个字都写一次 DataStore。
 */
@Composable
fun FieldCardGroup(
    title: String,
    fields: List<FieldSpec>,
    modifier: Modifier = Modifier,
) {
    val stateKey = fields.map { it.label to it.value }
    val expandedKeys = remember(stateKey) { mutableStateMapOf<String, Boolean>() }
    val editTexts = remember(stateKey) { mutableStateMapOf<String, String>() }

    CardGroup(modifier = modifier, title = { Text(title) }) {
        fields.forEach { field ->
            item(
                onClick = {
                    if (expandedKeys[field.label] == true) {
                        expandedKeys[field.label] = false
                        val text = editTexts[field.label] ?: field.value
                        if (text != field.value) field.onSave(text)
                    } else {
                        expandedKeys[field.label] = true
                    }
                },
                headlineContent = {
                    Text(text = field.label, style = MaterialTheme.typography.labelLarge)
                },
                supportingContent = {
                    if (expandedKeys[field.label] == true) {
                        OutlinedTextField(
                            value = editTexts.getOrPut(field.label) { field.value },
                            onValueChange = { editTexts[field.label] = it },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = MaterialTheme.typography.bodySmall,
                            minLines = 3,
                        )
                    } else {
                        Text(
                            text = previewOf(field),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = field.previewLines,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                trailingContent = {
                    val rotation by animateFloatAsState(
                        targetValue = if (expandedKeys[field.label] == true) 90f else 0f,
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
                },
            )
        }
    }
}

/** 折叠态预览：空值给「未填写」，长文本按行截断并补省略号。源 :512-519。 */
@Composable
private fun previewOf(field: FieldSpec): String {
    if (field.value.isBlank()) return stringResource(R.string.tavern_card_field_empty)
    val head = field.value.lines().take(field.previewLines).joinToString("\n")
    return if (head.length < field.value.length) "$head…" else head
}

/**
 * 整数输入框（就地实现）。
 *
 * 源仓库用共享组件 `IntTextField`，本仓库没有；本批约定不新建共享组件，
 * 所以这里写一个页面私有的小封装：只收数字，空串时保留上一次的值不写回。
 */
@Composable
fun TavernIntField(
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            // 只允许数字（允许中间态空串，便于整段重输）
            if (input.isEmpty() || input.all(Char::isDigit)) {
                text = input
                input.toIntOrNull()?.let(onValueChange)
            }
        },
        modifier = modifier,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        label = label?.let { { Text(it) } },
    )
}

/** 可空整数输入框（`scan_depth` 未填 = 用全局默认）。 */
@Composable
fun TavernNullableIntField(
    value: Int?,
    onValueChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    var text by remember(value) { mutableStateOf(value?.toString() ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            if (input.isEmpty() || input.all(Char::isDigit)) {
                text = input
                onValueChange(input.toIntOrNull())
            }
        },
        modifier = modifier,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        label = label?.let { { Text(it) } },
    )
}

/** 小字段名（就地替代源里那些 `Text(label, labelSmall, onSurfaceVariant)`）。 */
@Composable
fun FieldCaption(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** 单行文本输入（作者 / 版本这类短字段）。 */
@Composable
fun TavernTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String? = null,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = label?.let { { Text(it) } },
        singleLine = singleLine,
        minLines = minLines,
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}

/** 数值标签（组设置里「概率 35%」那种）。 */
@Composable
fun ValueChip(text: String, modifier: Modifier = Modifier) {
    CardGroupValue(text = text, modifier = modifier)
}

/** 可折叠区块标题（内嵌世界书头、高级设置头都用它）。 */
@Composable
fun CollapsibleHeader(
    expanded: Boolean,
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(200),
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            HugeIcons.ArrowRight01,
            contentDescription = null,
            modifier = Modifier
                .size(14.dp)
                .graphicsLayer { rotationZ = rotation },
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Text(text = title, style = MaterialTheme.typography.labelMedium)
        trailing?.invoke()
    }
}

/** 展开/收起动画容器（统一 200ms，与源一致）。 */
@Composable
fun CollapsibleContent(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(animationSpec = tween(200)) + fadeIn(tween(200)),
        exit = shrinkVertically(animationSpec = tween(200)) + fadeOut(tween(200)),
    ) {
        Column { content() }
    }
}
