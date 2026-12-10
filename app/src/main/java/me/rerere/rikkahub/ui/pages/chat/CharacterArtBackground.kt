package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import me.rerere.rikkahub.data.ai.SceneCharacterMatch
import me.rerere.rikkahub.data.ai.scanLastSceneCharacter
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.files.CharacterArtResult
import me.rerere.rikkahub.data.files.characterArtContentVersion
import me.rerere.rikkahub.data.files.resolveCharacterArt
import me.rerere.rikkahub.data.model.Conversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 底部遮挡尺寸: 纯黑区域约等于未展开时输入栏的高度(略高), 上方 48dp 为渐变过渡
private val BOTTOM_COVER_SOLID = 120.dp
private val BOTTOM_COVER_FADE = 48.dp

private data class ResolvedCharacterArt(
    val result: CharacterArtResult,
    val cacheKey: String? = null,
)

/**
 * 聊天页背景（移植自源仓库 ui/pages/chat/Background.kt 的角色立绘分支）
 *
 * 助手开启「角色立绘背景」且命中立绘时，按 AI 标记的出场角色切换立绘；
 * 其余情况（未开启 / 未命中 / 无标记）原样委派给上游的 [AssistantBackground]，
 * 表现与上游完全一致。
 *
 * 场景来源两路（源仓库 `Background.kt:47,71` 的 `scrollMatch`）：
 * - `scrollMatch`：往上翻阅历史时，视口中心那一轮的场景（[rememberScrollSceneMatch]）；
 * - `activeMatch`：停在底部时按最后一条回复识别的场景。
 * 滚动翻阅优先，`scrollMatch == null` 时回落到最新场景。
 */
@Composable
fun CharacterArtBackground(
    setting: Settings,
    conversation: Conversation?,
    modifier: Modifier,
    generating: Boolean = false, // 是否正在生成回复: 生成中不重新识别, 背景保持上次结果
    listState: LazyListState? = null, // 列表状态：给「滚动翻阅跟随场景」用，null = 不跟随
) {
    val assistant = setting.getCurrentAssistant()

    // 未开启: 直接走上游原生背景链路
    if (!assistant.useCharacterBackground) {
        AssistantBackground(setting = setting, modifier = modifier)
        return
    }

    val context = LocalContext.current

    val lastNode = conversation?.messageNodes?.lastOrNull()
    val lastMessage = lastNode?.messages?.getOrNull(lastNode.selectIndex)

    // 识别时机: 进入对话页(历史加载完成)时识别一次; 每条回复生成结束时识别一次; 切换分支时重新识别。
    // 是否在生成由页面传入(生成 job 状态), 不用 finishedAt 推断——编辑消息产生的新分支没有
    // finishedAt, 会被误判成"生成中"而永久拒绝识别。
    var activeMatch by remember { mutableStateOf<SceneCharacterMatch?>(null) }
    LaunchedEffect(conversation?.id, lastMessage?.id, lastMessage?.finishedAt, generating) {
        val conv = conversation ?: return@LaunchedEffect
        if (generating) return@LaunchedEffect // 流式输出中: 不识别
        activeMatch = withContext(Dispatchers.IO) {
            scanLastSceneCharacter(
                conv.messageNodes.mapNotNull { it.messages.getOrNull(it.selectIndex) }
            )?.takeIf { it.closed }
        }
    }

    // 滚动翻阅时正在看的那一轮（停在底部/最新一条时为 null）
    val scrollMatch = rememberScrollSceneMatch(listState = listState, conversation = conversation)

    // 生效场景: 滚动翻阅时优先使用所看轮次的场景, 否则使用最新识别结果（源仓库 Background.kt:71）
    val effectiveMatch = scrollMatch ?: activeMatch

    // 异步解析立绘(每个角色/场景等级只处理一次, 不会随流式 chunk 重复);
    // key 里带上内容版本号, 重新导入同名立绘后也会重新解析
    val characterArt = produceState<ResolvedCharacterArt?>(
        initialValue = null,
        effectiveMatch?.name,
        effectiveMatch?.variants?.joinToString("|"),
        assistant.useCharacterBackground,
        characterArtContentVersion.longValue,
    ) {
        val match = effectiveMatch
        if (match == null || !assistant.useCharacterBackground) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val result = resolveCharacterArt(context, match)
            val cacheKey = (result as? CharacterArtResult.Found)?.file?.let { file ->
                "${file.absolutePath}:${file.lastModified()}:${file.length()}"
            }
            ResolvedCharacterArt(result = result, cacheKey = cacheKey)
        }
    }

    val resolvedArt = characterArt.value
    val characterFound = resolvedArt?.result as? CharacterArtResult.Found
    val characterFile = characterFound?.file
    val characterCacheKey = resolvedArt?.cacheKey

    // 角色立绘命中: 优先于其余一切背景(渐变/助手静态背景)
    if (characterFile != null) {
        val backgroundColor = MaterialTheme.colorScheme.background
        val targetArt = remember(characterFile, characterCacheKey) { characterFile to characterCacheKey }
        Box(modifier = modifier) {
            // 换场景/换角色时淡入淡出：只在文件变化时重组这一层，
            // 流式输出与滚动过程中的其余状态变化不会重画背景
            Crossfade(
                targetState = targetArt,
                animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                label = "character-art",
            ) { (file, cacheKey) ->
                val imageRequest = remember(context, file, cacheKey) {
                    ImageRequest.Builder(context)
                        .data(file)
                        .apply { if (cacheKey != null) memoryCacheKey(cacheKey) }
                        .build()
                }
                AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(assistant.backgroundOpacity.coerceIn(0f, 1f))
                )
            }

            // 全屏渐变遮罩(可在助手设置中关闭, 关闭后显示原图)
            // 遮罩本体与静态背景分支共用 BackgroundScrim(:Background.kt), 这里不另画一层
            if (assistant.showBackgroundScrim) {
                BackgroundScrim(backgroundColor = backgroundColor)
            }

            // 底部遮挡: 立绘的差分标签命中配置里开启了"底部遮挡"的标签时生效
            val coverNames = remember(assistant.backgroundArtConfig.labels) {
                assistant.backgroundArtConfig.labels
                    .filter { it.bottomCover }
                    .map { it.name.trim().lowercase() }
                    .filter { it.isNotEmpty() }
                    .toSet()
            }
            if (characterFound.variants.any { it in coverNames }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(BOTTOM_COVER_SOLID + BOTTOM_COVER_FADE)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to Color.Transparent,
                                    (BOTTOM_COVER_FADE / (BOTTOM_COVER_SOLID + BOTTOM_COVER_FADE)) to Color.Black,
                                    1f to Color.Black,
                                )
                            )
                        )
                )
            }
        }
        return
    }

    // 未命中: 与上游完全一致的原生背景链路
    AssistantBackground(setting = setting, modifier = modifier)
}
