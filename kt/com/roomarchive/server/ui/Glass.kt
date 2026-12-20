package com.roomarchive.server.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlinx.coroutines.launch
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * 液态玻璃共用组件（全项目统一外观，页面不要自己拼背景）。
 * 结构：底色 → 自上而下高光渐变 → 1px 半透明描边 → 可选顶部内高光。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = CardShape,
    tint: Color = Tok.glass,
    edge: Color = Tok.glassEdge,
    // 只有传了采样源才走真实背景模糊；普通卡片保持原来的轻量绘制，不全局铺玻璃。
    hazeState: HazeState? = null,
    padding: PaddingValues = PaddingValues(0.dp),
    // v5.5.104：默认每张玻璃卡都带流体色团；极小的按钮传 false 免得糊
    fluid: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.968f else 1f, tween(90), label = "press")

    // v5.5.103：浅色与深色分两套材质。
    // 浅色以前拿 48% 的 Tok.card（近白）当底，叠在同样近白的背景上，结果就是一块灰白，
    // 看上去跟没做玻璃一样；现在浅色改纯白 + 低透明，靠顶部高光、亮边和更轻的阴影立体积。
    val baseColor = if (Tok.dark) {
        // v5.5.104：深色底压到近黑，流体色团才透得出来（照 fluidglass-ui 的观感）
        Color(0xFF070B12).copy(
            alpha = when {
                hazeState != null -> if (pressed) 0.50f else 0.40f
                pressed -> 0.72f
                else -> 0.62f
            }
        )
    } else {
        Color.White.copy(
            alpha = when {
                hazeState != null -> if (pressed) 0.46f else 0.32f
                pressed -> 0.64f
                else -> 0.42f
            }
        )
    }
    val sheen = if (Tok.dark) (if (pressed) 0.18f else 0.11f) else (if (pressed) 0.46f else 0.38f)
    val bottomShade = if (Tok.dark) 0.26f else 0.075f
    var base = modifier
        .scale(scale)
        .shadow(
            if (Tok.dark) 14.dp else 10.dp,
            shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = if (Tok.dark) 0.42f else 0.10f),
            spotColor = Tok.accent.copy(alpha = if (Tok.dark) 0.24f else 0.11f)
        )
        .clip(shape)
    if (hazeState != null) {
        base = base.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = baseColor,
                tints = listOf(
                    HazeTint(Color.White.copy(alpha = if (Tok.dark) 0.08f else 0.22f)),
                    HazeTint(Tok.accent.copy(alpha = if (Tok.dark) 0.04f else 0.07f))
                ),
                blurRadius = 20.dp,
                noiseFactor = 0.06f,
                fallbackTint = HazeTint(baseColor.copy(alpha = if (Tok.dark) 0.92f else 0.94f))
            )
        )
    }
    base = base
        .background(baseColor, shape)
        .background(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = sheen),
                0.28f to Color.White.copy(alpha = if (Tok.dark) 0.045f else 0.12f),
                0.62f to Color.Transparent,
                1f to Color.Black.copy(alpha = bottomShade)
            ), shape
        )
        .background(
            Brush.horizontalGradient(
                listOf(
                    Color.White.copy(alpha = if (Tok.dark) 0.05f else 0.10f),
                    Color.Transparent,
                    Tok.accent.copy(alpha = if (Tok.dark) 0.02f else 0.05f)
                )
            ), shape
        )
        .border(
            1.2.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (Tok.dark) 0.58f else 0.98f),
                    edge.copy(alpha = if (Tok.dark) 0.42f else 0.58f),
                    Color.White.copy(alpha = if (Tok.dark) 0.08f else 0.34f)
                )
            ), shape
        )
    val clickMod = if (onClick != null) {
        base.clickable(interactionSource = interaction, indication = null) { onClick() }
    } else base

    val seed = remember { (0..11).random() }
    // v5.5.105：参考 React Bits 的 SpotlightCard / SplashCursor —— 按下处亮一团冷白光，
    // 松手走两圈水波。位置只观察不消费，clickable 照常触发。
    val scope = rememberCoroutineScope()
    var pressPos by remember { mutableStateOf(Offset.Unspecified) }
    val spot = remember { Animatable(0f) }
    val ripple = remember { Animatable(1f) }
    val touch = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            pressPos = down.position
            scope.launch { spot.animateTo(1f, tween(110)) }
            waitForUpOrCancellation()
            scope.launch {
                spot.animateTo(0f, tween(240))
                ripple.snapTo(0f)
                ripple.animateTo(1f, tween(680, easing = LinearOutSlowInEasing))
            }
        }
    }
    Box(clickMod.then(touch)) {
        // 流体层在底色之上、文字之下；按下时加亮一点
        if (fluid) FluidLayer(seed = seed, dark = Tok.dark, intensity = if (pressed) 1.18f else 1f)
        SpotlightLayer(center = pressPos, alpha = spot.value)
        Box(Modifier.padding(padding)) { content() }
        RippleLayer(center = pressPos, t = ripple.value)
    }
}

