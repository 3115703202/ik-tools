package com.roomarchive.server.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.roomarchive.server.Brand
import com.roomarchive.server.Icons as ServerIcons
import com.roomarchive.server.R
import com.roomarchive.server.Usage
import dev.chrisbanes.haze.HazeState

/** 首页：顶栏 → 搜索胶囊 → 188dp 液态玻璃主视觉 → 2×2 常用大卡 → 全部服务 → 全部工具 CTA */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onOpenTool: (ToolItem) -> Unit,
    onAllTools: () -> Unit,
    onSearch: () -> Unit,
    onOpenMine: () -> Unit,
    hazeState: HazeState,
    lastTool: ToolItem? = null
) {
    val ctx = LocalContext.current
    val entered = rememberEntered()
    // 5.6.64：长按大卡可钉住 / 移除；钉住后立刻重排
    var sheetTool by remember { mutableStateOf<ToolItem?>(null) }
    var pinVer by remember { mutableStateOf(0) }
    val pinIds = remember(pinVer) { ToolRepo.pins(ctx).map { it.id }.toSet() }
    // 5.6.57：常用 2×2 不再写死，按本地台账排序；lastTool 变了或钉住变了就重算一次
    val quick = remember(lastTool?.id, pinVer) { ToolRepo.quickOf(ctx) }
    // 5.6.58：全部服务也按本月使用排，不再只是一张固定热门表
    // 5.6.60：每个服务卡右上角标一下本月次数，用得多的自己看得出来
    val useCounts = remember(lastTool?.id) {
        ToolRepo.all.associate { it.id to Usage.monthCount(ctx, it.id) }
    }
    val serviceTools = remember(quick) {
        val quickIds = quick.map { it.id }.toSet()
        ToolRepo.serviceTop(ctx, 8 + quickIds.size).filterNot { it.id in quickIds }.take(8)
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Tok.pad)
            .padding(bottom = 8.dp)
    ) {
        // 顶栏：品牌名 + 设置 / 搜索（透明浮在背景上）
        Reveal(entered, 0) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = Tok.gap),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    Brand.name(ctx),
                    fontSize = Tok.fsTitle,
                    fontWeight = FontWeight.Bold,
                    color = Tok.text,
                    modifier = Modifier.weight(1f)
                )
                TopIconButton(Icons.Filled.Settings, tr("设置"), onOpenMine)
                Box(Modifier.width(Tok.gap))
                TopIconButton(Icons.Filled.Search, tr("搜索"), onSearch)
            }
        }

        // 5.6.59：一行很轻的统计，把「93 项里已经上手几项」露出来
        Reveal(entered, 45) {
            val usageTool = remember { ToolRepo.byId("usage") }
            Text(
                run {
                    val used = remember(lastTool?.id) { Usage.distinct(ctx) }
                    val all = ToolRepo.all.size
                    trf("{n} 项工具", all) + " · " +
                        trf("用过 {n} 项", used) + " · " +
                        trf("未用过 {n} 项", (all - used).coerceAtLeast(0))
                },
                fontSize = Tok.fsSub,
                color = Tok.dim,
                modifier = Modifier
                    .padding(top = 2.dp, bottom = 8.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { usageTool?.let(onOpenTool) }
            )
        }

        // 搜索条：胶囊玻璃，点击跳工具页
        Reveal(entered, 55) {
            GlassCard(
                shape = PillShape,
                onClick = onSearch,
                hazeState = hazeState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = Tok.sub, modifier = Modifier.size(19.dp))
                    Text(trf("搜索 {n} 项工具", ToolRepo.all.size),
                        color = Tok.sub,
                        fontSize = Tok.fsBody,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 10.dp)
                    )
                    Icon(Icons.Filled.List, contentDescription = null, tint = Tok.dim, modifier = Modifier.size(19.dp))
                }
            }
        }

        Box(Modifier.height(Tok.gap))

        Reveal(entered, 110) { HeroCard(onAllTools) }

        Reveal(entered, 165) { HomeStats() }

        lastTool?.let { tool ->
            Reveal(entered, 215) {
                Column {
                    Box(Modifier.height(10.dp))
                    LastUsedCard(tool, onOpenTool)
                }
            }
        }

        // 5.6.66：把「长按可钉」写在标题下，否则没人知道大卡能钉
        Reveal(entered, 255) {
            SectionHeader(tr("常用工具"), onAllTools, tr("长按钉住 · ⋯ 更多操作"))
        }

        quick.chunked(2).forEachIndexed { index, row ->
            Reveal(entered, 285 + index * 42) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    row.forEach { tool ->
                        QuickCard(
                            tool = tool,
                            modifier = Modifier.weight(1f),
                            onOpenTool = onOpenTool,
                            onLongPress = { sheetTool = tool },
                            fixed = tool.id in pinIds
                        )
                    }
                    if (row.size == 1) Box(Modifier.weight(1f))
                }
            }
        }

        Box(Modifier.height(6.dp))

        Reveal(entered, 390) { SectionHeader(tr("全部服务"), onAllTools, tr("按本月使用排序")) }

        serviceTools.chunked(4).forEachIndexed { index, row ->
            Reveal(entered, 420 + index * 38) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    row.forEach { tool ->
                        ServiceTile(
                            tool, Modifier.weight(1f), onOpenTool,
                            useCounts[tool.id] ?: 0,
                            onLongPress = { sheetTool = tool },
                            fixed = tool.id in pinIds
                        )
                    }
                    repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }

        Box(Modifier.height(14.dp))

        Reveal(entered, 540) { CTA(onAllTools) }
    }

    // 5.6.64：长按大卡弹的快捷面板；这里额外给「固定到首页 / 从首页移除」
    sheetTool?.let { tool ->
        ToolQuickSheet(
            tool = tool,
            fav = ToolRepo.isFav(ctx, tool.id),
            total = Usage.count(ctx, tool.id),
            month = Usage.monthCount(ctx, tool.id),
            onDismiss = { sheetTool = null },
            onOpen = { onOpenTool(tool) },
            onToggleFav = { ToolRepo.toggleFav(ctx, tool.id) },
            onForget = {
                Usage.forget(ctx, tool.id)
                pinVer++
            },
            pinned = tool.id in pinIds,
            onTogglePin = {
                ToolRepo.togglePin(ctx, tool.id)
                pinVer++
            }
        )
    }
}

