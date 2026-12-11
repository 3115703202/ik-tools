package com.roomarchive.server.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import dev.chrisbanes.haze.HazeState

/** 首页：顶栏 → 搜索胶囊 → 188dp 液态玻璃主视觉 → 2×2 常用大卡 → 全部服务 → 全部工具 CTA */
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
    val serviceTools = remember {
        val quickIds = ToolRepo.quick.map { it.id }.toSet()
        val hot = ToolRepo.hot().filterNot { it.id in quickIds }
        // 网盘解析固定放首位，避免被 8 个热门位挤掉后找不到入口
        (listOfNotNull(ToolRepo.byId("netdisk")) + hot).distinctBy { it.id }.take(8)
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
                TopIconButton(Icons.Filled.Settings, "设置", onOpenMine)
                Box(Modifier.width(Tok.gap))
                TopIconButton(Icons.Filled.Search, "搜索", onSearch)
            }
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
                    Text(
                        "搜索 ${ToolRepo.all.size} 项工具",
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

        Reveal(entered, 255) { SectionHeader("常用工具", onAllTools) }

        ToolRepo.quick.chunked(2).forEachIndexed { index, row ->
            Reveal(entered, 285 + index * 42) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    row.forEach { tool ->
                        QuickCard(tool, Modifier.weight(1f), onOpenTool)
                    }
                    if (row.size == 1) Box(Modifier.weight(1f))
                }
            }
        }

        Box(Modifier.height(6.dp))

        Reveal(entered, 390) { SectionHeader("全部服务", onAllTools) }

        serviceTools.chunked(4).forEachIndexed { index, row ->
            Reveal(entered, 420 + index * 38) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    row.forEach { tool ->
                        ServiceTile(tool, Modifier.weight(1f), onOpenTool)
                    }
                    repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }

        Box(Modifier.height(14.dp))

        Reveal(entered, 540) { CTA(onAllTools) }
    }
}

@Composable
private fun TopIconButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Tok.glass)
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
                    tool.name.take(1),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    "继续上次 · ${tool.name}",
                    color = Tok.text,
                    fontSize = Tok.fsBody,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    tool.desc.ifBlank { "回到刚才的页面" },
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
private fun SectionHeader(title: String, onAll: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            fontSize = Tok.fsH,
            fontWeight = FontWeight.Bold,
            color = Tok.text,
            modifier = Modifier.weight(1f)
        )
        Text(
            "全部 →",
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
            Text(
                "${ToolRepo.all.size} 项工具 · 全部能用",
                color = Color.White,
                fontSize = Tok.fsTitle,
                fontWeight = FontWeight.Bold
            )
            Text(
                "本地优先 · 不做空壳 · 持续更新",
                color = Tok.accentSoft,
                fontSize = Tok.fsSub,
                modifier = Modifier.padding(top = 5.dp)
            )
            Text(
                "查看全部  →",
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
            StatCell("${ToolRepo.all.size}", "项工具", Modifier.weight(1f))
            StatDivider()
            StatCell("36", "条指令", Modifier.weight(1f))
            StatDivider()
            StatCell("${ToolRepo.games().size}", "款游戏", Modifier.weight(1f))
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

/** 2×2 常用大卡：名称 + 一句用途，右上角收藏星，切换即时刷新 */
@Composable
private fun QuickCard(tool: ToolItem, modifier: Modifier, onOpenTool: (ToolItem) -> Unit) {
    val ctx = LocalContext.current
    var fav by remember(tool.id) { mutableStateOf(ToolRepo.isFav(ctx, tool.id)) }
    GlassCard(
        shape = CardShape,
        onClick = { onOpenTool(tool) },
        modifier = modifier.height(108.dp),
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
                    contentDescription = tool.name,
                    modifier = Modifier.size(21.dp)
                )
            }
            Box(Modifier.height(8.dp))
            Text(
                tool.name,
                color = Tok.text,
                fontSize = Tok.fsBody,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                tool.desc,
                color = Tok.sub,
                fontSize = Tok.fsSub,
                maxLines = 1
            )
        }
        Icon(
            Icons.Filled.Star,
            contentDescription = "收藏",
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
@Composable
private fun ServiceTile(tool: ToolItem, modifier: Modifier, onOpenTool: (ToolItem) -> Unit) {
    GlassCard(
        shape = RoundedCornerShape(Tok.rTile),
        onClick = { onOpenTool(tool) },
        modifier = modifier.height(84.dp),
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
                    contentDescription = tool.name,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                tool.name,
                color = Tok.text,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 5.dp)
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
                Text(
                    "查看全部 ${ToolRepo.all.size} 项工具",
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
