package com.roomarchive.server.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.roomarchive.server.P2
import kotlin.math.abs

/**
 * 5.5.45 动效底座。
 *
 * 页面切换不是再叠一个 scale，而是四层同时工作：
 * 1. Pager 负责横向位移；
 * 2. 页面内容反向视差 + 轻微旋转 + 透明度衰减，形成前后景深度；
 * 3. 全局环境光跟随页码漂移，背景不是死图；
 * 4. 导航指示块连续滑动并随拖动速度横向拉伸。
 *
 * 所有动效都尊重系统“减少动态效果”设置。
 */
@Composable
fun rememberMotionEnabled(): Boolean {
    val ctx = LocalContext.current
    // 稳定模式（崩溃回落后自动打开）下一律不动画，先把界面能开这件事保住。
    return remember(ctx) { !P2.reduceMotion(ctx) && !com.roomarchive.server.SafeMode.calm(ctx) }
}

/**
 * 翻页侧倾强度的设备系数（5.5.142）：
 * 3D 旋转在低端机/低内存机上是真金白银的 GPU 开销，这里按低内存与 isLowRamDevice 降档，
 * 只减弱角度，不取消翻页本身（位移和透明度保留，观感不会突变）。
 */
fun depthFactor(ctx: android.content.Context): Float = try {
    val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    val info = android.app.ActivityManager.MemoryInfo()
    am.getMemoryInfo(info)
    val totalGb = info.totalMem / 1024.0 / 1024.0 / 1024.0
    when {
        am.isLowRamDevice -> 0.3f
        totalGb < 3.5 -> 0.55f
        totalGb < 4.5 -> 0.8f
        else -> 1f
    }
} catch (t: Throwable) { 1f }

/** 直接读 Pager 状态，状态变化只触发图层重绘，不重组整页内容。 */
fun Modifier.pageDepth(pager: PagerState, page: Int, enabled: Boolean, depth: Float = 1f): Modifier = graphicsLayer {
    if (!enabled) return@graphicsLayer
    val offset = (page - (pager.currentPage + pager.currentPageOffsetFraction)).coerceIn(-1.2f, 1.2f)
    val a = abs(offset).coerceIn(0f, 1f)
    translationX = 0f
    translationY = a * 10.dp.toPx()
    alpha = (1f - a * 0.16f).coerceAtLeast(0.84f)
    val tilt = 3f * depth
    rotationY = (-offset * tilt).coerceIn(-tilt, tilt)
    cameraDistance = 14f * density
    clip = true
}

fun Modifier.pageEdgeShade(pager: PagerState, page: Int, enabled: Boolean): Modifier = drawWithContent {
    drawContent()
    if (!enabled) return@drawWithContent
    val offset = (page - (pager.currentPage + pager.currentPageOffsetFraction)).coerceIn(-1.2f, 1.2f)
    val a = abs(offset).coerceIn(0f, 1f)
    if (a <= 0.01f) return@drawWithContent
    drawRect(
        brush = Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = 0.26f * a),
            0.34f to Color.Transparent,
            0.66f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.26f * a)
        )
    )
}

/** 页面纵深层：只改位移/透明度/角度，不做夸张缩放。 */
fun Modifier.pageDepth(offset: Float, enabled: Boolean, depth: Float = 1f): Modifier = graphicsLayer {
    if (!enabled) return@graphicsLayer
    val a = abs(offset).coerceIn(0f, 1f)
    // 横向位移交给 Pager；这里只做纵向下沉与轻微 3D 侧倾，避免两页内容互相叠字。
    translationX = 0f
    translationY = a * 10.dp.toPx()
    alpha = (1f - a * 0.16f).coerceAtLeast(0.84f)
    val tilt = 3f * depth
    rotationY = (-offset * tilt).coerceIn(-tilt, tilt)
    cameraDistance = 14f * density
    clip = true
    transformOrigin = TransformOrigin(0.5f, 0.5f)
}

/** 页面边缘遮罩：越靠近两侧越暗，让相邻页有前后关系。 */
fun Modifier.pageEdgeShade(offset: Float, enabled: Boolean): Modifier = drawWithContent {
    drawContent()
    if (!enabled) return@drawWithContent
    val a = abs(offset).coerceIn(0f, 1f)
    if (a <= 0.01f) return@drawWithContent
    drawRect(
        brush = Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = 0.26f * a),
            0.34f to Color.Transparent,
            0.66f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.26f * a)
        )
    )
}

/** 首页/卡片的错峰入场：淡入 + 上浮，避免整页一次性蹦出来。 */
@Composable
fun Reveal(
    visible: Boolean,
    delayMs: Int = 0,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val motion = rememberMotionEnabled()
    // 5.5.111：切过一次语言之后不再重播入场，避免整页重组和动画叠在一起。
    val langTick = LangTick.version
    val show = visible || !motion || langTick > 0
    // v5.5.105 的 RenderEffect 模糊收拢在 5.5.111 撤掉：
    // 它会在这块内容外面挂一层 RenderEffect，而卡片内部还有 Haze 的 RenderEffect，
    // 两层硬件层嵌套在部分机型上直接崩在渲染线程（日志里没有 Java 堆栈，正是切完
    // 英文回首页时首页重新组合、模糊层重新套上的那一瞬间）。淡入 + 上浮保留。
    val t by animateFloatAsState(
        targetValue = if (show) 1f else 0f,
        animationSpec = tween(if (langTick > 0) 0 else 460, delayMs, easing = FastOutSlowInEasing),
        label = "reveal"
    )
    Box(
        modifier
            .graphicsLayer {
                alpha = if (motion) t else 1f
                translationY = (1f - t) * 16f
                val s = 1f - (1f - t) * 0.02f
                scaleX = s
                scaleY = s
            }
    ) { content() }
}

/** 进入页面时触发一次错峰入场；只跑一次，不随重组反复闪。 */
@Composable
fun rememberEntered(): Boolean {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        entered = true
    }
    return entered
}

/** 全屏极淡的光带，随页码横向漂移；用于主界面背景。 */
@Composable
fun MovingAmbient(pagePosition: Float, enabled: Boolean) {
    val shift = if (enabled) pagePosition else 0f
    val band = remember {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.36f to Color.Transparent,
            0.50f to Color.White.copy(alpha = 0.045f),
            0.64f to Color.Transparent,
            1f to Color.Transparent
        )
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationX = (shift - 2f) * 46.dp.toPx()
                translationY = (shift - 2f) * 12.dp.toPx()
                rotationZ = -9f
            }
            .drawBehind {
                drawRect(brush = band)
            }
    )
}