@Composable
private fun TopIconButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(38.dp)
            .glassSurface(radius = 12.dp, strength = 0.85f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = desc, tint = Tok.accentSoft, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun LastUsedCard(tool: ToolItem, onOpenTool: (ToolItem) -> Unit) {
    GlassCard(
        shape = RoundedCornerShape(20.dp),
        onClick = { onOpenTool(tool) },
        modifier = Modifier.fillMaxWidth().height(68.dp)
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(tool.color)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    tool.enName().take(1),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(trf("继续上次 · {n}", tool.enName()),
                    color = Tok.text,
                    fontSize = Tok.fsBody,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    tool.enDesc().ifBlank { tr("回到刚才的页面") },
                    color = Tok.sub,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                Icons.Filled.ArrowForward,
                contentDescription = null,
                tint = Tok.dim,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, onAll: () -> Unit, sub: String = "") {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = Tok.fsH,
                fontWeight = FontWeight.Bold,
                color = Tok.text
            )
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    fontSize = Tok.fsSub,
                    color = Tok.dim,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Text(tr("全部 →"),
            color = Tok.accentSoft,
            fontSize = Tok.fsSub,
            modifier = Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onAll
            )
        )
    }
}

/** 188dp 液态玻璃主视觉：现有 hero 图 + 深蓝渐变遮罩 + 产品量级文案 */
@Composable
private fun HeroCard(onClick: () -> Unit) {
    GlassCard(
        shape = HeroShape,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(Tok.heroH)
    ) {
        Image(
            painter = painterResource(R.drawable.ui_hero_glass),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .clip(HeroShape)
        )
        // 液态扫光：一条斜向高光沿卡片缓慢掠过，玻璃有“在流动”的观感。
        // 只有 hero 这一处用无限动画，列表卡保持纯材质绘制，滚动不加帧。
        val sweep by rememberInfiniteTransition(label = "heroSweep").animateFloat(
            initialValue = -0.35f,
            targetValue = 1.35f,
            animationSpec = infiniteRepeatable(
                tween(5600, easing = LinearEasing),
                RepeatMode.Restart
            ),
            label = "heroSheen"
        )
        Box(
            Modifier
                .fillMaxSize()
                .clip(HeroShape)
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    val cx = w * sweep
                    drawRect(
                        Brush.linearGradient(
                            listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.20f),
                                Color.White.copy(alpha = 0.04f),
                                Color.Transparent
                            ),
                            start = Offset(cx - w * 0.42f, 0f),
                            end = Offset(cx + w * 0.18f, h)
                        )
                    )
                }
        )
        // 深蓝遮罩：顶部透明 → 底部压暗，保证正文对比度
        Box(
            Modifier
                .fillMaxSize()
                .clip(HeroShape)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0x5C070B12), Color(0xF2070B12))
                    )
                )
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(18.dp)
        ) {
            // v5.5.105：数字从 0 滚到真实值（React Bits CountUp 那一下），文案仍走 trf 词典
            val entered = rememberEntered()
            val shownCount by androidx.compose.animation.core.animateIntAsState(
                targetValue = if (entered) ToolRepo.all.size else 0,
                animationSpec = androidx.compose.animation.core.tween(
                    900, 140, easing = androidx.compose.animation.core.FastOutSlowInEasing
                ),
                label = "heroCount"
            )
            Text(trf("{n} 项工具 · 全部能用", shownCount),
                color = Color.White,
                fontSize = Tok.fsTitle,
                fontWeight = FontWeight.Bold
            )
            Text(tr("本地优先 · 不做空壳 · 持续更新"),
                color = Tok.accentSoft,
                fontSize = Tok.fsSub,
                modifier = Modifier.padding(top = 5.dp)
            )
            Text(tr("查看全部  →"),
                color = Tok.accentSoft,
                fontSize = Tok.fsBody,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 10.dp)
            )
        }
    }
}