/**
 * 全应用统一玻璃材质（v5.5.102 起）。
 *
 * 所有卡片、胶囊、输入框、顶栏、导航块都用这一个修饰符，材质与 Java 侧
 * Tools.liquidGlassCard() 的六层完全对齐：
 *   半透明底 → 顶部高光 → 中部横向反光 → 底部内阴影 → 亮边 → 冷光内圈
 * 纯 canvas 绘制，不吃 RenderEffect，列表滚动不额外掉帧；需要真背景模糊的浮层
 * 再叠 hazeEffect（导航栏、首页 hero 这类数量固定的位置）。
 *
 * @param radius   圆角，跟卡片令牌对齐
 * @param strength 材质强度，1f 为卡片；小胶囊 0.8f，浮层 1.15f
 * @param border   是否画亮边与冷光内圈（纯色底块可关）
 */
fun Modifier.glassSurface(
    radius: Dp = Tok.rCard,
    strength: Float = 1f,
    border: Boolean = true
): Modifier {
    val s = strength.coerceIn(0.35f, 1.6f)
    return this
        .clip(RoundedCornerShape(radius))
        .drawBehind {
            val r = CornerRadius(radius.toPx(), radius.toPx())
            val dark = Tok.dark
            // 1 底：深色蓝黑玻璃 / 浅色纯白低透明（浅色背景加深后才透得出层次）
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(
                        if (dark) Color(0xFF2A3246).copy(alpha = 0.27f) else Color.White.copy(alpha = 0.46f),
                        if (dark) Color(0xFF242B3B).copy(alpha = 0.17f) else Color.White.copy(alpha = 0.26f)
                    )
                ),
                cornerRadius = r
            )
            // 2 顶部高光：浅色下这是玻璃“反光”的主要来源
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (dark) 0.17f * s else 0.42f * s),
                    0.34f to Color.White.copy(alpha = if (dark) 0.035f * s else 0.12f * s),
                    0.72f to Color.Transparent
                ),
                cornerRadius = r
            )
            // 3 中部横向反光带
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    listOf(
                        Color.White.copy(alpha = if (dark) 0.035f * s else 0.10f * s),
                        Color.White.copy(alpha = if (dark) 0.075f * s else 0.16f * s),
                        Color.White.copy(alpha = if (dark) 0.03f * s else 0.08f * s)
                    )
                ),
                cornerRadius = r
            )
            // 4 底部内阴影：浅色压得很淡，否则就成灰块
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0.55f to Color.Transparent,
                    1f to Color.Black.copy(alpha = if (dark) 0.20f else 0.05f)
                ),
                cornerRadius = r
            )
            if (border) {
                // 5 亮边：浅色是白到透明的强反光，深色保留冷灰
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = if (dark) 0.55f * s else 0.95f * s),
                            if (dark) Tok.glassEdge.copy(alpha = 0.38f) else Color(0xFF2F6BFF).copy(alpha = 0.20f * s),
                            Color.White.copy(alpha = if (dark) 0.07f else 0.42f * s)
                        )
                    ),
                    cornerRadius = r,
                    style = Stroke(width = 1.2.dp.toPx())
                )
                // 6 冷光内圈
                val inset = 1.6.dp.toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            Tok.accentSoft.copy(alpha = if (dark) 0.20f * s else 0.16f * s),
                            Color.Transparent,
                            Tok.accentAlt.copy(alpha = if (dark) 0.10f * s else 0.07f * s)
                        )
                    ),
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    cornerRadius = CornerRadius(max(0f, radius.toPx() - inset)),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }
}

/** 纯装饰的顶部内高光条 */
@Composable
fun TopSheen(modifier: Modifier = Modifier, alpha: Float = 0.18f) {    Box(
        modifier
            .background(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = alpha), Color.Transparent)),
                RoundedCornerShape(50)
            )
    )
}
