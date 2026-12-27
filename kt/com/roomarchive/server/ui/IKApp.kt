package com.roomarchive.server.ui

import android.app.ActivityManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 主壳五个页签（label 走 I18n：英文界面下切 Home / Tools / …） */
enum class Tab(val labelZh: String, val labelEn: String) {
    Home("首页", "Home"), Tools("工具", "Tools"), Fav("收藏", "Favorites"),
    Games("游戏库", "Games"), Mine("我的", "Mine");

    fun label(ctx: android.content.Context): String =
        if (com.roomarchive.server.I18n.isEn(ctx)) labelEn else labelZh
}

private fun tabIcon(t: Tab): ImageVector = when (t) {
    Tab.Home -> Icons.Filled.Home
    Tab.Tools -> Icons.Filled.List
    Tab.Fav -> Icons.Filled.Star
    Tab.Games -> Icons.Filled.PlayArrow
    Tab.Mine -> Icons.Filled.Person
}

/**
 * 主界面根容器：深蓝夜色背景 + 环境光斑 + 底部液态玻璃导航。
 * 各页面只负责自己的内容与顶栏，不重复画底部导航。
 */
@Composable
fun IKApp(startTab: Tab = Tab.Home, lastModule: String = "") {
    val pager = rememberPagerState(initialPage = startTab.ordinal) { Tab.entries.size }
    val scope = rememberCoroutineScope()
    val motion = rememberMotionEnabled()
    val ctx = LocalContext.current
    // 5.5.142：低端机把翻页 3D 侧倾降档，位移/透明度不变
    val depthScale = remember(ctx) { depthFactor(ctx) }
    // Haze 采样只挂在背景层：导航栏悬浮时模糊的是它下面真实的环境光，
    // 不把整页列表注册成采样源，避免滚动时每帧重录全屏内容。
    // 低内存机型直接走半透明磨砂兜底，不强行开 RenderEffect。
    val lowRam = remember(ctx) {
        (ctx.getSystemService(ActivityManager::class.java))?.isLowRamDevice == true ||
            com.roomarchive.server.SafeMode.calm(ctx)
    }
    val hazeState = rememberHazeState(blurEnabled = !lowRam)
    // v5.5.104：全局流体相位，12.5fps 推进；低内存机只保留静态流体，不跑动画
    // 5.5.111：写全局状态从组合体里挪进副作用，避免组合期副作用再触发重组。
    LaunchedEffect(lowRam) { FluidClock.enabled = !lowRam }
    LaunchedEffect(Unit) {
        while (true) {
            delay(80)
            if (FluidClock.enabled) {
                FluidClock.phase.floatValue = (FluidClock.phase.floatValue + 0.0055f) % 1f
            }
        }
    }
    // 5.5.111：页码越界不再直接抛 IndexOutOfBounds（翻页动画被打断时出现过），统一兜底首页。
    val tab = Tab.entries.getOrElse(pager.currentPage) { Tab.Home }
    // 5.5.114：语言切换不再整页重建，也不再重建 Activity。
    // 崩的那条路是「重建」本身：recreate 会让 Recomposer 在 frame 中途被取消
    // （堆栈尾就是 MotionDurationScaleImpl + StandaloneCoroutine{Cancelling}），
    // 而 key(langTick) 整树换 key 会在 Pager 滚动/图形层动画中拆页，同样会崩。
    // 现在只读一次版本号建立依赖：所有 tr() 各自按新语言重算，页面结构、滚动位置、动画全部保留。
    @Suppress("UNUSED_VARIABLE")
    val langTick = LangTick.version
    val goTab: (Tab) -> Unit = { target ->
        if (target.ordinal != pager.currentPage) {
            scope.launch {
                // 5.5.112：翻页动画抛任何异常都不许冒到主线程（UI 调度器上的未捕获异常会直接崩进程）
                try {
                    if (motion) pager.animateScrollToPage(target.ordinal)
                    else pager.scrollToPage(target.ordinal)
                } catch (t: Throwable) {
                    try {
                        pager.scrollToPage(target.ordinal)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }
    // 5.5.114：老 Java 页返回时请求的页签，直接翻过去，不再重建宿主
    LaunchedEffect(TabJump.pending) {
        val jumpTo = TabJump.consume() ?: return@LaunchedEffect
        goTab(jumpTo)
    }
    // 5.6.81：记下「最后停在哪个页签」。崩溃摘要里带上这一行之后，
    // 「是不是切回首页那一下崩的」不用再靠回忆，摘要直接写着 last tab: Home。
    LaunchedEffect(pager.currentPage) {
        try {
            ctx.getSharedPreferences("ik", android.content.Context.MODE_PRIVATE).edit()
                .putString("last_tab", Tab.entries.getOrElse(pager.currentPage) { Tab.Home }.labelZh)
                .putString("last_tab_at", java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.CHINA).format(java.util.Date()))
                .apply()
        } catch (_: Throwable) {
        }
    }

    // 5.6.79：英文自检驱动。点了「英文自检」之后语言被强制切英文并重启到主界面，
    // 这里自动每 1.4 秒翻一个页签；每翻一页之前先把「现在到哪一步」落盘。
    // 如果某一页把进程搞崩，下次启动读到的最后一步就是崩在哪一页——比等用户猜强。
    LaunchedEffect(Unit) {
        if (!com.roomarchive.server.Probe.running(ctx)) return@LaunchedEffect
        val tabs = Tab.entries
        for (i in tabs.indices) {
            com.roomarchive.server.Probe.step(ctx, tabs[i].labelZh)
            goTab(tabs[i])
            delay(1400)
        }
        com.roomarchive.server.Probe.end(ctx)
        LangTick.bump()
        Toast.makeText(
            ctx,
            trf(ctx, "英文自检通过：{n} 个页签都正常", tabs.size),
            Toast.LENGTH_LONG
        ).show()
    }

    // 5.6.62：首页点搜索不再只翻到工具页——还要把搜索框点亮，少一次点击
    var searchTick by remember { mutableStateOf(0) }
    BackHandler(enabled = tab != Tab.Home) { goTab(Tab.Home) }
    val onOpen: (ToolItem) -> Unit = remember(ctx) {
        { t ->
            if (!ToolRepo.launch(ctx, t)) {
                Toast.makeText(ctx, trf(ctx, "「{n}」打开失败，请重试", t.name), Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Tok.bgTop, Tok.bgMid, Tok.bgBottom)))) {
        AnimatedBackdrop(pager, motion, hazeState)
        Column(Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                // 预组合相邻页，翻页时不会等到半途才出现内容。
                beyondViewportPageCount = 1
            ) { page ->
                // 固定 key：语言变化不换 key，页内容不重建，只做文案重算
                key(page) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pageDepth(pager, page, motion, depthScale)
                        .pageEdgeShade(pager, page, motion)
                ) {
                    when (Tab.entries.getOrElse(page) { Tab.Home }) {
                        Tab.Home -> HomeScreen(
                            onOpenTool = onOpen,
                            onAllTools = { goTab(Tab.Tools) },
                            onSearch = {
                                searchTick++
                                goTab(Tab.Tools)
                            },
                            onOpenMine = { goTab(Tab.Mine) },
                            hazeState = hazeState,
                            lastTool = ToolRepo.byLabel(lastModule)
                        )
                        Tab.Tools -> ToolsScreen(onOpenTool = onOpen, focusSearchTick = searchTick)
                        Tab.Fav -> FavoritesScreen(onOpenTool = onOpen, onAllTools = { goTab(Tab.Tools) })
                        Tab.Games -> GamesScreen(onOpenTool = onOpen)
                        Tab.Mine -> MineScreen(onOpenTool = onOpen)
                    }
                }
                }
            }
            IKNavBar(
                current = tab,
                onSelect = goTab,
                pager = pager,
                motion = motion,
                hazeState = hazeState
            )
        }

        // 5.6.78：稳定模式横幅。连续两次启动即崩之后 App 会降级运行（强制中文、关动效、
        // 停掉全部自动后台任务），这里必须让用户看见，否则会以为「功能莫名其妙没了」。
        // 点一下直达崩溃记录页，那里能一键导出诊断文件。
        val stabCtx = LocalContext.current
        val stabLocked = remember(stabCtx) { com.roomarchive.server.Stability.isLocked(stabCtx) }
        if (stabLocked) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xE6F59E0B))
                    .clickable {
                        try {
                            stabCtx.startActivity(
                                android.content.Intent(
                                    stabCtx,
                                    com.roomarchive.server.CrashLogActivity::class.java
                                )
                            )
                        } catch (_: Throwable) {
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    tr("稳定模式：已切回中文并停掉自动后台任务，点这里导出诊断"),
                    color = Color(0xFF1A1A1A),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun AnimatedBackdrop(
    pager: androidx.compose.foundation.pager.PagerState,
    motion: Boolean,
    hazeState: HazeState
) {
    val pagePosition = if (motion) pager.currentPage + pager.currentPageOffsetFraction else pager.currentPage.toFloat()
    // 画刷只建一次；拖动时每帧只改变换矩阵，避免反复分配全屏渐变。
    val accentBrush = remember {
        Brush.radialGradient(
            listOf(Tok.accent.copy(alpha = if (Tok.dark) 0.14f else 0.26f), Color.Transparent),
            radius = 980f
        )
    }
    val altBrush = remember {
        Brush.radialGradient(
            listOf(Tok.accentAlt.copy(alpha = if (Tok.dark) 0.10f else 0.18f), Color.Transparent),
            radius = 820f
        )
    }
    val veil = remember {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (Tok.dark) 0.035f else 0.10f),
                Color.Transparent,
                Tok.bgBottom.copy(alpha = 0.78f)
            )
        )
    }
    // 环境光不是固定贴图：它随当前页连续漂移，翻页时背景和前景产生视差。
    // 只有这一层注册为 Haze 采样源：成本固定，不随列表内容/滚动帧变化。
    Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = 1.18f
                scaleY = 1.18f
                translationX = -pagePosition * 24.dp.toPx()
                translationY = pagePosition * 7.dp.toPx()
            }
            .background(
                Brush.radialGradient(
                    listOf(Tok.accent.copy(alpha = if (Tok.dark) 0.14f else 0.26f), Color.Transparent),
                    radius = 980f
                )
            )
    )
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = 1.14f
                scaleY = 1.14f
                translationX = (2f - pagePosition) * 34.dp.toPx()
                translationY = (2f - pagePosition) * 9.dp.toPx()
            }
            .background(
                Brush.radialGradient(
                    listOf(Tok.accentAlt.copy(alpha = if (Tok.dark) 0.10f else 0.18f), Color.Transparent),
                    radius = 820f
                )
            )
    )
    MovingAmbient(pagePosition, motion)
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = if (Tok.dark) 0.035f else 0.10f),
                        Color.Transparent,
                        Tok.bgBottom.copy(alpha = 0.78f)
                    )
                )
            )
    )
    }
}

