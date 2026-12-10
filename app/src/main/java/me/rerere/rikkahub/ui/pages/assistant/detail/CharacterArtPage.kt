package me.rerere.rikkahub.ui.pages.assistant.detail

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Idea01
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.ImageAdd01
import me.rerere.hugeicons.stroke.Tag01
import me.rerere.hugeicons.stroke.UserMultiple
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.files.CharacterArtDisplayInfo
import me.rerere.rikkahub.data.files.buildCharacterArtFileName
import me.rerere.rikkahub.data.files.deleteCharacterArt
import me.rerere.rikkahub.data.files.importCharacterArt
import me.rerere.rikkahub.data.files.listCharacterArts
import me.rerere.rikkahub.data.files.parseCharacterArtDisplayInfo
import me.rerere.rikkahub.data.files.renameCharacterArt
import me.rerere.rikkahub.data.files.renameCharacterArtsForCharacter
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.CharacterArtConfig
import me.rerere.rikkahub.data.model.CharacterArtLabel
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.ImagePreviewDialog
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.fileSizeToString
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import java.io.File
import kotlin.math.absoluteValue

private val RESERVED_SEPARATORS = charArrayOf('_', '-')
private const val MAX_BATCH_IMPORT_IMAGES = 30

/**
 * 「角色立绘背景」独立设置页。
 *
 * 按真实使用流排布：
 * 1. 总开关与背景遮罩；
 * 2. 出场角色名单（弹窗增改，不往列表塞空串，改名可同步重命名立绘文件）；
 * 3. 状态差分标签（列表项摘要 + 弹窗编辑名称/定义/底部遮挡）；
 * 4. 立绘图库（支持多选批量导入、导入时可直接新建角色/标签不走死路、按角色分组展示、支持随时改绑角色与标签）。
 */
@Composable
fun CharacterArtPage(id: String) {
    val vm: AssistantDetailVM = koinViewModel(
        parameters = {
            parametersOf(id)
        }
    )
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text("角色立绘背景")
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        CharacterArtContent(
            innerPadding = innerPadding,
            assistant = assistant,
            onUpdate = { vm.update(it) },
        )
    }
}

/**
 * 助手基本设置页里的唯一入口（一行）：标题 + 当前状态摘要 + 点击进独立页面。
 */
