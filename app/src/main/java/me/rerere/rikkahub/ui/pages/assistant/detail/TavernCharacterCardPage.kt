package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Book01
import me.rerere.hugeicons.stroke.File01
import me.rerere.hugeicons.stroke.MapPin
import me.rerere.hugeicons.stroke.Message01
import me.rerere.hugeicons.stroke.Message02
import me.rerere.hugeicons.stroke.Share01
import me.rerere.hugeicons.stroke.UserCircle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.card.TavernCardForm
import me.rerere.rikkahub.data.card.applyTo
import me.rerere.rikkahub.data.card.toForm
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.TavernCharacterData
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.AssetsSection
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.CardExportSection
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.CardReimportSection
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.CharacterCardInfoSection
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.DepthPromptSection
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.EmbeddedBookSection
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.EmptyCardHint
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.GreetingsSection
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.IconStatBadge
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.MetaSection
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.RegexScriptsSection
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.SectionTitle
import me.rerere.rikkahub.ui.pages.assistant.detail.taverncard.TagsSection
import me.rerere.rikkahub.ui.theme.CustomColors
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * 「酒馆角色卡」页 —— 源仓库 `ui/pages/assistant/detail/TavernCharacterCard.kt` 的独立页版本。
 *
 * ## 为什么能直接搬
 * 这 1942 行是**纯数据编辑 + 展示**：不依赖 `data/st` 运行时、不依赖群聊、不依赖 persona
 * （旧 `CharacterCardPreviewPage.kt` 注释里说的「依赖 data/st 与 JS 运行时」对这份文件不成立）。
 * 唯一的硬依赖是 `Settings.worldInfo*` 那 9 个全局世界书参数（源 :614-840），
 * 本批约定不动 `Settings.kt`，那段整段跳过（`EmbeddedBookSection` 里也没有它）。
 *
 * ## 结构（源 → 本页）
 * | 源 | 本页 |
 * |---|---|
 * | `TavernCharacterCard` 头部（:101-232） | [CardHeader] |
 * | `FieldCardGroup` 角色信息（:235-271） | `CharacterCardInfoSection` |
 * | `FieldCardGroup` 开场白（:274-292） | `GreetingsSection`（另补增删） |
 * | `EmbeddedBookSummary`（:295-312, :541-963） | `EmbeddedBookSection` |
 * | 元数据 / assets（:314-399） | `MetaSection` / `AssetsSection` |
 * | `onExport`（:192-205） | `CardExportSection` + `CardReimportSection` |
 * | 全局 worldInfo 设置（:614-840） | **跳过**（缺 `Settings.worldInfo*`） |
 * | `KeywordInput`（:1929-1942） | **不搬**（源仓库死代码） |
 *
 * ## 状态与写回
 * 一张卡 = `Assistant.tavernData`。页面里把可编辑字段收进 [TavernCardForm]，每次改动都
 * `vm.update(assistant.copy(tavernData = form.applyTo(当前卡)))` —— 走 `AssistantDetailVM`
 * 的 `SettingsStore` 写回，和助手页其它字段同一条通道，不额外引 `SettingVM`。
 */
@Composable
fun TavernCharacterCardPage(id: String) {
    val vm: AssistantDetailVM = koinViewModel(parameters = { parametersOf(id) })
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val data = assistant.tavernData
    // 表单是页面的编辑态：只在进入页面时从卡里取一次，之后写回自己那份
    var form by remember(assistant.id, data == null) {
        mutableStateOf(data?.toForm() ?: TavernCardForm())
    }

    fun commit(next: TavernCardForm) {
        form = next
        val base = assistant.tavernData ?: return
        vm.update(assistant.copy(tavernData = next.applyTo(base)))
    }

    fun replaceCard(next: TavernCharacterData) {
        form = next.toForm()
        vm.update(assistant.copy(tavernData = next))
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.tavern_card_page_title)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(innerPadding)
                .padding(bottom = 16.dp)
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (data == null) {
                EmptyCardHint()
                // 没有卡也给「重新导入」入口：用户可以从这里直接把卡贴进来
                CardReimportSection(onReplace = { replaceCard(it) })
                return@Column
            }

            CardHeader(
                form = form,
                data = data,
                fallbackName = assistant.name,
            )

            CharacterCardInfoSection(form = form, onFormChange = { commit(it) })

            GreetingsSection(form = form, onFormChange = { commit(it) })

            DepthPromptSection(form = form, onFormChange = { commit(it) })

            TagsSection(form = form, onFormChange = { commit(it) })

            MetaSection(
                form = form,
                extensionsCount = data.extensions.size,
                onFormChange = { commit(it) },
            )

            AssetsSection(form = form, onFormChange = { commit(it) })

            data.embeddedBook?.let { book ->
                SectionTitle(stringResource(R.string.tavern_book_section_title))
                EmbeddedBookSection(
                    book = book,
                    onEntryUpdate = { updated ->
                        val current = assistant.tavernData ?: return@EmbeddedBookSection
                        val currentBook = current.embeddedBook ?: return@EmbeddedBookSection
                        val entries = currentBook.entries.map { if (it.id == updated.id) updated else it }
                        vm.update(
                            assistant.copy(
                                tavernData = current.copy(embeddedBook = currentBook.copy(entries = entries)),
                            )
                        )
                    },
                    onOpenWorldBook = {
                        navController.navigate(Screen.AssistantInjections(assistant.id.toString()))
                    },
                )
            }

            RegexScriptsSection(
                count = regexScriptCount(data),
                onOpenRegexPage = {
                    navController.navigate(Screen.TavernRegex(assistant.id.toString()))
                },
            )

            CardExportSection(data = data, helperName = assistant.name)

            CardReimportSection(onReplace = { replaceCard(it) })
        }
    }
}