/** 标签文案：跟着语言版本号刷新，避免底部导航残留旧语言。 */
@Composable
private fun rememberedLabel(t: Tab, ctx: android.content.Context, tick: Int): String =
    androidx.compose.runtime.remember(t, tick) { t.label(ctx) }

@Composable
private fun IKNavBar(
    current: Tab,
    onSelect: (Tab) -> Unit,
    pager: androidx.compose.foundation.pager.PagerState,
    motion: Boolean,
    hazeState: HazeState
) {
    val ctx = LocalContext.current
    // 订阅语言版本：切中英文后底部标签要当场变，不能等重建
    val langTick = LangTick.version
    val pagePosition = pager.currentPage + pager.currentPageOffsetFraction
    // 导航条自己也能横向拖动：手指按住图标左右滑，选中块跟手走，松手吸附到最近页签。
    var navDragStart by remember { mutableStateOf<Float?>(null) }
    var navDragPx by remember { mutableStateOf(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .height(Tok.navH)
            .shadow(
                18.dp,
                RoundedCornerShape(Tok.rPill),
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.55f),
                spotColor = Tok.accent.copy(alpha = 0.28f)
            )
            .clip(RoundedCornerShape(Tok.rPill))
            // 真正的 RenderEffect 背景模糊；API 24-30 自动退化为半透明磨砂，不闪白也不黑屏。
            .hazeEffect(
                state = hazeState,
                style = HazeStyle(
                    backgroundColor = Tok.navBar.copy(alpha = if (Tok.dark) 0.42f else 0.52f),
                    tints = listOf(
                        HazeTint(Color.White.copy(alpha = 0.10f)),
                        HazeTint(Tok.accent.copy(alpha = 0.05f))
                    ),
                    blurRadius = 24.dp,
                    noiseFactor = 0.08f,
                    fallbackTint = HazeTint(Tok.navBar.copy(alpha = 0.92f))
                )
            )
            // 保留原有高光/边缘，但压低底色，让后面的模糊透出来。
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.10f),
                        Tok.navBar.copy(alpha = 0.18f),
                        Tok.navBar2.copy(alpha = 0.26f)
                    )
                )
            )
            .border(
                1.2.dp,
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.48f), Tok.glassEdge.copy(alpha = 0.30f))
                ),
                RoundedCornerShape(Tok.rPill)
            )
            // 手指落在导航栏任意位置都能横滑切页，不必只点图标。
            .pointerInput(Unit) {
                val sidePx = 6.dp.toPx()
                val unitPx = (size.width - sidePx * 2f) / Tab.entries.size
                detectHorizontalDragGestures(
                    onDragStart = {
                        navDragStart = pager.currentPage + pager.currentPageOffsetFraction
                        navDragPx = 0f
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        navDragPx += amount
                    },
                    onDragEnd = {
                        val start = navDragStart
                            ?: (pager.currentPage + pager.currentPageOffsetFraction)
                        val target = (start + navDragPx / unitPx)
                            .roundToInt()
                            .coerceIn(0, Tab.entries.lastIndex)
                        navDragStart = null
                        navDragPx = 0f
                        if (target != pager.currentPage) {
                            scope.launch {
                                try {
                                    if (motion) pager.animateScrollToPage(target)
                                    else pager.scrollToPage(target)
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    },
                    onDragCancel = {
                        navDragStart = null
                        navDragPx = 0f
                    }
                )
            }
    ) {
        FluidLayer(seed = 5, dark = Tok.dark, intensity = 0.9f)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = 6.dp
            val indicatorW = 44.dp
            val indicatorH = 30.dp
            val unit = (maxWidth - side * 2) / Tab.entries.size
            val unitPx = with(density) { unit.toPx() }
            val displayPosition = navDragStart?.let {
                (it + navDragPx / unitPx).coerceIn(0f, Tab.entries.lastIndex.toFloat())
            } ?: pagePosition
            val focusIndex = if (navDragStart != null) {
                displayPosition.roundToInt().coerceIn(0, Tab.entries.lastIndex)
            } else current.ordinal
            val navDragAmount = abs(displayPosition - pagePosition).coerceAtMost(1f)
            val rawX = side + unit * displayPosition + (unit - indicatorW) / 2
            val indicatorX = rawX.coerceIn(side, maxWidth - indicatorW - side)
            val stretch = if (motion) 1f + navDragAmount * 0.26f else 1f
            val squash = if (motion) 1f - navDragAmount * 0.08f else 1f

            // 全栏唯一的选中块：跨页时连续滑动，拖动时横向拉伸，不再每格各自变背景。
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .offset(x = indicatorX, y = 5.dp)
                    .size(indicatorW, indicatorH)
                    .graphicsLayer {
                        scaleX = stretch
                        scaleY = squash
                    }
                    .shadow(
                        10.dp,
                        RoundedCornerShape(Tok.rPill),
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = 0.45f),
                        spotColor = Tok.accent.copy(alpha = 0.55f)
                    )
                    .clip(RoundedCornerShape(Tok.rPill))
                    // v5.5.102：选中块也走玻璃——半透明蓝紫底透出后面的模糊背景，
                    // 再叠一层顶部高光与亮边，整条导航栏没有任何一处是实色块。
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Tok.accent.copy(alpha = if (Tok.dark) 0.74f else 0.62f),
                                Tok.accentAlt.copy(alpha = if (Tok.dark) 0.62f else 0.48f)
                            )
                        )
                    )
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.26f),
                                Color.White.copy(alpha = 0.05f),
                                Color.Transparent
                            )
                        )
                    )
                    .border(
                        1.2.dp,
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.10f))
                        ),
                        RoundedCornerShape(Tok.rPill)
                    )
            )

            Row(
                Modifier.fillMaxSize().padding(horizontal = side),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Tab.entries.forEach { t ->
                    val sel = t.ordinal == focusIndex
                    val interaction = remember { MutableInteractionSource() }
                    val iconScale by animateFloatAsState(
                        targetValue = if (sel) 1.06f else 0.92f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = 420f
                        ),
                        label = "navIconScale"
                    )
                    val iconTint by animateColorAsState(
                        targetValue = if (sel) Color.White else Tok.dim.copy(alpha = 0.82f),
                        animationSpec = tween(220),
                        label = "navIconTint"
                    )
                    val labelColor by animateColorAsState(
                        targetValue = if (sel) Tok.text else Tok.dim,
                        animationSpec = tween(220),
                        label = "navLabelColor"
                    )
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(Tok.rPill))
                            .clickable(interactionSource = interaction, indication = null) { onSelect(t) }
                            .padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            Modifier.size(width = 42.dp, height = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                tabIcon(t),
                                contentDescription = rememberedLabel(t, ctx, langTick),
                                tint = iconTint,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    }
                            )
                        }
                        Text(
                            rememberedLabel(t, ctx, langTick),
                            color = labelColor,
                            fontSize = Tok.fsNav,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
        }
    }
}
