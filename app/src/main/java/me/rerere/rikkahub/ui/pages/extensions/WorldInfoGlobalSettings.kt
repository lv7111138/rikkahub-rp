package me.rerere.rikkahub.ui.pages.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.Setting07
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem

/**
 * 「全局世界书激活设置」面板 —— 从扩展规范（`PromptPage.kt` 的全局世界书面板）搬来的界面件。
 *
 * 为什么单独一个文件：`WorldbookManagement.kt` 已经 1400 行，世界书条目编辑器/分组逻辑也在那儿。
 * 这面板跟"某本书/某个条目"无关，它是**全局注入参数**（十项 `Settings.worldInfo*`），
 * 注入器侧已经由 `Settings.toWorldInfoRuntime()` 接好，这里只补 UI 与写回。
 *
 * 三块内容：
 * 1. [WorldInfoGlobalForm]：`Settings` ↔ 表单模型的**全等映射**（纯 Kotlin，单测锁十项不丢）；
 * 2. [WorldInfoGlobalLimits] / [clampWorldInfoInt] / [formatWorldInfoCount] 等纯函数：范围与展示文案
 *    （0 一律显示成「不限制」/「关闭」，不显示 "0"）。范围值照抄源仓库面板的 `coerceIn`；
 * 3. [WorldInfoGlobalSettingsSection]（世界书页签里的折叠入口）+ [WorldInfoGlobalSettingsPanel]（`CardGroup` 面板）。
 *
 * **刻意没搬**：源面板里的 Vector Storage 整段（`vectorStorageEnabled` / `vectorStorageModelId` /
 * `vectorStorageScanDepth` 等）。本仓库没有世界书向量激活链路，搬过来只会是假开关。
 *
 * **`worldInfoBudget` 是死参数**：注入器只登记、不按百分比裁剪条目（见
 * `PromptInjectionTransformer.kt` 的 `budget never trims activated entries`）。UI 上必须标成「未生效」，
 * 真正会触发行为的是 `worldInfoBudgetCap` + `worldInfoOverflowAlert`。
 */

// ==================== 纯数据层（不依赖 Compose / Android，单测直接覆盖） ====================

/**
 * 全局世界书参数的表单模型：与 `Settings.worldInfo*` 十项一一对应。
 *
 * 默认值与 [Settings] 的字段默认值逐项相等（`WorldInfoGlobalSettingsTest` 钉住这条不变量）：
 * 表单先建出来（此时还没读设置）也不该显示成"和默认值不一样"。
 */
data class WorldInfoGlobalForm(
    val budget: Int = 100,
    val budgetCap: Int = 0,
    val minActivations: Int = 0,
    val minActivationsDepthMax: Int = 0,
    val recursive: Boolean = false,
    val maxRecursionSteps: Int = 0,
    val depth: Int = 2,
    val characterStrategy: Int = 1,
    val overflowAlert: Boolean = false,
    val useGroupScoring: Boolean = false,
) {
    /**
     * 表单 → 设置。**十项必须逐项写全**：漏一项 = 用户改完静默丢失。
     *
     * 只 copy 这十项，其余设置原样带过去（面板不碰别的参数）。
     */
    fun applyTo(settings: Settings): Settings = settings.copy(
        worldInfoBudget = budget,
        worldInfoBudgetCap = budgetCap,
        worldInfoMinActivations = minActivations,
        worldInfoMinActivationsDepthMax = minActivationsDepthMax,
        worldInfoRecursive = recursive,
        worldInfoMaxRecursionSteps = maxRecursionSteps,
        worldInfoDepth = depth,
        worldInfoCharacterStrategy = characterStrategy,
        worldInfoOverflowAlert = overflowAlert,
        worldInfoUseGroupScoring = useGroupScoring,
    )

    companion object {
        /** 设置 → 表单。与 [applyTo] 成对，保证往返全等。 */
        fun from(settings: Settings): WorldInfoGlobalForm = WorldInfoGlobalForm(
            budget = settings.worldInfoBudget,
            budgetCap = settings.worldInfoBudgetCap,
            minActivations = settings.worldInfoMinActivations,
            minActivationsDepthMax = settings.worldInfoMinActivationsDepthMax,
            recursive = settings.worldInfoRecursive,
            maxRecursionSteps = settings.worldInfoMaxRecursionSteps,
            depth = settings.worldInfoDepth,
            characterStrategy = settings.worldInfoCharacterStrategy,
            overflowAlert = settings.worldInfoOverflowAlert,
            useGroupScoring = settings.worldInfoUseGroupScoring,
        )
    }
}

/** 设置 → 表单（扩展函数版，界面上写起来短一点）；反方向用成员 [WorldInfoGlobalForm.applyTo]。 */
fun Settings.toWorldInfoGlobalForm(): WorldInfoGlobalForm = WorldInfoGlobalForm.from(this)

