package com.roomarchive.server.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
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
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.968f else 1f, tween(90), label = "press")
    // v5.0.39：更透的底 + 顶部高光 + 底部内阴影 + 外投影，做出真实玻璃厚度。
    val fill = when {
        hazeState != null -> if (pressed) 0.30f else 0.20f
        pressed -> 0.64f
        else -> 0.48f
    }
    val sheen = when {
        hazeState != null -> if (pressed) 0.20f else 0.13f
        pressed -> 0.26f
        else -> 0.18f
    }
    var base = modifier
        .scale(scale)
        .shadow(
            16.dp,
            shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.55f),
            spotColor = Tok.accent.copy(alpha = 0.24f)
        )
        .clip(shape)
    if (hazeState != null) {
        base = base.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = Tok.card.copy(alpha = if (Tok.dark) 0.34f else 0.48f),
                tints = listOf(HazeTint(Color.White.copy(alpha = 0.08f))),
                blurRadius = 20.dp,
                noiseFactor = 0.06f,
                fallbackTint = HazeTint(Tok.card.copy(alpha = 0.92f))
            )
        )
    }
    base = base
        .background(Tok.card.copy(alpha = fill), shape)
        .background(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = sheen),
                0.30f to Color.White.copy(alpha = 0.045f),
                0.62f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.22f)
            ), shape
        )
        .background(
            Brush.horizontalGradient(
                listOf(
                    Color.White.copy(alpha = 0.055f),
                    Color.Transparent,
                    Color.White.copy(alpha = 0.035f)
                )
            ), shape
        )
        .border(
            1.2.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.58f),
                    edge.copy(alpha = 0.42f),
                    Color.White.copy(alpha = 0.08f)
                )
            ), shape
        )
    val clickMod = if (onClick != null) {
        base.clickable(interactionSource = interaction, indication = null) { onClick() }
    } else base

    Box(clickMod.padding(padding)) { content() }
}

/** 纯装饰的顶部内高光条 */
@Composable
fun TopSheen(modifier: Modifier = Modifier, alpha: Float = 0.18f) {
    Box(
        modifier
            .background(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = alpha), Color.Transparent)),
                RoundedCornerShape(50)
            )
    )
}
