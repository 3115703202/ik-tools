package com.roomarchive.server.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 收藏页：与 Java 侧 Tools.isFav/setFav 同一份 SharedPreferences，
 * 取消收藏立即从列表移除；空态引导去全部工具。
 */
@Composable
fun FavoritesScreen(onOpenTool: (ToolItem) -> Unit, onAllTools: () -> Unit) {
    val ctx = LocalContext.current
    var favList by remember { mutableStateOf(ToolRepo.favorites(ctx)) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tok.pad, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(tr("收藏"),
                fontSize = Tok.fsTitle,
                fontWeight = FontWeight.Bold,
                color = Tok.text,
                modifier = Modifier.weight(1f)
            )
            Text(trf("已收藏 {n} 项", favList.size), fontSize = Tok.fsSub, color = Tok.dim)
        }

        if (favList.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(Tok.pad),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(Tok.rCard))
                        .background(Tok.glass),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Star, contentDescription = null, tint = Tok.dim, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.height(Tok.gap))
                Text(tr("还没有收藏工具"), fontSize = Tok.fsH, color = Tok.sub)
                Spacer(Modifier.height(6.dp))
                Text(tr("常用功能点星收藏，这里随时找到"), fontSize = Tok.fsSub, color = Tok.dim)
                Spacer(Modifier.height(Tok.gap))
                GlassCard(
                    onClick = onAllTools,
                    shape = RoundedCornerShape(Tok.rPill),
                    padding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Text(tr("去全部工具挑几个"), fontSize = Tok.fsBody, color = Tok.text)
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = Tok.pad, vertical = Tok.gap),
                verticalArrangement = Arrangement.spacedBy(Tok.gap)
            ) {
                items(favList.size) { idx ->
                    val tool = favList[idx]
                    GlassCard(
                        onClick = { onOpenTool(tool) },
                        padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ToolIconBlock(tool)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(tool.enName(), fontSize = Tok.fsBody, fontWeight = FontWeight.SemiBold, color = Tok.text)
                                if (tool.enDesc().isNotEmpty()) {
                                    Text(tool.enDesc(), fontSize = Tok.fsSub, color = Tok.sub, maxLines = 1)
                                }
                            }
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(50))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        ToolRepo.toggleFav(ctx, tool.id)
                                        favList = favList.filter { it.id != tool.id }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Filled.Star,
                                    contentDescription = tr("取消收藏"),
                                    tint = Tok.warn,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 游戏库：两列大卡，火爆角标 + 渐变高光 */
@Composable
fun GamesScreen(onOpenTool: (ToolItem) -> Unit) {
    val games = ToolRepo.games()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tok.pad, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(tr("游戏库"),
                fontSize = Tok.fsTitle,
                fontWeight = FontWeight.Bold,
                color = Tok.text,
                modifier = Modifier.weight(1f)
            )
            Text(trf("共 {n} 款", games.size), fontSize = Tok.fsSub, color = Tok.dim)
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Tok.pad, vertical = Tok.gap),
            horizontalArrangement = Arrangement.spacedBy(Tok.gap),
            verticalArrangement = Arrangement.spacedBy(Tok.gap)
        ) {
            items(games) { tool ->
                GameCard(tool, onClick = { onOpenTool(tool) })
            }
        }
    }
}

@Composable
private fun GameCard(tool: ToolItem, onClick: () -> Unit) {
    GlassCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().padding(14.dp)) {
            Column {
                ToolIconBlock(tool, size = 44.dp)
                Spacer(Modifier.height(10.dp))
                Text(tool.enName(), fontSize = Tok.fsBody, fontWeight = FontWeight.SemiBold, color = Tok.text)
                if (tool.enDesc().isNotEmpty()) {
                    Text(tool.enDesc(), fontSize = Tok.fsSub, color = Tok.sub, maxLines = 1)
                }
            }
            if (tool.hot) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .clip(RoundedCornerShape(Tok.rPill))
                        .background(
                            Brush.horizontalGradient(listOf(Tok.accent, Tok.accentAlt))
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(tr("火爆"), fontSize = Tok.fsNav, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}