/** 首页状态条：工具总量 / 玩机指令 / 游戏库，一眼看到产品体量 */
@Composable
private fun HomeStats() {
    GlassCard(
        shape = CardShape,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        padding = PaddingValues(vertical = 12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StatCell("${ToolRepo.all.size}", tr("项工具"), Modifier.weight(1f))
            StatDivider()
            StatCell("36", tr("条指令"), Modifier.weight(1f))
            StatDivider()
            StatCell("${ToolRepo.games().size}", tr("款游戏"), Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatCell(value: String, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Tok.text, fontSize = Tok.fsH, fontWeight = FontWeight.Bold)
        Text(label, color = Tok.sub, fontSize = Tok.fsNav, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun StatDivider() {
    Box(
        Modifier
            .width(1.dp)
            .height(30.dp)
            .background(Tok.text.copy(alpha = 0.14f))
    )
}

/** 2×2 常用大卡：名称 + 一句用途，右上角收藏星，切换即时刷新；钉住过的描边会亮一格 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickCard(
    tool: ToolItem,
    modifier: Modifier,
    onOpenTool: (ToolItem) -> Unit,
    onLongPress: () -> Unit = {},
    fixed: Boolean = false
) {
    val ctx = LocalContext.current
    var fav by remember(tool.id) { mutableStateOf(ToolRepo.isFav(ctx, tool.id)) }
    GlassCard(
        shape = CardShape,
        edge = if (fixed) Tok.accentSoft.copy(alpha = 0.55f) else Tok.glassEdge,
        modifier = modifier
            .height(108.dp)
            .combinedClickable(onClick = { onOpenTool(tool) }, onLongClick = onLongPress),
        padding = PaddingValues(13.dp)
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(tool.color).copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    rememberToolIcon(tool),
                    contentDescription = tool.enName(),
                    modifier = Modifier.size(21.dp)
                )
            }
            Box(Modifier.height(8.dp))
            Text(
                tool.enName(),
                color = Tok.text,
                fontSize = Tok.fsBody,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                tool.enDesc(),
                color = Tok.sub,
                fontSize = Tok.fsSub,
                maxLines = 1
            )
        }
        Icon(
            Icons.Filled.Star,
            contentDescription = tr("收藏"),
            tint = if (fav) Color(0xFFFBBF24) else Tok.sub,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(22.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    fav = ToolRepo.toggleFav(ctx, tool.id)
                }
        )
    }
}

/** 全部服务：4 列紧凑玻璃格，首页就能看到主要功能，不用先跳全部工具 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServiceTile(
    tool: ToolItem,
    modifier: Modifier,
    onOpenTool: (ToolItem) -> Unit,
    cnt: Int = 0,
    onLongPress: () -> Unit = {},
    fixed: Boolean = false
) {
    GlassCard(
        shape = RoundedCornerShape(Tok.rTile),
        edge = if (fixed) Tok.accentSoft.copy(alpha = 0.55f) else Tok.glassEdge,
        modifier = modifier
            .height(84.dp)
            .combinedClickable(onClick = { onOpenTool(tool) }, onLongClick = onLongPress),
        padding = PaddingValues(8.dp)
    ) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(tool.color).copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    rememberToolIcon(tool),
                    contentDescription = tool.enName(),
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                tool.enName(),
                color = Tok.text,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
        if (cnt > 0) {
            Text(
                "×$cnt",
                color = Tok.dim,
                fontSize = 9.sp,
                modifier = Modifier.align(Alignment.TopEnd)
            )
        }
    }
}

/** 底部 CTA 胶囊：查看全部 ${ToolRepo.all.size} 项工具 */
@Composable
private fun CTA(onClick: () -> Unit) {
    GlassCard(
        shape = PillShape,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(listOf(Tok.accent, Tok.accentAlt)),
                    PillShape
                )
        ) {
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.ArrowForward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Text(trf("查看全部 {n} 项工具", ToolRepo.all.size),
                    color = Color.White,
                    fontSize = Tok.fsBody,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

/** 旧 Java 矢量图标桥：Drawable → ImageBitmap */
@Composable
private fun rememberToolIcon(tool: ToolItem): ImageBitmap {
    val ctx = LocalContext.current
    return remember(tool.id) {
        ServerIcons.of(ctx, tool.icon, tool.color, 22).toBitmap(64, 64).asImageBitmap()
    }
}
