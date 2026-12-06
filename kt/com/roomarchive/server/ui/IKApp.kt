package com.roomarchive.server.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** 主壳五个页签 */
enum class Tab(val label: String) {
    Home("首页"), Tools("工具"), Fav("收藏"), Games("游戏库"), Mine("我的")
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
    val tab = Tab.entries[pager.currentPage]
    val goTab: (Tab) -> Unit = { target ->
        scope.launch { pager.animateScrollToPage(target.ordinal) }
    }
    BackHandler(enabled = tab != Tab.Home) { goTab(Tab.Home) }
    val ctx = LocalContext.current
    val onOpen: (ToolItem) -> Unit = remember(ctx) {
        { t ->
            if (!ToolRepo.launch(ctx, t)) {
                Toast.makeText(ctx, "「${t.name}」打开失败，请重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Tok.bgTop, Tok.bgMid, Tok.bgBottom)))) {
        // 环境光：右上蓝光 + 左下蓝紫光 + 底部暗角，玻璃才有可透出的层次
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(Tok.accent.copy(alpha = if (Tok.dark) 0.30f else 0.14f), Color.Transparent),
                        radius = 980f
                    )
                )
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(Tok.accentAlt.copy(alpha = if (Tok.dark) 0.17f else 0.08f), Color.Transparent),
                        radius = 820f
                    )
                )
        )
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
        Column(Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                beyondViewportPageCount = 0
            ) { page ->
                when (Tab.entries[page]) {
                    Tab.Home -> HomeScreen(
                        onOpenTool = onOpen,
                        onAllTools = { goTab(Tab.Tools) },
                        onSearch = { goTab(Tab.Tools) },
                        onOpenMine = { goTab(Tab.Mine) },
                        lastTool = ToolRepo.byLabel(lastModule)
                    )
                    Tab.Tools -> ToolsScreen(onOpenTool = onOpen)
                    Tab.Fav -> FavoritesScreen(onOpenTool = onOpen, onAllTools = { goTab(Tab.Tools) })
                    Tab.Games -> GamesScreen(onOpenTool = onOpen)
                    Tab.Mine -> MineScreen(onOpenTool = onOpen)
                }
            }
            IKNavBar(current = tab, onSelect = goTab)
        }
    }
}

@Composable
private fun IKNavBar(current: Tab, onSelect: (Tab) -> Unit) {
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
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.12f),
                        Tok.navBar.copy(alpha = 0.64f),
                        Tok.navBar2.copy(alpha = 0.80f)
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
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Tab.entries.forEach { t ->
                val sel = t == current
                val interaction = remember { MutableInteractionSource() }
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
                        Modifier
                            .size(width = 42.dp, height = 28.dp)
                            .clip(RoundedCornerShape(Tok.rPill))
                            .background(
                                if (sel) Brush.horizontalGradient(
                                    listOf(Tok.accent, Tok.accentAlt)
                                ) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            tabIcon(t),
                            contentDescription = t.label,
                            tint = if (sel) Color.White else Tok.dim,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        t.label,
                        color = if (sel) Tok.text else Tok.dim,
                        fontSize = Tok.fsNav,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
    }
}
