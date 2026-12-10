package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.BookBookmark02
import me.rerere.hugeicons.stroke.BubbleChatSpark01
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.message.AdvisorCustomPromptSheet
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon

/**
 * 角色卡提示词页里的「参谋自定义提示词」卡片（本项目）。
 *
 * 与「设定摘要」一样绑定到单张角色卡（存进 `Assistant.beatAdvisorCustomPrompt` /
 * `Assistant.outlineAdvisorCustomPrompt`），不同角色卡各自独立。
 * 用户填写的内容拥有最高优先级，系统强制锁定的结构化注入格式与防错协议保留在代码内不可改。
 */
@Composable
fun AdvisorCustomPromptCard(
    assistant: Assistant,
    onUpdate: (Assistant) -> Unit,
) {
    var editingSlot by remember { mutableStateOf<AssistantAdvisorPromptSlot?>(null) }

    val containerColor = MaterialTheme.colorScheme.tertiaryContainer
    val contentColor = MaterialTheme.colorScheme.onTertiaryContainer

    CardGroup {
        AssistantAdvisorPromptSlot.entries.forEach { slot ->
            val current = slot.get(assistant)
            item(
                onClick = { editingSlot = slot },
                leadingContent = {
                    CardGroupIcon(
                        icon = slot.icon,
                        containerColor = containerColor,
                        contentColor = contentColor,
                    )
                },
                headlineContent = { Text(slot.title) },
                supportingContent = {
                    Text(
                        text = remember(current) {
                            current.trim().replace(AdvisorPromptWhitespace, " ").ifEmpty {
                                "未设置（仅对当前角色卡生效；填写后优先级最高）"
                            }
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    Icon(
                        imageVector = HugeIcons.ArrowRight01,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
    }

    editingSlot?.let { slot ->
        AdvisorCustomPromptSheet(
            title = slot.sheetTitle,
            placeholder = slot.placeholder,
            value = slot.get(assistant),
            assistantName = assistant.name,
            onSave = { value -> onUpdate(slot.set(assistant, value)) },
            onDismiss = { editingSlot = null },
        )
    }
}

private enum class AssistantAdvisorPromptSlot(
    val icon: ImageVector,
    val title: String,
    val sheetTitle: String,
    val placeholder: String,
    val get: (Assistant) -> String,
    val set: (Assistant, String) -> Assistant,
) {
    BEAT_ADVISOR(
        icon = HugeIcons.BubbleChatSpark01,
        title = "剧情参谋自定义提示词",
        sheetTitle = "剧情参谋 · 自定义提示词",
        placeholder = "例如：节奏放慢一点，多写人物之间的试探和心理拉扯；每段拆成 4~6 个节拍；不要写苦大仇深……（留空则完全使用内置默认规则）",
        get = { it.beatAdvisorCustomPrompt },
        set = { assistant, value -> assistant.copy(beatAdvisorCustomPrompt = value) },
    ),
    OUTLINE_ADVISOR(
        icon = HugeIcons.BookBookmark02,
        title = "大纲参谋自定义提示词",
        sheetTitle = "大纲参谋 · 自定义提示词",
        placeholder = "例如：整体偏轻松日常与修罗场，多设计贴近生活的误会与反转；不要虐主；每个阶段节奏可以紧凑一点……（留空则完全使用内置默认规则）",
        get = { it.outlineAdvisorCustomPrompt },
        set = { assistant, value -> assistant.copy(outlineAdvisorCustomPrompt = value) },
    ),
}

private val AdvisorPromptWhitespace = Regex("\\s+")
