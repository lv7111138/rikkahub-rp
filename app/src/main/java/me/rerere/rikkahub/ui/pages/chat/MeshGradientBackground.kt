package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Gemini 风格动态渐变背景。
 *
 * 原理:
 *  1. 底层一个线性渐变(顶部偏蓝、底部偏白)。
 *  2. 上面叠几个 radialGradient 光斑(中心有色 → 边缘透明),天生就是柔的。
 *  3. 每个光斑用一个独立周期的无限动画,沿正弦/余弦轨迹缓慢漂移。
 *
 * 不依赖 Modifier.blur,全 API 级别可用,性能也更好。
 */
@Composable
fun MeshGradientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    // 本项目：切后台或页面未 RESUMED 时暂停无限帧动画，并把 4 个光斑的 radialGradient 缓存到 drawWithCache 中，
    // 避免每帧重新分配 4 个 Shader 以及切后台后持续空转
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)

    val p1State: State<Float>
    val p2State: State<Float>
    val p3State: State<Float>
    val p4State: State<Float>
    if (isResumed) {
        val transition = rememberInfiniteTransition(label = "aurora")

        // 每个光斑一个相位(0..2π),不同时长 → 错落漂移,避免整齐划一
        // 增加 loops 参数，按需放大目标值和总动画时长
        @Composable
        fun phase(durationMillis: Int, loops: Int, label: String) = transition.animateFloat(
            initialValue = 0f,
            targetValue = (2 * PI * loops).toFloat(),
            animationSpec = infiniteRepeatable(tween(durationMillis * loops, easing = LinearEasing)),
            label = label,
        )
        // 针对各自身上的乘数，传入消除小数所需的最小公倍数圈数
        p1State = phase(5_500, loops = 20, "p1") // 1.15 对应 20 圈 (总长 110秒)
        p2State = phase(7_000, loops = 1,  "p2") // 1.0  对应 1 圈
        p3State = phase(8_500, loops = 10, "p3") // 0.9  对应 10 圈 (总长 85秒)
        p4State = phase(6_200, loops = 10, "p4") // 1.1  对应 10 圈 (总长 62秒)
    } else {
        p1State = remember { mutableFloatStateOf(0f) }
        p2State = remember { mutableFloatStateOf(0f) }
        p3State = remember { mutableFloatStateOf(0f) }
        p4State = remember { mutableFloatStateOf(0f) }
    }

    val dark = LocalDarkMode.current
    val baseBrush = remember(dark) {
        val baseGradient = if (dark) {
            // 暗色:顶部深蓝,向下渐隐到接近纯黑
            arrayOf(
                0.0f to Color(0xFF1B2A45),
                0.22f to Color(0xFF15223A),
                0.45f to Color(0xFF0D1626),
                0.65f to Color(0xFF0A0F18),
                1.0f to Color(0xFF080B12),
            )
        } else {
            // 亮色:顶部偏蓝,向下渐隐到白
            arrayOf(
                0.0f to Color(0xFFAFD0F2),
                0.22f to Color(0xFFCBE0F6),
                0.45f to Color(0xFFF1F7FD),
                0.65f to Color(0xFFFFFFFF),
                1.0f to Color(0xFFFFFFFF),
            )
        }
        Brush.verticalGradient(colorStops = baseGradient)
    }

    // 光斑配色(蓝 / 青 / 淡蓝 / 暖色)及浓度,亮暗各一套
    val blobBlue = if (dark) Color(0xFF3E6FB0) else Color(0xFF9EC5F0)
    val blobTeal = if (dark) Color(0xFF2E7D74) else Color(0xFFA8E6E0)
    val blobLightBlue = if (dark) Color(0xFF4A6E96) else Color(0xFFB6D7F2)
    val blobWarm = if (dark) Color(0xFF7C5F9E) else Color(0xFFFFC8D2)
    val alphaBlue = if (dark) 0.56f else 0.72f
    val alphaTeal = if (dark) 0.44f else 0.56f
    val alphaLightBlue = if (dark) 0.48f else 0.62f
    val alphaWarm = if (dark) 0.32f else 0.42f

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBrush),
    ) {
        Spacer(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    // 光斑半径取屏幕较长边的比例,够大才柔
                    val r = maxOf(w, h)
                    val rBlue = r * 0.36f
                    val rTeal = r * 0.28f
                    val rLightBlue = r * 0.30f
                    val rWarm = r * 0.26f

                    val brushBlue = Brush.radialGradient(
                        colors = listOf(blobBlue.copy(alpha = alphaBlue), Color.Transparent),
                        center = Offset.Zero,
                        radius = rBlue.coerceAtLeast(1f),
                    )
                    val brushTeal = Brush.radialGradient(
                        colors = listOf(blobTeal.copy(alpha = alphaTeal), Color.Transparent),
                        center = Offset.Zero,
                        radius = rTeal.coerceAtLeast(1f),
                    )
                    val brushLightBlue = Brush.radialGradient(
                        colors = listOf(blobLightBlue.copy(alpha = alphaLightBlue), Color.Transparent),
                        center = Offset.Zero,
                        radius = rLightBlue.coerceAtLeast(1f),
                    )
                    val brushWarm = Brush.radialGradient(
                        colors = listOf(blobWarm.copy(alpha = alphaWarm), Color.Transparent),
                        center = Offset.Zero,
                        radius = rWarm.coerceAtLeast(1f),
                    )

                    onDrawBehind {
                        val p1 = p1State.value
                        val p2 = p2State.value
                        val p3 = p3State.value
                        val p4 = p4State.value

                        // 光斑全部聚在顶部,向下渐隐,保留下半屏留白
                        // 顶部蓝(主色,横向缓慢漂移)
                        translate(
                            left = w * 0.48f + sin(p1) * w * 0.38f,
                            top = h * 0.08f + cos(p1 * 1.15f) * h * 0.18f,
                        ) {
                            drawCircle(brush = brushBlue, radius = rBlue, center = Offset.Zero)
                        }
                        // 左上青绿点缀
                        translate(
                            left = w * 0.18f + sin(p2 + PI.toFloat() * 0.55f) * w * 0.30f,
                            top = h * 0.24f + cos(p2) * h * 0.20f,
                        ) {
                            drawCircle(brush = brushTeal, radius = rTeal, center = Offset.Zero)
                        }
                        // 右上淡蓝
                        translate(
                            left = w * 0.82f + sin(p3 + PI.toFloat() * 0.9f) * w * -0.34f,
                            top = h * 0.12f + cos(p3 * 0.9f) * h * 0.18f,
                        ) {
                            drawCircle(brush = brushLightBlue, radius = rLightBlue, center = Offset.Zero)
                        }
                        // 暖色光斑给运动提供更明显的色彩参照
                        translate(
                            left = w * 0.58f + sin(p4 + PI.toFloat() * 1.25f) * w * 0.28f,
                            top = h * 0.34f + cos(p4 * 1.1f) * h * 0.16f,
                        ) {
                            drawCircle(brush = brushWarm, radius = rWarm, center = Offset.Zero)
                        }
                    }
                }
        )

        content()
    }
}