/**
 * 卡头部：名称 + spec 徽章 + 副信息（spec · 世界书条数 · 开场白数）+ 统计徽章 + 标签。
 * 源 :101-232（去掉了那里的导出按钮，导出已经是页面里的独立区块）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardHeader(
    form: TavernCardForm,
    data: TavernCharacterData,
    fallbackName: String,
) {
    val displayName = form.displayName(fallbackName)
    val specLabel = data.spec.removePrefix("chara_card_").uppercase().ifBlank { "CARD" }
    val bookEntriesText = data.embeddedBook?.let {
        stringResource(R.string.tavern_card_book_entries, it.entries.size)
    }
    val greetingCountText = if (form.alternateGreetings.isNotEmpty()) {
        stringResource(R.string.tavern_card_greeting_count, 1 + form.alternateGreetings.size)
    } else {
        null
    }
    val subInfo = listOfNotNull(specLabel, bookEntriesText, greetingCountText).joinToString(" · ")

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CustomColors.listItemColors.containerColor),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BookIcon()
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = specLabel,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                    Text(
                        text = subInfo,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 统计徽章：有内容就点亮（源 :166-189）
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconStatBadge(HugeIcons.File01, form.description.isNotBlank())
                IconStatBadge(HugeIcons.UserCircle, form.personality.isNotBlank())
                IconStatBadge(HugeIcons.MapPin, form.scenario.isNotBlank())
                IconStatBadge(HugeIcons.Message01, form.mesExample.isNotBlank())
                data.embeddedBook?.let { book ->
                    IconStatBadge(HugeIcons.Book01, active = true, count = book.entries.size)
                }
                if (form.alternateGreetings.isNotEmpty()) {
                    IconStatBadge(HugeIcons.Message02, active = true, count = 1 + form.alternateGreetings.size)
                }
            }

            if (form.tags.isNotEmpty()) {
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
            }
        }
    }
}

@Composable
private fun BookIcon() {
    androidx.compose.material3.Icon(
        imageVector = HugeIcons.Book01,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
        tint = MaterialTheme.colorScheme.primary,
    )
}

/** 卡自带正则条数（`extensions.regex_scripts`，导入时已并进 `Assistant.regexes`）。 */
private fun regexScriptCount(data: TavernCharacterData): Int {
    val raw = data.extensionsRaw.ifBlank { return 0 }
    return runCatching {
        val ext = Json.parseToJsonElement(raw) as? JsonObject ?: return 0
        (ext["regex_scripts"] as? JsonArray)?.size ?: 0
    }.getOrDefault(0)
}

/**
 * 助手基本设置页的入口行：有卡才显示，点进角色卡页。
 *
 * 替换掉原来的只读预览入口（`CharacterCardPreviewEntry`），避免两份「角色卡」UI 并存。
 */
@Composable
fun TavernCharacterCardEntry(assistant: Assistant) {
    val navController = LocalNavController.current
    val data = assistant.tavernData ?: return
    CardGroup {
        item(
            onClick = { navController.navigate(Screen.TavernCharacterCard(assistant.id.toString())) },
            leadingContent = { CardGroupIcon(HugeIcons.Share01) },
            headlineContent = { Text(stringResource(R.string.tavern_card_page_title)) },
            supportingContent = {
                val spec = data.spec.removePrefix("chara_card_").uppercase()
                val bookText = data.embeddedBook?.let {
                    stringResource(R.string.tavern_card_book_entries, it.entries.size)
                }
                Text(
                    text = listOfNotNull(
                        data.name.ifBlank { assistant.name.ifBlank { "角色卡" } },
                        spec.takeIf { it.isNotBlank() },
                        bookText,
                    ).joinToString(" · "),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
    }
}
