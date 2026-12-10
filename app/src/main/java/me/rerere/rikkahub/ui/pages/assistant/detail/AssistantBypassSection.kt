package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiBrain01
import me.rerere.hugeicons.stroke.AiLock
import me.rerere.hugeicons.stroke.AiSecurity01
import me.rerere.hugeicons.stroke.BubbleChatSpark01
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.Scissors
import me.rerere.hugeicons.stroke.ShieldCheck
import me.rerere.rikkahub.data.ai.AntiRouteShieldLevel
import me.rerere.rikkahub.data.ai.InputEscapeMode
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.ai.ModelField
import me.rerere.rikkahub.ui.components.ai.ModelListState
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.CardGroupScope
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.switchItem

private enum class RandomSnippetTierOption(val label: String, val level: AntiRouteShieldLevel) {
    TAIL_ONLY("只改尾部", AntiRouteShieldLevel.TAIL_ONLY),
    FULL("完整", AntiRouteShieldLevel.FULL),
}

private enum class BypassTargetScope(val label: String, val includeOracle: Boolean) {
    MAIN_ONLY("仅主模型", false),
    MAIN_AND_ORACLE("主模型 + 辅助模型", true),
}

private fun CardGroupScope.bypassScopeItem(
    includeOracle: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    val selected = if (includeOracle) BypassTargetScope.MAIN_AND_ORACLE else BypassTargetScope.MAIN_ONLY
    formItem(
        headlineContent = { Text("生效范围") },
    ) {
        ConnectedChoiceButtons(
            options = BypassTargetScope.entries,
            selected = selected,
            onSelect = { scope -> onSelect(scope.includeOracle) },
            modifier = Modifier.fillMaxWidth(),
        ) { option, _ ->
            Text(option.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * 功能类开关：行动选项与二次生成（本项目移植件）。
 *
 * 放在**助手 → 本地工具**页，单独成组，与原生工具及下方破限/绕审类开关视觉隔断。
 */
fun CardGroupScope.AssistantFeatureItems(
    assistant: Assistant,
    draftModelListState: ModelListState,
    onUpdate: (Assistant) -> Unit,
) {
    switchItem(
        checked = assistant.suggestionsEnabled,
        onCheckedChange = { enabled -> onUpdate(assistant.copy(suggestionsEnabled = enabled)) },
        leadingContent = {
            CardGroupIcon(icon = HugeIcons.BubbleChatSpark01)
        },
        supportingContent = {
            Text("让聊天模型在生成正文时顺带生成4个选项，不会产生多余请求次数")
        },
        headlineContent = { Text("行动选项") },
    )

    switchItem(
        checked = assistant.autoRewrite,
        onCheckedChange = { enabled -> onUpdate(assistant.copy(autoRewrite = enabled)) },
        leadingContent = {
            CardGroupIcon(icon = HugeIcons.Refresh03)
        },
        supportingContent = {
            Text("打开后会自动批评第一次生成的内容然后重写一版，能够提升输出质量")
        },
        headlineContent = { Text("自动二次生成") },
    )
    if (assistant.autoRewrite) {
        formItem(
            headlineContent = { Text("初稿模型") },
            supportingContent = {
                Text("第一次生成草稿时使用的模型；留空则与第二次生成一样，调用当前聊天窗口设置的模型")
            },
        ) {
            ModelField(
                model = draftModelListState.currentModel,
                onClick = { draftModelListState.open() },
                placeholder = "跟随当前聊天模型",
                onClear = if (assistant.autoRewriteDraftModelId != null) {
                    { onUpdate(assistant.copy(autoRewriteDraftModelId = null)) }
                } else {
                    null
                },
            )
        }
    }
}

/**
 * 逆向/绕审类开关（本项目移植件）。
 *
 * 放在**助手 → 本地工具**页独立成组，与上方功能类开关做视觉隔断。
 */
fun CardGroupScope.AssistantBypassItems(
    assistant: Assistant,
    onUpdate: (Assistant) -> Unit,
) {

    switchItem(
        checked = assistant.kunlunBypass,
        onCheckedChange = { enabled -> onUpdate(assistant.copy(kunlunBypass = enabled)) },
        leadingContent = {
            CardGroupIcon(icon = HugeIcons.AiSecurity01)
        },
        supportingContent = {
            Text("采用昆仑预设方案，将世界书、预设与对话历史封装进工具定义，外层仅保留系统提示词（开启后会破坏对应模型缓存命中）")
        },
        headlineContent = { Text("抗输入审") },
    )
    if (assistant.kunlunBypass) {
        bypassScopeItem(
            includeOracle = assistant.kunlunBypassForOracle,
            onSelect = { includeOracle ->
                onUpdate(assistant.copy(kunlunBypassForOracle = includeOracle))
            },
        )
    }

    switchItem(
        checked = assistant.gameContentTool,
        onCheckedChange = { enabled -> onUpdate(assistant.copy(gameContentTool = enabled)) },
        leadingContent = {
            CardGroupIcon(icon = HugeIcons.Scissors)
        },
        supportingContent = {
            Text("公益站同款抗截断")
        },
        headlineContent = { Text("抗截断") },
    )

    switchItem(
        checked = assistant.threeStageThinking,
        onCheckedChange = { enabled -> onUpdate(assistant.copy(threeStageThinking = enabled)) },
        leadingContent = {
            CardGroupIcon(icon = HugeIcons.AiBrain01)
        },
        supportingContent = {
            Text("开启可以卡掉4A的思维链，但是会改变写作方式")
        },
        headlineContent = { Text("三段式思考") },
    )

    val escapeMode = InputEscapeMode.parseEnabled(assistant.inputEscapeMode)
    val escapeEnabled = escapeMode != null
    switchItem(
        checked = escapeEnabled,
        onCheckedChange = { enabled ->
            val nextMode = if (enabled) {
                (escapeMode ?: InputEscapeMode.JSON_ESCAPE).name
            } else {
                ""
            }
            onUpdate(assistant.copy(inputEscapeMode = nextMode))
        },
        leadingContent = {
            CardGroupIcon(icon = HugeIcons.AiLock)
        },
        supportingContent = {
            Text("采用双马尾方案，502 / 道歉 / 撞外审时可开启，根据破限难度选择档位，除「整包转义」外其余档位会破坏缓存命中")
        },
        headlineContent = { Text("输入转义") },
    )
    if (escapeEnabled) {
        formItem(
            headlineContent = { Text("转义模式") },
        ) {
            ConnectedChoiceButtons(
                options = InputEscapeMode.entries,
                selected = escapeMode,
                onSelect = { selected ->
                    onUpdate(assistant.copy(inputEscapeMode = selected.name))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { option, _ ->
                Text(option.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        bypassScopeItem(
            includeOracle = assistant.inputEscapeForOracle,
            onSelect = { includeOracle ->
                onUpdate(assistant.copy(inputEscapeForOracle = includeOracle))
            },
        )
    }

    val shieldLevel = AntiRouteShieldLevel.parseEnabled(assistant.antiRouteShieldLevel)
    val shieldEnabled = shieldLevel != null
    val selectedTier = when (shieldLevel) {
        AntiRouteShieldLevel.TAIL_ONLY, null -> RandomSnippetTierOption.TAIL_ONLY
        else -> RandomSnippetTierOption.FULL
    }
    switchItem(
        checked = shieldEnabled,
        onCheckedChange = { enabled ->
            val nextLevel = if (enabled) selectedTier.level.name else ""
            onUpdate(assistant.copy(antiRouteShieldLevel = nextLevel))
        },
        leadingContent = {
            CardGroupIcon(icon = HugeIcons.ShieldCheck)
        },
        supportingContent = {
            Text("对路由和道歉有一定作用，两档无优劣之分，一个不行就切另一个档位尝试，完整档会破坏缓存命中")
        },
        headlineContent = { Text("随机片段注入") },
    )
    if (shieldEnabled) {
        formItem(
            headlineContent = { Text("注入档位") },
        ) {
            ConnectedChoiceButtons(
                options = RandomSnippetTierOption.entries,
                selected = selectedTier,
                onSelect = { option ->
                    onUpdate(assistant.copy(antiRouteShieldLevel = option.level.name))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { option, _ ->
                Text(option.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        bypassScopeItem(
            includeOracle = assistant.antiRouteShieldForOracle,
            onSelect = { includeOracle ->
                onUpdate(assistant.copy(antiRouteShieldForOracle = includeOracle))
            },
        )
    }
}
