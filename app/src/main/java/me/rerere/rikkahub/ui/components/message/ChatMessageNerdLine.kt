package me.rerere.rikkahub.ui.components.message

/**
 * 消息底部的技术统计（本项目：整份取自扩展规范）。
 *
 * 上游版本是「点击弹出 RichTooltip + 累计值/上下文窗口」那套：多轮工具调用时行内显示的是
 * 最后一次请求的占用，而气泡下面的数字和累计值对不上，用户看着就是"token 计数不对"。
 * 扩展规范这版只显示这一条消息的实际用量：输入 / 缓存命中率 / 输出 / tok-s / 耗时，
 * 一眼能对上账单，所以直接照搬。
 */

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.datetime.toJavaLocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.adjustSeparatedCachePromptTokens
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.BookOpen02
import me.rerere.hugeicons.stroke.Clock02
import me.rerere.hugeicons.stroke.Download04
import me.rerere.hugeicons.stroke.Upload02
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.utils.formatNumber
import kotlin.math.roundToInt
import me.rerere.rikkahub.utils.toFixed
import java.time.Duration

/** 本项目：统计一条正文消息的非空白字符数（不含思考区/工具调用）。 */
internal fun countVisibleBodyChars(message: UIMessage): Int =
    message.parts
        .filterIsInstance<UIMessagePart.Text>()
        .sumOf { part -> part.text.count { !it.isWhitespace() } }

/**
 * 显示消息的字数与技术统计信息（默认在助手正文下显示正文字数）
 */
@Composable
fun ChatMessageNerdLine(
    message: UIMessage,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f),
) {
    val settings = LocalSettings.current.displaySetting
    val bodyChars = remember(message.role, message.parts) {
        if (message.role == MessageRole.ASSISTANT) countVisibleBodyChars(message) else 0
    }

    ProvideTextStyle(MaterialTheme.typography.labelSmall.copy(color = color)) {
        CompositionLocalProvider(LocalContentColor provides color) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = modifier.padding(horizontal = 4.dp),
            ) {
                if (bodyChars > 0) {
                    StatsItem(
                        icon = {
                            Icon(
                                imageVector = HugeIcons.BookOpen02,
                                contentDescription = "字数",
                                tint = color,
                                modifier = Modifier.size(12.dp)
                            )
                        },
                        content = {
                            Text(text = "${bodyChars.formatNumber()} 字")
                        }
                    )
                }
                // 显示前再做一次「未命中 + 命中」归一化：解析层已经修了，但历史消息里
                // 存的是修正前的数字（命中数大于输入），不修正会继续显示 6912% 这种命中率
                val usage = message.usage?.adjustSeparatedCachePromptTokens()
                if (settings.showTokenUsage && usage != null) {
                    // Input tokens
                    StatsItem(
                        icon = {
                            Icon(
                                imageVector = HugeIcons.Upload02,
                                contentDescription = "Input",
                                tint = color,
                                modifier = Modifier.size(12.dp)
                            )
                        },
                        content = {
                            Text(text = "${usage.promptTokens.formatNumber()} tokens")
                            // Cached tokens（DeepSeek prompt_cache_hit_tokens 等）；总量有效时附带命中率
                            if (usage.cachedTokens > 0) {
                                val hitRate = if (usage.promptTokens > 0) {
                                    " / ${(usage.cachedTokens * 100f / usage.promptTokens).roundToInt()}%"
                                } else ""
                                Text(
                                    text = "(${usage.cachedTokens.formatNumber()} cached$hitRate)"
                                )
                            }
                        }
                    )
                    // Output tokens
                    StatsItem(
                        icon = {
                            Icon(
                                imageVector = HugeIcons.Download04,
                                contentDescription = "Output",
                                modifier = Modifier.size(12.dp)
                            )
                        },
                        content = {
                            Text(text = "${usage.completionTokens.formatNumber()} tokens")
                        }
                    )
                    // TPS
                    // 旧消息没有记录生成耗时，退回用创建到完成的总时长估算
                    val durationMillis = message.finishedAt?.let { finishedAt ->
                        message.generationTimeMs ?: Duration.between(
                            message.createdAt.toJavaLocalDateTime(),
                            finishedAt.toJavaLocalDateTime()
                        ).toMillis()
                    }
                    if (durationMillis != null && durationMillis > 0) {
                        val tps = usage.completionTokens.toFloat() / durationMillis * 1000
                        val seconds = (durationMillis / 1000f).toFixed(1)
                        StatsItem(
                            icon = {
                                Icon(
                                    imageVector = HugeIcons.Zap,
                                    contentDescription = "Speed",
                                    modifier = Modifier.size(12.dp)
                                )
                            },
                            content = {
                                Text(text = "${tps.toFixed(1)} tok/s")
                            }
                        )

                        StatsItem(
                            icon = {
                                Icon(
                                    imageVector = HugeIcons.Clock02,
                                    contentDescription = "Duration",
                                    modifier = Modifier.size(12.dp)
                                )
                            },
                            content = {
                                Text(text = "${seconds}s")
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun StatsItem(
    icon: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        icon()
        content()
    }
}
