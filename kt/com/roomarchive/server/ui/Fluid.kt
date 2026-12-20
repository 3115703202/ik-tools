package com.roomarchive.server.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 流体玻璃（v5.5.104）。
 *
 * 和 fluidglass-ui 那个网页同一种观感：深色玻璃底，里面漂着青绿、蓝、紫、品红几团
 * 彩色流体，被玻璃的边缘高光收住。区别是这里全部用原生 canvas 画，不挂 WebView：
 * 每张卡最多 3 个径向渐变，实测 12.5fps 推进相位就够慢，列表滚动不掉帧。
 *
 * 时钟是全局单例，所有玻璃共用同一个相位，避免每张卡各漂各的显得乱。
 */
object FluidClock {
    /** 0..1 循环相位，由 IKApp 每 80ms 推一格 */
    val phase = mutableFloatStateOf(0f)

    /** 低内存机 / 省电模式关掉漂移，保留静态流体 */
    @Volatile
    var enabled = true
}

/** 深色：青绿、蓝、紫、品红（照 fluidglass-ui demo 的配色） */
private val DARK_FLUID = listOf(
    Color(0xFF22E3C3),
    Color(0xFF2DD4BF),
    Color(0xFF22D3EE),
    Color(0xFF3B82F6),
    Color(0xFF8B5CF6),
    Color(0xFFE4478C)
)

/** 浅色：同色系压淡，避免在白底上糊成一团 */
private val LIGHT_FLUID = listOf(
    Color(0xFF7FB2FF),
    Color(0xFF7FE3D2),
    Color(0xFFA78BFA),
    Color(0xFFFFB38A)
)

/**
 * 在当前位置画流体色团。调用方负责 clip 与底色。
 *
 * @param seed      每张卡固定的起始相位，让相邻卡片颜色错开
 * @param time      0..1 全局相位
 * @param intensity 按下时略微加亮
 */
fun DrawScope.drawFluidGlass(seed: Int, time: Float, dark: Boolean, intensity: Float = 1f) {
    if (size.width <= 0f || size.height <= 0f) return
    val pal = if (dark) DARK_FLUID else LIGHT_FLUID
    val w = size.width
    val h = size.height
    val base = (seed and 0x0F) * 0.137f
    val blobs = if (dark) 3 else 2
    for (i in 0 until blobs) {
        val ph = (time + base + i * 0.37f) % 1f
        val ang = ph * 6.2831853f + i * 2.1f + base * 6.2831853f
        val cx = w * (0.5f + 0.46f * cos(ang))
        val cy = h * (0.5f + 0.62f * sin(ang * 0.83f + i))
        val radius = max(w, h) * (0.62f + 0.2f * i)
        val col = pal[(seed + i * 3) % pal.size]
        val a = (if (dark) 0.66f else 0.30f) * intensity
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    col.copy(alpha = a),
                    col.copy(alpha = a * 0.34f),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = radius
            ),
            blendMode = if (dark) BlendMode.Screen else BlendMode.SrcOver
        )
    }
}

/** 铺满父容器的流体层，放在底色之上、内容之下 */
@Composable
fun BoxScope.FluidLayer(seed: Int, dark: Boolean, intensity: Float = 1f) {
    val t = FluidClock.phase.floatValue
    Canvas(Modifier.matchParentSize()) {
        drawFluidGlass(seed, if (FluidClock.enabled) t else 0.35f, dark, intensity)
    }
}

/**
 * 触点高光（参照 React Bits 的 SpotlightCard）：手指按在哪，哪里亮一团冷白光，
 * 松开 240ms 内淡掉。位置来自 GlassCard 的 pointerInput。
 */
@Composable
fun BoxScope.SpotlightLayer(center: Offset, alpha: Float) {
    if (alpha <= 0.01f || center == Offset.Unspecified) return
    Canvas(Modifier.matchParentSize()) {
        val r = 240.dp.toPx()
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.26f * alpha),
                    Color(0xFF8FD9FF).copy(alpha = 0.12f * alpha),
                    Color.Transparent
                ),
                center = center,
                radius = r
            ),
            radius = r,
            center = center
        )
    }
}

/**
 * 点击水波（参照 SplashCursor）：松手时从触点往外走两圈细光环，680ms 走完，
 * 只画描边不填充，压在内容之上，不挡点击。
 */
@Composable
fun BoxScope.RippleLayer(center: Offset, t: Float) {
    if (t >= 1f || center == Offset.Unspecified) return
    Canvas(Modifier.matchParentSize()) {
        for (i in 0..1) {
            val p = t - i * 0.16f
            if (p <= 0f || p >= 1f) continue
            val r = size.minDimension * 0.52f * p
            drawCircle(
                color = Color.White.copy(alpha = 0.30f * (1f - p)),
                radius = r,
                center = center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx())
            )
        }
    }
}
