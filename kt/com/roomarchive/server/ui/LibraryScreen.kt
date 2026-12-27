package com.roomarchive.server.ui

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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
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
import com.roomarchive.server.Usage

/**
 * 收藏页：与 Java 侧 Tools.isFav/setFav 同一份 SharedPreferences，
 * 取消收藏立即从列表移除；空态引导去全部工具。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FavoritesScreen(onOpenTool: (ToolItem) -> Unit, onAllTools: () -> Unit) {
    val ctx = LocalContext.current
    var favList by remember { mutableStateOf(ToolRepo.favorites(ctx)) }
    // 5.6.63：长按行也能取消收藏 / 复制名字，不用先点进去
    var sheetTool by remember { mutableStateOf<ToolItem?>(null) }
    // 5.6.65：收藏多了以后，顶部给个过滤框，免得一条条翻
    var q by remember { mutableStateOf("") }
    // 5.6.59：收藏多了以后，按「最近用得多的」排比按收藏先后更实用
    var byUse by remember { mutableStateOf(false) }
    val shown = remember(favList, byUse, q) {
        val base = if (!byUse) favList
        else favList.sortedWith(
            compareByDescending<ToolItem> { Usage.monthCount(ctx, it.id) }
                .thenByDescending { Usage.lastTs(ctx, it.id) }
        )
        if (q.isBlank()) base
        else {
            val hit = ToolRepo.search(q.trim()).map { it.id }.toSet()
            base.filter { it.id in hit }
        }
    }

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
            if (favList.size > 1) {
                GlassCard(
                    onClick = { byUse = !byUse },
                    shape = RoundedCornerShape(Tok.rPill),
                    padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        if (byUse) tr("按最近") else tr("按收藏"),
                        fontSize = Tok.fsSub,
                        color = if (byUse) Tok.accent else Tok.sub
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
            Text(trf("已收藏 {n} 项", favList.size), fontSize = Tok.fsSub, color = Tok.dim)
            // 5.6.67：收藏一键清空（两步确认，先问再清）
            if (favList.size > 0) {
                Spacer(Modifier.width(8.dp))
                var askClear by remember { mutableStateOf(false) }
                Text(
                    tr("清空"),
                    fontSize = Tok.fsSub,
                    color = Tok.danger,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Tok.rPill))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { askClear = true }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
                if (askClear) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { askClear = false },
                        title = { Text(tr("清空收藏？"), color = Tok.text, fontSize = Tok.fsBody) },
                        text = {
                            Text(trf("将取消全部 {n} 个收藏，使用记录不受影响。", favList.size),
                                color = Tok.sub, fontSize = Tok.fsSub)
                        },
                        confirmButton = {
                            Text(
                                tr("清空"),
                                color = Tok.danger,
                                fontSize = Tok.fsBody,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Tok.rPill))
                                    .clickable {
                                        com.roomarchive.server.Tools.clearFav(ctx)
                                        favList = emptyList()
                                        q = ""
                                        askClear = false
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        },
                        dismissButton = {
                            Text(
                                tr("取消"),
                                color = Tok.sub,
                                fontSize = Tok.fsBody,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Tok.rPill))
                                    .clickable { askClear = false }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    )
                }
            }
        }

        if (favList.isNotEmpty()) {
            // 过滤框：只在收藏超过一屏时才值得放
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tok.pad)
                    .glassSurface(radius = Tok.rPill, strength = 0.85f)
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = null,
                        tint = Tok.dim,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(9.dp))
                    Box(Modifier.weight(1f)) {
                        if (q.isEmpty()) {
                            Text(tr("在收藏里找"), fontSize = Tok.fsBody, color = Tok.dim)
                        }
                        androidx.compose.foundation.text.BasicTextField(
                            value = q,
                            onValueChange = { q = it },
                            singleLine = true,
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(Tok.accentSoft),
                            textStyle = androidx.compose.ui.text.TextStyle(color = Tok.text, fontSize = Tok.fsBody)
                        )
                    }
                    if (q.isNotEmpty()) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = tr("清空"),
                            tint = Tok.sub,
                            modifier = Modifier
                                .size(20.dp)
                                .clickable { q = "" }
                        )
                    }
                }
            }
            Spacer(Modifier.height(Tok.gap))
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
                        .glassSurface(radius = Tok.rCard, strength = 0.9f),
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
                items(shown.size) { idx ->
                    val tool = shown[idx]
                    GlassCard(
                        padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onOpenTool(tool) },
                                onLongClick = { sheetTool = tool }
                            )
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ToolIconBlock(tool)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(tool.enName(), fontSize = Tok.fsBody, fontWeight = FontWeight.SemiBold, color = Tok.text)
                                if (tool.enDesc().isNotEmpty()) {
                                    Text(tool.enDesc(), fontSize = Tok.fsSub, color = Tok.sub, maxLines = 1)
                                }
                                // 分组名 + 本月次数：收藏夹里也看得出这东西平时用得多不多
                                val cnt = Usage.monthCount(ctx, tool.id)
                                val grp = tr(tool.group).ifBlank { tr("其他") }
                                Text(
                                    if (cnt > 0) "$grp · ${trf("本月 {n} 次", cnt)}" else grp,
                                    fontSize = Tok.fsSub,
                                    color = Tok.dim,
                                    maxLines = 1
                                )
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

        sheetTool?.let { tool ->
            ToolQuickSheet(
                tool = tool,
                fav = true,
                total = Usage.count(ctx, tool.id),
                month = Usage.monthCount(ctx, tool.id),
                onDismiss = { sheetTool = null },
                onOpen = { onOpenTool(tool) },
                onToggleFav = {
                    ToolRepo.toggleFav(ctx, tool.id)
                    favList = favList.filter { it.id != tool.id }
                },
                onForget = { Usage.forget(ctx, tool.id) }
            )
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