@Composable
fun CharacterArtEntry(assistant: Assistant) {
    val navController = LocalNavController.current
    val cfg = assistant.backgroundArtConfig
    val statusText = if (assistant.useCharacterBackground) {
        "已开启 · ${cfg.characters.size} 个角色 · ${cfg.labels.size} 个状态标签"
    } else {
        "未开启 · 随剧情出场角色与状态自动切换聊天背景"
    }
    CardGroup {
        item(
            onClick = {
                navController.navigate(Screen.AssistantCharacterArt(assistant.id.toString()))
            },
            leadingContent = {
                CardGroupIcon(
                    icon = HugeIcons.Image02,
                    containerColor = if (assistant.useCharacterBackground) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = if (assistant.useCharacterBackground) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                )
            },
            supportingContent = { Text(statusText) },
            headlineContent = { Text("角色立绘背景") },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CharacterArtContent(
    innerPadding: PaddingValues,
    assistant: Assistant,
    onUpdate: (Assistant) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = assistant.backgroundArtConfig

    fun updateConfig(transform: (CharacterArtConfig) -> CharacterArtConfig) {
        onUpdate(assistant.copy(backgroundArtConfig = transform(assistant.backgroundArtConfig)))
    }

    var characterArts by remember { mutableStateOf<List<File>>(emptyList()) }
    var reloadKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(reloadKey) {
        characterArts = withContext(Dispatchers.IO) { listCharacterArts(context) }
    }

    val artInfos = remember(characterArts) {
        characterArts.map { parseCharacterArtDisplayInfo(it) }
    }
    val artsByCharacter = remember(artInfos) {
        artInfos.groupBy { it.character }
    }
    // 磁盘里已有但当前角色卡名单中还没有的角色/标签，方便用户一键补录
    val configuredCharacterKeys = remember(config.characters) {
        config.characters.map { it.trim().lowercase() }.toSet()
    }
    val unconfiguredDiskCharacters = remember(artInfos, configuredCharacterKeys) {
        artInfos.map { it.character }
            .distinct()
            .filter { it.isNotBlank() && it.trim().lowercase() !in configuredCharacterKeys }
    }
    val configuredLabelKeys = remember(config.labels) {
        config.labels.map { it.name.trim().lowercase() }.toSet()
    }
    val unconfiguredDiskLabels = remember(artInfos, configuredLabelKeys) {
        artInfos.flatMap { it.labels }
            .distinct()
            .filter { it.isNotBlank() && it.trim().lowercase() !in configuredLabelKeys }
    }

    // ---- 对话框状态 ----
    var showAddCharacterDialog by remember { mutableStateOf(false) }
    var editingCharacter by remember { mutableStateOf<String?>(null) }
    var characterToDelete by remember { mutableStateOf<String?>(null) }

    var showAddLabelDialog by remember { mutableStateOf(false) }
    var editingLabelIndex by remember { mutableStateOf<Int?>(null) }

    var importQueue by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var batchImportedNames by remember { mutableStateOf(emptySet<String>()) }
    var lastSelectedCharacter by remember { mutableStateOf("") }
    var editingArt by remember { mutableStateOf<CharacterArtDisplayInfo?>(null) }
    var previewArt by remember { mutableStateOf<File?>(null) }
    var artToDelete by remember { mutableStateOf<File?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_BATCH_IMPORT_IMAGES)
    ) { uris ->
        if (uris.isNotEmpty()) {
            batchImportedNames = emptySet()
            importQueue = uris
        }
    }
    val documentPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            batchImportedNames = emptySet()
            importQueue = uris
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(innerPadding)
            .padding(bottom = 24.dp)
            .imePadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ── 1. 总开关与遮罩 ──
        CardGroup {
            switchItem(
                checked = assistant.useCharacterBackground,
                onCheckedChange = {
                    onUpdate(assistant.copy(useCharacterBackground = it))
                },
                leadingContent = {
                    CardGroupIcon(
                        icon = HugeIcons.Image02,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                },
                supportingContent = {
                    Text(
                        "开启后 AI 会在回复开头标记出场角色与状态，聊天背景自动切换对应立绘。"
                    )
                },
                headlineContent = { Text("启用角色立绘背景") },
            )

            if (assistant.background != null || assistant.useCharacterBackground) {
                switchItem(
                    checked = assistant.showBackgroundScrim,
                    onCheckedChange = {
                        onUpdate(assistant.copy(showBackgroundScrim = it))
                    },
                    supportingContent = { Text("开启后背景压暗一点，正文更好辨认；关闭显示原图") },
                    headlineContent = { Text("背景渐变遮罩") },
                )
            }
        }

        AnimatedVisibility(visible = !assistant.useCharacterBackground) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(
                    0.5.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = HugeIcons.Idea01,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "当前未启用动态立绘；你仍可提前配好下方的角色、标签和图库，打开开关即生效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // ── 2. 第一步：出场角色 ──
        CardGroup(title = { Text("第一步 · 出场角色") }) {
            formItem(
                leadingContent = {
                    CardGroupIcon(
                        icon = HugeIcons.UserMultiple,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                },
                headlineContent = { Text("角色名单（${config.characters.size}）") },
                supportingContent = {
                    Text("点角色标签可改名或删除；导入立绘时也可当场新建。")
                },
            ) {
                if (config.characters.isEmpty()) {
                    Text(
                        text = "还没有添加角色，点下方按钮添加一个吧。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        config.characters.forEach { character ->
                            val count = artsByCharacter[character]?.size ?: 0
                            InputChip(
                                selected = false,
                                onClick = { editingCharacter = character },
                                label = {
                                    Text(if (count > 0) "$character · $count 张" else character)
                                },
                                trailingIcon = {
                                    Icon(
                                        imageVector = HugeIcons.Cancel01,
                                        contentDescription = "删除 $character",
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .clickable { characterToDelete = character },
                                    )
                                },
                            )
                        }
                    }
                }

                if (unconfiguredDiskCharacters.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "图库里已有这些角色，点一下直接加入：",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            unconfiguredDiskCharacters.forEach { diskChar ->
                                AssistChip(
                                    onClick = {
                                        updateConfig { c ->
                                            if (c.characters.any { it.equals(diskChar, ignoreCase = true) }) c
                                            else c.copy(characters = c.characters + diskChar)
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = HugeIcons.Add01,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    },
                                    label = { Text(diskChar) },
                                )
                            }
                        }
                    }
                }

                FilledTonalButton(
                    onClick = { showAddCharacterDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = HugeIcons.Add01,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("添加角色")
                }
            }
        }

        // ── 3. 第二步：状态差分标签 ──
        CardGroup(title = { Text("第二步 · 状态差分标签") }) {
            if (config.labels.isEmpty()) {
                formItem(
                    leadingContent = {
                        CardGroupIcon(
                            icon = HugeIcons.Tag01,
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    },
                    headlineContent = { Text("还没有状态标签") },
                    supportingContent = {
                        Text("可选。如「开心」「睡衣」「事后」；AI 会按定义自动附带状态词匹配对应差分图。")
                    },
                ) {
                    if (unconfiguredDiskLabels.isNotEmpty()) {
                        QuickLabelSuggestions(
                            labels = unconfiguredDiskLabels,
                            onAdd = { name ->
                                updateConfig { c ->
                                    if (c.labels.any { it.name.equals(name, ignoreCase = true) }) c
                                    else c.copy(labels = c.labels + CharacterArtLabel(name = name))
                                }
                            },
                        )
                    }
                    FilledTonalButton(
                        onClick = { showAddLabelDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = HugeIcons.Add01,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("添加状态标签")
                    }
                }
            } else {
                config.labels.forEachIndexed { index, label ->
                    item(
                        onClick = { editingLabelIndex = index },
                        leadingContent = {
                            CardGroupIcon(
                                icon = HugeIcons.Tag01,
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        },
                        headlineContent = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = label.name.ifBlank { "未命名标签" },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (label.bottomCover) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    ) {
                                        Text(
                                            text = "底部遮挡",
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        },
                        supportingContent = {
                            Text(
                                text = label.definition.ifBlank { "未填定义，AI 按字面含义判断" },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { editingLabelIndex = index },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = HugeIcons.Edit01,
                                        contentDescription = "编辑",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        updateConfig { c ->
                                            c.copy(labels = c.labels.filterIndexed { i, _ -> i != index })
                                        }
                                    },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = HugeIcons.Delete01,
                                        contentDescription = "删除",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                    )
                }
                formItem {
                    if (unconfiguredDiskLabels.isNotEmpty()) {
                        QuickLabelSuggestions(
                            labels = unconfiguredDiskLabels,
                            onAdd = { name ->
                                updateConfig { c ->
                                    if (c.labels.any { it.name.equals(name, ignoreCase = true) }) c
                                    else c.copy(labels = c.labels + CharacterArtLabel(name = name))
                                }
                            },
                        )
                    }
                    FilledTonalButton(
                        onClick = { showAddLabelDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = HugeIcons.Add01,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("添加状态标签")
                    }
                }
            }
        }

        // ── 4. 第三步：立绘图库（支持多选导入、按角色分组、改绑标签） ──
        CardGroup(title = { Text("第三步 · 立绘图库（${artInfos.size} 张）") }) {
            formItem(
                leadingContent = {
                    CardGroupIcon(
                        icon = HugeIcons.ImageAdd01,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                },
                headlineContent = { Text("导入与管理立绘") },
                supportingContent = {
                    Text("支持一次多选图片逐张标记；本地图库全局共用，各角色卡通过顶部总开关独立控制是否启用。")
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = HugeIcons.ImageAdd01,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("从相册导入")
                    }
                    OutlinedButton(
                        onClick = { documentPickerLauncher.launch(arrayOf("image/*")) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("从文件导入")
                    }
                }
            }
        }

        if (artInfos.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "图库还是空的。点上面的「从相册导入」或「从文件导入」，选完图就能直接指定角色与状态标签。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            // 先按配置顺序排已加入名单的角色，再排图库里其它角色的图
            val orderedCharacters = buildList {
                config.characters.forEach { c ->
                    if (artsByCharacter.containsKey(c)) add(c)
                }
                artsByCharacter.keys.forEach { k ->
                    if (k !in this) add(k)
                }
            }
            orderedCharacters.forEach { character ->
                val items = artsByCharacter[character].orEmpty()
                val inConfig = character.trim().lowercase() in configuredCharacterKeys
                CardGroup(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("$character（${items.size}）")
                            if (!inConfig) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable {
                                            updateConfig { c ->
                                                if (c.characters.any { it.equals(character, ignoreCase = true) }) c
                                                else c.copy(characters = c.characters + character)
                                            }
                                        },
                                ) {
                                    Text(
                                        text = "+ 加入当前角色卡",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    },
                ) {
                    items.forEach { info ->
                        val art = info.file
                        item(
                            onClick = { previewArt = art },
                            leadingContent = {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(art)
                                        .memoryCacheKey("${art.absolutePath}:${art.lastModified()}:${art.length()}:$reloadKey")
                                        .build(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(12.dp)),
                                )
                            },
                            headlineContent = {
                                if (info.labels.isEmpty()) {
                                    Text(
                                        text = "普通立绘（默认）",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                } else {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        info.labels.forEach { tag ->
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.secondaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                            ) {
                                                Text(
                                                    text = tag,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            supportingContent = {
                                Text(
                                    text = "${art.nameWithoutExtension} · ${art.length().fileSizeToString()}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { editingArt = info },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            imageVector = HugeIcons.Edit01,
                                            contentDescription = "编辑归属与标签",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = { artToDelete = art },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            imageVector = HugeIcons.Delete01,
                                            contentDescription = "删除",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    // ── 弹窗 1：添加角色 ──
    if (showAddCharacterDialog) {
        CharacterNameDialog(
            title = "添加角色",
            initialName = "",
            existingNames = config.characters,
            artCount = 0,
            onDismiss = { showAddCharacterDialog = false },
            onConfirm = { name, _ ->
                updateConfig { c -> c.copy(characters = c.characters + name) }
                showAddCharacterDialog = false
            },
        )
    }

    // ── 弹窗 2：编辑角色名（可联动重命名关联立绘文件） ──
    editingCharacter?.let { oldName ->
        val count = artsByCharacter[oldName]?.size ?: 0
        CharacterNameDialog(
            title = "编辑角色",
            initialName = oldName,
            existingNames = config.characters.filter { it != oldName },
            artCount = count,
            onDismiss = { editingCharacter = null },
            onConfirm = { newName, renameFiles ->
                updateConfig { c ->
                    c.copy(characters = c.characters.map { if (it == oldName) newName else it })
                }
                if (renameFiles && newName != oldName && count > 0) {
                    scope.launch {
                        val moved = withContext(Dispatchers.IO) {
                            renameCharacterArtsForCharacter(context, oldName, newName)
                        }
                        if (moved > 0) {
                            Toast.makeText(context, "已同步重命名 $moved 张立绘", Toast.LENGTH_SHORT).show()
                        }
                        reloadKey++
                    }
                }
                editingCharacter = null
            },
        )
    }

    // ── 弹窗 3：删除角色确认 ──
    characterToDelete?.let { target ->
        RikkaConfirmDialog(
            show = true,
            title = "移除角色",
            confirmText = "移除",
            dismissText = "取消",
            onConfirm = {
                updateConfig { c -> c.copy(characters = c.characters.filterNot { it == target }) }
                characterToDelete = null
            },
            onDismiss = { characterToDelete = null },
        ) {
            Text("确定从当前角色卡名单中移除「$target」？（已导入的立绘文件不会被删除）")
        }
    }

    // ── 弹窗 4：添加/编辑状态标签 ──
    if (showAddLabelDialog) {
        LabelEditorDialog(
            title = "添加状态标签",
            initial = CharacterArtLabel(),
            existingNames = config.labels.map { it.name },
            onDismiss = { showAddLabelDialog = false },
            onConfirm = { label ->
                updateConfig { c -> c.copy(labels = c.labels + label) }
                showAddLabelDialog = false
            },
        )
    }

    editingLabelIndex?.let { index ->
        val current = config.labels.getOrNull(index)
        if (current != null) {
            LabelEditorDialog(
                title = "编辑状态标签",
                initial = current,
                existingNames = config.labels.filterIndexed { i, _ -> i != index }.map { it.name },
                onDismiss = { editingLabelIndex = null },
                onConfirm = { updated ->
                    updateConfig { c ->
                        c.copy(labels = c.labels.toMutableList().also { it[index] = updated })
                    }
                    editingLabelIndex = null
                },
            )
        } else {
            editingLabelIndex = null
        }
    }

    // ── 弹窗 5：导入队列（支持多图连续导入、当场新建角色与标签、带缩略图预览） ──
    if (importQueue.isNotEmpty()) {
        val currentUri = importQueue.first()
        val total = importQueue.size
        val defaultCharacter = remember(currentUri, config.characters, lastSelectedCharacter) {
            when {
                lastSelectedCharacter.isNotBlank() &&
                    config.characters.any { it.equals(lastSelectedCharacter, ignoreCase = true) } -> lastSelectedCharacter
                config.characters.size == 1 -> config.characters.first()
                else -> ""
            }
        }
        CharacterArtTaggingDialog(
            title = if (total > 1) "导入立绘（还剩 $total 张）" else "导入角色立绘",
            previewModel = currentUri,
            queuedPreviews = if (total > 1) importQueue else emptyList(),
            characters = config.characters,
            labels = config.labels,
            initialCharacter = defaultCharacter,
            initialLabels = emptySet(),
            existingFileNames = remember(characterArts, batchImportedNames) {
                (characterArts.map { it.nameWithoutExtension.lowercase() } + batchImportedNames).toSet()
            },
            confirmLabel = if (total > 1) "导入并下一张" else "确认导入",
            overwriteConfirmLabel = if (total > 1) "覆盖并下一张" else "覆盖导入",
            dismissLabel = if (total > 1) "跳过此张" else "取消",
            secondaryActionLabel = if (total > 1) "取消全部" else null,
            onSecondaryAction = if (total > 1) {
                {
                    importQueue = emptyList()
                    batchImportedNames = emptySet()
                }
            } else null,
            onDismiss = {
                val next = importQueue.drop(1)
                importQueue = next
                if (next.isEmpty()) batchImportedNames = emptySet()
            },
            onAddCharacter = { name ->
                updateConfig { c ->
                    if (c.characters.any { it.equals(name, ignoreCase = true) }) c
                    else c.copy(characters = c.characters + name)
                }
            },
            onAddLabel = { name ->
                updateConfig { c ->
                    if (c.labels.any { it.name.equals(name, ignoreCase = true) }) c
                    else c.copy(labels = c.labels + CharacterArtLabel(name = name))
                }
            },
            onConfirm = { character, selectedLabels ->
                lastSelectedCharacter = character
                val baseName = buildCharacterArtFileName(character, selectedLabels)
                batchImportedNames = batchImportedNames + baseName.lowercase()
                val uriToImport = currentUri
                val next = importQueue.drop(1)
                importQueue = next
                if (next.isEmpty()) batchImportedNames = emptySet()
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        importCharacterArt(context, uriToImport, baseName)
                    }
                    result.onSuccess { saved ->
                        Toast.makeText(context, "已导入：$saved", Toast.LENGTH_SHORT).show()
                    }.onFailure { e ->
                        Toast.makeText(context, "导入失败：${e.message ?: ""}", Toast.LENGTH_LONG).show()
                    }
                    reloadKey++
                }
            },
        )
    }

    // ── 弹窗 6：编辑已有立绘的归属角色与状态标签 ──
    editingArt?.let { info ->
        CharacterArtTaggingDialog(
            title = "修改立绘归属与标签",
            previewModel = info.file,
            characters = config.characters,
            labels = config.labels,
            initialCharacter = info.character,
            initialLabels = info.labels.toSet(),
            existingFileNames = remember(characterArts, info.file) {
                characterArts
                    .filter { it.absolutePath != info.file.absolutePath }
                    .map { it.nameWithoutExtension.lowercase() }
                    .toSet()
            },
            confirmLabel = "保存修改",
            dismissLabel = "取消",
            onDismiss = { editingArt = null },
            onAddCharacter = { name ->
                updateConfig { c ->
                    if (c.characters.any { it.equals(name, ignoreCase = true) }) c
                    else c.copy(characters = c.characters + name)
                }
            },
            onAddLabel = { name ->
                updateConfig { c ->
                    if (c.labels.any { it.name.equals(name, ignoreCase = true) }) c
                    else c.copy(labels = c.labels + CharacterArtLabel(name = name))
                }
            },
            onConfirm = { character, selectedLabels ->
                val targetFile = info.file
                editingArt = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        renameCharacterArt(targetFile, character, selectedLabels)
                    }
                    result.onSuccess { renamed ->
                        Toast.makeText(context, "已更新：${renamed.nameWithoutExtension}", Toast.LENGTH_SHORT).show()
                    }.onFailure { e ->
                        Toast.makeText(context, "修改失败：${e.message ?: ""}", Toast.LENGTH_LONG).show()
                    }
                    reloadKey++
                }
            },
        )
    }

    previewArt?.let { art ->
        ImagePreviewDialog(
            images = listOf(art.toUri().toString()),
            onDismissRequest = { previewArt = null },
        )
    }

    val deleteTarget = artToDelete
    RikkaConfirmDialog(
        show = deleteTarget != null,
        title = "删除立绘",
        confirmText = "删除",
        dismissText = "取消",
        onConfirm = {
            val file = deleteTarget
            artToDelete = null
            if (file != null) {
                scope.launch {
                    val deleted = withContext(Dispatchers.IO) { deleteCharacterArt(file) }
                    if (deleted) {
                        Toast.makeText(context, "已删除：${file.nameWithoutExtension}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "删除失败", Toast.LENGTH_SHORT).show()
                    }
                    reloadKey++
                }
            }
        },
        onDismiss = { artToDelete = null },
    ) {
        Text("确定删除立绘「${deleteTarget?.nameWithoutExtension ?: ""}」？")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickLabelSuggestions(
    labels: List<String>,
    onAdd: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "图库里已有这些状态标签，点一下即可加入：",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            labels.forEach { label ->
                AssistChip(
                    onClick = { onAdd(label) },
                    leadingIcon = {
                        Icon(
                            imageVector = HugeIcons.Add01,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                    },
                    label = { Text(label) },
                )
            }
        }
    }
}

@Composable
private fun CharacterNameDialog(
    title: String,
    initialName: String,
    existingNames: List<String>,
    artCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (name: String, renameFiles: Boolean) -> Unit,
) {
    var input by remember(initialName) { mutableStateOf(initialName) }
    var syncRenameFiles by remember(initialName) { mutableStateOf(true) }
    val trimmed = input.trim()
    val hasSeparator = trimmed.indexOfAny(RESERVED_SEPARATORS) >= 0
    val isDuplicate = trimmed.isNotEmpty() &&
        existingNames.any { it.trim().equals(trimmed, ignoreCase = true) }
    val valid = trimmed.isNotEmpty() && !hasSeparator && !isDuplicate

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("角色名称") },
                    placeholder = { Text("例如：林若薇") },
                    singleLine = true,
                    isError = hasSeparator || isDuplicate,
                    supportingText = {
                        when {
                            hasSeparator -> Text("角色名里不要包含 _ 或 -（用来分隔状态标签）")
                            isDuplicate -> Text("名单里已经有这个角色了")
                            else -> Text("需与剧情里 AI 称呼的角色名一致")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (artCount > 0 && initialName.isNotBlank() && trimmed != initialName) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { syncRenameFiles = !syncRenameFiles }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = syncRenameFiles,
                            onCheckedChange = { syncRenameFiles = it },
                        )
                        Text(
                            text = "同步重命名名下的 $artCount 张立绘文件",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(trimmed, syncRenameFiles) },
                enabled = valid,
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun LabelEditorDialog(
    title: String,
    initial: CharacterArtLabel,
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (CharacterArtLabel) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial.name) }
    var definition by remember(initial) { mutableStateOf(initial.definition) }
    var bottomCover by remember(initial) { mutableStateOf(initial.bottomCover) }

    val trimmed = name.trim()
    val hasSeparator = trimmed.indexOfAny(RESERVED_SEPARATORS) >= 0
    val isDuplicate = trimmed.isNotEmpty() &&
        existingNames.any { it.trim().equals(trimmed, ignoreCase = true) }
    val valid = trimmed.isNotEmpty() && !hasSeparator && !isDuplicate

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("标签名称") },
                    placeholder = { Text("例如：开心、睡衣、事后") },
                    singleLine = true,
                    isError = hasSeparator || isDuplicate,
                    supportingText = {
                        when {
                            hasSeparator -> Text("标签名不要包含 _ 或 -")
                            isDuplicate -> Text("已有同名标签")
                            else -> Text("用作立绘文件名后缀和 AI 标签词")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = definition,
                    onValueChange = { definition = it },
                    label = { Text("标签定义（给 AI 看的说明，可留空）") },
                    placeholder = { Text("例如：人物心情愉悦或露出笑容时使用") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { bottomCover = !bottomCover }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("显示底部遮挡", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "切到该状态的立绘时，遮挡底部输入栏区域",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = bottomCover,
                        onCheckedChange = { bottomCover = it },
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        CharacterArtLabel(
                            name = trimmed,
                            definition = definition.trim(),
                            bottomCover = bottomCover,
                        )
                    )
                },
                enabled = valid,
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CharacterArtTaggingDialog(
    title: String,
    previewModel: Any,
    queuedPreviews: List<Uri> = emptyList(),
    characters: List<String>,
    labels: List<CharacterArtLabel>,
    initialCharacter: String,
    initialLabels: Set<String>,
    existingFileNames: Set<String>,
    confirmLabel: String,
    overwriteConfirmLabel: String = confirmLabel,
    dismissLabel: String,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onAddCharacter: (String) -> Unit,
    onAddLabel: (String) -> Unit,
    onConfirm: (character: String, selectedLabels: Set<String>) -> Unit,
) {
    val context = LocalContext.current
    var selectedCharacter by remember(previewModel, initialCharacter) { mutableStateOf(initialCharacter) }
    var selectedLabels by remember(previewModel, initialLabels) { mutableStateOf(initialLabels) }
    var newCharacterInput by remember(previewModel) { mutableStateOf("") }
    var newLabelInput by remember(previewModel) { mutableStateOf("") }

    // 临时加进界面列表，确保当场新建的角色/标签立刻可见并高亮
    var localCharacters by remember(characters) { mutableStateOf(characters) }
    LaunchedEffect(characters) {
        localCharacters = (characters + localCharacters).distinct()
    }
    var localLabels by remember(labels) { mutableStateOf(labels.map { it.name }) }
    LaunchedEffect(labels) {
        localLabels = (labels.map { it.name } + localLabels).distinct()
    }
    LaunchedEffect(initialCharacter) {
        if (initialCharacter.isNotBlank() && initialCharacter !in localCharacters) {
            localCharacters = localCharacters + initialCharacter
        }
    }
    LaunchedEffect(initialLabels) {
        val extra = initialLabels.filter { it.isNotBlank() && it !in localLabels }
        if (extra.isNotEmpty()) {
            localLabels = localLabels + extra
        }
    }

    val previewName = if (selectedCharacter.isNotBlank()) {
        buildCharacterArtFileName(selectedCharacter, selectedLabels)
    } else ""
    val nameCollision = previewName.isNotBlank() && previewName.lowercase() in existingFileNames

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(previewModel)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (previewName.isNotBlank()) "保存名：$previewName" else "请先选择或新建一个角色",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (previewName.isNotBlank()) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (nameCollision) {
                            Text(
                                text = "已存在同名立绘（继续将覆盖原图，建议补充状态标签）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            Text(
                                text = "不选状态标签 = 该角色的普通默认立绘",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (queuedPreviews.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        queuedPreviews.forEachIndexed { idx, uri ->
                            val isCurrent = idx == 0
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(uri)
                                    .build(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .then(
                                        if (isCurrent) {
                                            Modifier.border(
                                                2.dp,
                                                MaterialTheme.colorScheme.primary,
                                                RoundedCornerShape(8.dp),
                                            )
                                        } else {
                                            Modifier
                                        }
                                    ),
                            )
                        }
                    }
                }

                // ── 角色（必选，且可当场输入新建） ──
                Text(
                    text = "所属角色（必选）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (localCharacters.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        localCharacters.forEach { character ->
                            FilterChip(
                                selected = selectedCharacter == character,
                                onClick = {
                                    selectedCharacter = if (selectedCharacter == character) "" else character
                                },
                                label = { Text(character) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val trimmedChar = newCharacterInput.trim()
                    val charInvalid = trimmedChar.indexOfAny(RESERVED_SEPARATORS) >= 0
                    OutlinedTextField(
                        value = newCharacterInput,
                        onValueChange = { newCharacterInput = it },
                        placeholder = { Text("或直接输入新角色名") },
                        singleLine = true,
                        isError = charInvalid,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            if (trimmedChar.isNotEmpty() && !charInvalid) {
                                if (trimmedChar !in localCharacters) {
                                    localCharacters = localCharacters + trimmedChar
                                }
                                onAddCharacter(trimmedChar)
                                selectedCharacter = trimmedChar
                                newCharacterInput = ""
                            }
                        },
                        enabled = trimmedChar.isNotEmpty() && !charInvalid,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) { Text("选用") }
                }

                // ── 状态标签（可多选，可当场新建） ──
                Text(
                    text = "状态差分标签（可多选）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (localLabels.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        localLabels.forEach { label ->
                            FilterChip(
                                selected = label in selectedLabels,
                                onClick = {
                                    selectedLabels = if (label in selectedLabels) {
                                        selectedLabels - label
                                    } else {
                                        selectedLabels + label
                                    }
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val trimmedLabel = newLabelInput.trim()
                    val labelInvalid = trimmedLabel.indexOfAny(RESERVED_SEPARATORS) >= 0
                    OutlinedTextField(
                        value = newLabelInput,
                        onValueChange = { newLabelInput = it },
                        placeholder = { Text("或直接输入新状态标签") },
                        singleLine = true,
                        isError = labelInvalid,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            if (trimmedLabel.isNotEmpty() && !labelInvalid) {
                                if (trimmedLabel !in localLabels) {
                                    localLabels = localLabels + trimmedLabel
                                }
                                onAddLabel(trimmedLabel)
                                selectedLabels = selectedLabels + trimmedLabel
                                newLabelInput = ""
                            }
                        },
                        enabled = trimmedLabel.isNotEmpty() && !labelInvalid,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) { Text("添加") }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedCharacter, selectedLabels) },
                enabled = selectedCharacter.isNotBlank(),
            ) { Text(if (nameCollision) overwriteConfirmLabel else confirmLabel) }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    TextButton(onClick = onSecondaryAction) { Text(secondaryActionLabel) }
                }
                TextButton(onClick = onDismiss) { Text(dismissLabel) }
            }
        },
    )
}