/**
 * 每个参数的取值范围，逐项照抄源仓库面板里的 `coerceIn`。
 *
 * 超范围的值不拒绝输入、只夹回边界（用户手打 9999 不该被吞掉整段输入，见 [WorldInfoIntField]）。
 */
object WorldInfoGlobalLimits {
    /** 预算百分比：0..100 */
    val BUDGET: IntRange = 0..100

    /** 预算上限（条目数）：0..100000 */
    val BUDGET_CAP: IntRange = 0..100_000

    /** 最少激活数：0..50 */
    val MIN_ACTIVATIONS: IntRange = 0..50

    /** 最少激活最大深度：0..1000 */
    val MIN_ACTIVATIONS_DEPTH_MAX: IntRange = 0..1_000

    /** 最大递归步骤：0..20 */
    val MAX_RECURSION_STEPS: IntRange = 0..20

    /** 扫描深度：0..1000 */
    val DEPTH: IntRange = 0..1_000

    /** 插入策略：0=均匀 1=角色卡优先 2=全局优先 */
    val CHARACTER_STRATEGY: IntRange = 0..2
}

/** 把输入夹进 [range]。越界就往边界靠，不做"拒绝写入"。 */
fun clampWorldInfoInt(value: Int, range: IntRange): Int =
    value.coerceIn(range.first, range.last)

/** 0 = 不限制 / 关闭。设置里 0 有语义，界面上不能直接显示 "0"。 */
fun isWorldInfoOff(value: Int): Boolean = value <= 0

/**
 * 数字回显：0（含负数异常值）显示 [zeroLabel]（「不限制」或「关闭」），其余显示原数字。
 *
 * 文案由调用方从资源里取，这个函数保持纯 Kotlin，单测不用碰 Android。
 */
fun formatWorldInfoCount(value: Int, zeroLabel: String): String =
    if (isWorldInfoOff(value)) zeroLabel else value.toString()

/** 百分比回显：0 显示 [zeroLabel]，其余显示 "25%"。 */
fun formatWorldInfoPercent(value: Int, zeroLabel: String): String =
    if (isWorldInfoOff(value)) zeroLabel else "$value%"

/** 官方 world_info_character_strategy 的三档。顺序与取值必须与设置里的 int 一致。 */
enum class WorldInfoInsertionStrategy(val value: Int) {
    /** 0 = 均匀 */
    UNIFORM(0),

    /** 1 = 角色卡优先（官方默认） */
    CHARACTER_FIRST(1),

    /** 2 = 全局优先 */
    GLOBAL_FIRST(2);

    companion object {
        /** int → 档位；未知取值返回 null（界面上就一个都不选中，而不是悄悄改成某一档）。 */
        fun of(value: Int): WorldInfoInsertionStrategy? = entries.firstOrNull { it.value == value }
    }
}

/** 「最少激活最大深度」只在「最少激活数」打开时才有意义，默认收起。 */
fun showMinActivationsDepth(minActivations: Int): Boolean = minActivations > 0

/** 「最大递归步骤」只在「递归扫描」打开时才显示。 */
fun showMaxRecursionSteps(recursive: Boolean): Boolean = recursive

// ==================== 界面 ====================

/**
 * 世界书页签顶部的折叠入口：一行「全局世界书设置」，点开是 [WorldInfoGlobalSettingsPanel]。
 *
 * 放在列表外面（页签根 Column 的第一行）而不是 LazyColumn 的 item 里：面板展开后自身可滚动，
 * 条目列表只随视口高度平滑变化，不会出现"展开把书列表挤没、页面还卡住不能滚"的情况。
 *
 * @param onChange 写回设置的入口，页面上统一传 `{ transform -> vm.updateSettings(transform) }`，
 *  transform 收的是**最新的** Settings（不是当前快照），并发改设置不会互相覆盖。
 */
@Composable
internal fun WorldInfoGlobalSettingsSection(
    settings: Settings,
    onChange: ((Settings) -> Settings) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TextButton(onClick = { expanded = !expanded }) {
            Icon(
                imageVector = HugeIcons.Setting07,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.size(4.dp))
            Text(
                text = stringResource(R.string.prompt_page_world_info_settings_button),
                style = MaterialTheme.typography.labelSmall,
            )
            Spacer(Modifier.size(2.dp))
            Icon(
                imageVector = if (expanded) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
        }
        AnimatedVisibility(visible = expanded) {
            // 限高 + 可滚动：十项设置外加条件项会超出视口，不限高会把下方的书列表挤没
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 4.dp),
            ) {
                WorldInfoGlobalSettingsPanel(settings = settings, onChange = onChange)
            }
        }
    }
}

