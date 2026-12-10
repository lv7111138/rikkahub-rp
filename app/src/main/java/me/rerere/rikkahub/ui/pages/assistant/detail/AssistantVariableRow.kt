package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.variables.PromptVariableCatalog
import me.rerere.rikkahub.data.ai.variables.PromptVariableGroup
import me.rerere.rikkahub.ui.components.ui.Tag

/**
 * 提示词编辑页的「可用变量」区（本项目移植件）。
 *
 * 数据来自 [PromptVariableCatalog]（分组、只列真正会被替换的 key），
 * 这里只负责画成标签并回调 [onInsert]——插入位置由调用方
 * （`systemPromptValue.insertAtCursor(...)`）决定。
 *
 * **标签高度必须用上游的 [Tag] 组件**（`horizontal 6dp / vertical 1dp` + `labelSmall`）：
 * 早前自己用 Box 画胶囊（8×3 / 10×6 内边距 + secondaryContainer），比扩展规范那排明显高一截。
 * 另外只在胶囊里放 `{{key}}`，不要再塞中文说明——长说明会把胶囊撑成高椭圆。
 */
@Composable
fun AssistantVariableRow(
    onInsert: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = PromptVariableCatalog.groups
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.assistant_page_available_variables),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        groups.forEach { (group, variables) ->
            // 只有一组时不再重复打分组标题
            if (groups.size > 1 || group != PromptVariableGroup.PLACEHOLDER) {
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                variables.forEach { variable ->
                    Tag(onClick = { onInsert(variable.insertion) }) {
                        Text(variable.insertion)
                    }
                }
            }
        }
    }
}