/**
 * 全局世界书参数面板本体（`CardGroup` 分组，风格与设置页一致）。
 *
 * 十项 `Settings.worldInfo*` 全在这一个分组里：
 * 扫描深度 / 预算（标「未生效」）/ 预算上限 / 最少激活数 /（最少激活最大深度，条件项）/
 * 递归扫描 /（最大递归步骤，条件项）/ 插入策略 / 预算溢出提醒 / 使用群组评分。
 */
@Composable
internal fun WorldInfoGlobalSettingsPanel(
    settings: Settings,
    onChange: ((Settings) -> Settings) -> Unit,
    modifier: Modifier = Modifier,
) {
    val form = settings.toWorldInfoGlobalForm()
    val unlimited = stringResource(R.string.prompt_page_world_info_unlimited)
    val off = stringResource(R.string.prompt_page_world_info_off)

    CardGroup(
        modifier = modifier.fillMaxWidth(),
        title = {
            Column {
                Text(stringResource(R.string.prompt_page_world_info_global_title))
                Text(
                    text = stringResource(R.string.prompt_page_world_info_global_desc),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    ) {
        // ---- 扫描深度（条目未自带 scan_depth 时的默认值） ----
        formItem(
            headlineContent = { Text(stringResource(R.string.prompt_page_world_info_depth_title)) },
            supportingContent = { Text(stringResource(R.string.prompt_page_world_info_depth_desc)) },
        ) {
            WorldInfoNumberRow(
                value = form.depth,
                range = WorldInfoGlobalLimits.DEPTH,
                hint = if (isWorldInfoOff(form.depth)) {
                    unlimited
                } else {
                    stringResource(R.string.prompt_page_world_info_hint_scan_depth, form.depth)
                },
                onValueChange = { v ->
                    onChange { it.copy(worldInfoDepth = clampWorldInfoInt(v, WorldInfoGlobalLimits.DEPTH)) }
                },
            )
        }

        // ---- 预算上限：真正会触发溢出的那个 ----
        formItem(
            headlineContent = { Text(stringResource(R.string.prompt_page_world_info_budget_cap_title)) },
            supportingContent = { Text(stringResource(R.string.prompt_page_world_info_budget_cap_desc)) },
        ) {
            WorldInfoNumberRow(
                value = form.budgetCap,
                range = WorldInfoGlobalLimits.BUDGET_CAP,
                hint = if (isWorldInfoOff(form.budgetCap)) {
                    unlimited
                } else {
                    stringResource(R.string.prompt_page_world_info_hint_count, form.budgetCap)
                },
                onValueChange = { v ->
                    onChange {
                        it.copy(worldInfoBudgetCap = clampWorldInfoInt(v, WorldInfoGlobalLimits.BUDGET_CAP))
                    }
                },
            )
        }

        // ---- 最少激活数 ----
        formItem(
            headlineContent = { Text(stringResource(R.string.prompt_page_world_info_min_activations_title)) },
            supportingContent = { Text(stringResource(R.string.prompt_page_world_info_min_activations_desc)) },
        ) {
            WorldInfoNumberRow(
                value = form.minActivations,
                range = WorldInfoGlobalLimits.MIN_ACTIVATIONS,
                hint = formatWorldInfoCount(form.minActivations, off),
                onValueChange = { v ->
                    onChange {
                        it.copy(worldInfoMinActivations = clampWorldInfoInt(v, WorldInfoGlobalLimits.MIN_ACTIVATIONS))
                    }
                },
            )
        }

        // ---- 最少激活最大深度：只在最少激活数 > 0 时出现 ----
        if (showMinActivationsDepth(form.minActivations)) {
            formItem(
                headlineContent = { Text(stringResource(R.string.prompt_page_world_info_min_activations_depth_title)) },
                supportingContent = {
                    Text(stringResource(R.string.prompt_page_world_info_min_activations_depth_desc))
                },
            ) {
                WorldInfoNumberRow(
                    value = form.minActivationsDepthMax,
                    range = WorldInfoGlobalLimits.MIN_ACTIVATIONS_DEPTH_MAX,
                    hint = if (isWorldInfoOff(form.minActivationsDepthMax)) {
                        unlimited
                    } else {
                        stringResource(
                            R.string.prompt_page_world_info_hint_depth,
                            form.minActivationsDepthMax,
                        )
                    },
                    onValueChange = { v ->
                        onChange {
                            it.copy(
                                worldInfoMinActivationsDepthMax = clampWorldInfoInt(
                                    v,
                                    WorldInfoGlobalLimits.MIN_ACTIVATIONS_DEPTH_MAX,
                                )
                            )
                        }
                    },
                )
            }
        }

        // ---- 递归扫描 ----
        switchItem(
            checked = form.recursive,
            onCheckedChange = { v -> onChange { it.copy(worldInfoRecursive = v) } },
            headlineContent = { Text(stringResource(R.string.prompt_page_world_info_recursive_title)) },
            supportingContent = { Text(stringResource(R.string.prompt_page_world_info_recursive_desc)) },
        )

        // ---- 最大递归步骤：只在递归扫描打开时出现 ----
        if (showMaxRecursionSteps(form.recursive)) {
            formItem(
                headlineContent = { Text(stringResource(R.string.prompt_page_world_info_max_recursion_title)) },
                supportingContent = { Text(stringResource(R.string.prompt_page_world_info_max_recursion_desc)) },
            ) {
                WorldInfoNumberRow(
                    value = form.maxRecursionSteps,
                    range = WorldInfoGlobalLimits.MAX_RECURSION_STEPS,
                    hint = if (isWorldInfoOff(form.maxRecursionSteps)) {
                        unlimited
                    } else {
                        stringResource(
                            R.string.prompt_page_world_info_hint_steps,
                            form.maxRecursionSteps,
                        )
                    },
                    onValueChange = { v ->
                        onChange {
                            it.copy(
                                worldInfoMaxRecursionSteps = clampWorldInfoInt(
                                    v,
                                    WorldInfoGlobalLimits.MAX_RECURSION_STEPS,
                                )
                            )
                        }
                    },
                )
            }
        }

        // ---- 插入策略：三档选项较多，整行选择区，避免在行尾被挤压换行 ----
        formItem(
            headlineContent = { Text(stringResource(R.string.prompt_page_world_info_strategy_title)) },
            supportingContent = { Text(stringResource(R.string.prompt_page_world_info_strategy_desc)) },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WorldInfoInsertionStrategy.entries.forEach { strategy ->
                    FilterChip(
                        selected = form.characterStrategy == strategy.value,
                        onClick = {
                            onChange { it.copy(worldInfoCharacterStrategy = strategy.value) }
                        },
                        label = {
                            Text(
                                text = stringResource(worldInfoStrategyLabelRes(strategy)),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                }
            }
        }

        // ---- 预算溢出提醒：与预算上限配合才有反馈 ----
        switchItem(
            checked = form.overflowAlert,
            onCheckedChange = { v -> onChange { it.copy(worldInfoOverflowAlert = v) } },
            headlineContent = { Text(stringResource(R.string.prompt_page_world_info_overflow_title)) },
            supportingContent = { Text(stringResource(R.string.prompt_page_world_info_overflow_desc)) },
        )

        // ---- 使用群组评分:条目自己没设时按关键词命中数选组内胜者 ----
        switchItem(
            checked = form.useGroupScoring,
            onCheckedChange = { v -> onChange { it.copy(worldInfoUseGroupScoring = v) } },
            headlineContent = { Text(stringResource(R.string.prompt_page_world_info_group_scoring_title)) },
            supportingContent = { Text(stringResource(R.string.prompt_page_world_info_group_scoring_desc)) },
        )
    }
}

/** 插入策略档位 → 文案资源。 */
private fun worldInfoStrategyLabelRes(strategy: WorldInfoInsertionStrategy): Int = when (strategy) {
    WorldInfoInsertionStrategy.UNIFORM -> R.string.prompt_page_world_info_strategy_uniform
    WorldInfoInsertionStrategy.CHARACTER_FIRST -> R.string.prompt_page_world_info_strategy_character_first
    WorldInfoInsertionStrategy.GLOBAL_FIRST -> R.string.prompt_page_world_info_strategy_global_first
}

/** 标题右侧的「未生效」小标签：一眼看出这个参数不参与注入。 */
@Composable
private fun WorldInfoInactiveTag() {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            text = stringResource(R.string.prompt_page_world_info_budget_inactive_tag),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/** 数字行：输入框 + 右侧"当前含义"（0 显示「不限制」/「关闭」）。 */
@Composable
private fun WorldInfoNumberRow(
    value: Int,
    range: IntRange,
    hint: String,
    onValueChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WorldInfoIntField(
            value = value,
            range = range,
            onValueChange = onValueChange,
            modifier = Modifier.width(96.dp),
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 整数输入框：允许自由编辑（清空/删字符都行），只在能解析成数字时提交，越界夹回 [range]。
 *
 * 不用 `value.toString()` 直接绑在 `OutlinedTextField` 上：那样删到空串会被立刻写回，
 * 用户感觉"删不掉字符"（源仓库同一个坑）。
 */
@Composable
private fun WorldInfoIntField(
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            text = input
            val parsed = input.trim().toIntOrNull() ?: return@OutlinedTextField
            onValueChange(clampWorldInfoInt(parsed, range))
        },
        modifier = modifier,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}
