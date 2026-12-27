package com.roomarchive.server.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.roomarchive.server.Icons as AppIcons
import com.roomarchive.server.Usage
import kotlinx.coroutines.delay

/**
 * 全部工具：娱乐 / 工具 / 系统 三 Tab + 全局防抖搜索。
 * 数据唯一来源 ToolRepo.all（当前 81 项），收藏读写 Tools.isFav/setFav 同一份 SP。
 */
@Composable
fun ToolsScreen(onOpenTool: (ToolItem) -> Unit, focusSearchTick: Int = 0) {
    val ctx = LocalContext.current
    // 5.6.59：记住上次停留的分类，下次进来直接回到那一类
    val prefs = remember { ctx.getSharedPreferences("ik_tools", 0) }
    var sectionKey by remember {
        val saved = prefs.getString("tool_section", null)
        mutableStateOf(
            if (saved != null && ToolRepo.sections.any { it.first == saved }) saved
            else ToolRepo.sections.first().first
        )
    }
    var rawQuery by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    // 5.6.62：首页点搜索直接进来就弹键盘；等翻页动画起步一下，避免焦点抢在页面前面
    LaunchedEffect(focusSearchTick) {
        if (focusSearchTick > 0) {
            delay(260)
            try {
                focusRequester.requestFocus()
            } catch (_: Throwable) {
            }
        }
    }

    // 160ms 防抖：输入停顿后再进搜索
    LaunchedEffect(rawQuery) {
        delay(160)
        query = rawQuery.trim()
    }

    val searching = query.isNotEmpty()
    // 5.6.67：搜索时按返回键先清空搜索，再按一次才退出工具页
    androidx.activity.compose.BackHandler(enabled = searching) {
        rawQuery = ""
        query = ""
    }
    // 5.6.58：分组折叠状态与搜索框焦点（搜索历史只在聚焦且空输入时出现）
    var focused by remember { mutableStateOf(false) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    // 输入停顿后再记进搜索历史，避免把打一半的词也存进去
    LaunchedEffect(query) {
        if (query.isNotEmpty()) {
            delay(900)
            Usage.noteSearch(ctx, query)
        }
    }
    // 5.6.60：按「有没有用过」筛一遍，帮用户发现那批从没点开过的工具
    // 5.6.66：筛选状态也记住，下次进来还是刚才那套（分类切走时会自动退出，避免落进空列表）
    var unusedOnly by remember { mutableStateOf(prefs.getBoolean("tool_unused", false)) }
    // 5.6.63：长按任意一行弹快捷面板（打开 / 收藏 / 复制名字 / 忘掉记录）
    var sheetTool by remember { mutableStateOf<ToolItem?>(null) }
    // 5.6.63：分类内按本月使用次数排，常用的自动落到每组前四个，不用先展开
    var byUse by remember { mutableStateOf(prefs.getBoolean("tool_sort", false)) }
    // 忘掉记录后要重排 / 刷「已用」判断，单独一个版本号推动重算
    var usageVer by remember { mutableStateOf(0) }
    // 5.6.64：分类 → 上次滚到的第一个可见项
    val posMap = remember { mutableStateMapOf<String, Int>() }
    val baseItems = if (searching) ToolRepo.search(query) else ToolRepo.ofSection(sectionKey)
    val unusedIds = remember(baseItems, usageVer) {
        baseItems.filter { Usage.count(ctx, it.id) == 0L }.map { it.id }.toSet()
    }
    val items = if (!searching && unusedOnly) baseItems.filter { it.id in unusedIds } else baseItems

    // 收藏状态本地缓存，切换即时刷新；底层仍是 Tools 的 SP
    val favs = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(Unit) {
        ToolRepo.all.forEach { favs[it.id] = ToolRepo.isFav(ctx, it.id) }
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏：标题 + 搜索图标
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tok.pad, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(tr("全部工具"),
                fontSize = Tok.fsTitle,
                fontWeight = FontWeight.Bold,
                color = Tok.text,
                modifier = Modifier.weight(1f)
            )
            Box(
                Modifier
                    .size(Tok.touchMin)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        focusRequester.requestFocus()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Search, contentDescription = tr("搜索"), tint = Tok.sub, modifier = Modifier.size(20.dp))
            }
        }

        // 搜索框（顶栏下方）
        SearchField(
            query = rawQuery,
            onQueryChange = { rawQuery = it },
            focusRequester = focusRequester,
            hint = trf("搜索 {n} 项工具", ToolRepo.all.size),
            onFocus = { focused = it }
        )

        // 搜索历史：只在刚点开搜索框、还没输入时占位
        if (focused && rawQuery.isEmpty()) {
            var histVer by remember { mutableStateOf(0) }
            val hist = remember(focused, histVer) { Usage.searches(ctx) }
            if (hist.isNotEmpty()) SearchHistoryStrip(
                hist,
                onPick = { rawQuery = it },
                onRemove = {
                    Usage.removeSearch(ctx, it)
                    histVer++
                },
                onClearAll = {
                    Usage.clearSearches(ctx)
                    histVer++
                }
            )
        }

        // 计数行（右侧多一个「展开全部 / 收起全部」，长分组多的时候不用一组组点）
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Tok.pad, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                when {
                    searching -> tr("找到 ${items.size} 项")
                    unusedOnly -> trf("未用过 {n} 项", items.size)
                    else -> tr("共 ${ToolRepo.all.size} 项")
                },
                modifier = Modifier.weight(1f),
                fontSize = Tok.fsSub,
                color = Tok.dim
            )
            if (!searching) {
                Text(
                    if (byUse) tr("按常用") else tr("按默认"),
                    fontSize = Tok.fsSub,
                    color = if (byUse) Tok.accent else Tok.dim,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Tok.rPill))
                        .clickable {
                            byUse = !byUse
                            prefs.edit().putBoolean("tool_sort", byUse).apply()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                Spacer(Modifier.width(4.dp))
                val foldables = remember(items) {
                    items.groupBy { it.group.ifBlank { "其他" } }.filter { it.value.size > 4 }
                }
                if (foldables.isNotEmpty()) {
                    val allOpen = foldables.all { expanded[it.key] == true }
                    Text(
                        if (allOpen) tr("收起全部") else tr("展开全部"),
                        fontSize = Tok.fsSub,
                        color = Tok.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(Tok.rPill))
                            .clickable {
                                foldables.forEach { (k, _) -> expanded[k] = !allOpen }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (!searching) {
            // 5.6.57：最近打开过的工具做一条横向捷径，省得翻分组
            var recentVer by remember { mutableStateOf(0) }
            val recent = remember(items, recentVer) { ToolRepo.recent(ctx, 6) }
            if (recent.isNotEmpty()) {
                RecentStrip(recent, onOpenTool) { tool ->
                    Usage.forget(ctx, tool.id)
                    recentVer++
                }
            }
            // 分类 Tab
            SectionTabs(
                sections = ToolRepo.sections,
                current = sectionKey,
                onSelect = {
                    sectionKey = it
                    unusedOnly = false   // 5.6.61：切分类时退出筛选，否则可能落进一个空列表
                    prefs.edit().putBoolean("tool_unused", false).apply()
                    prefs.edit().putString("tool_section", it).apply()
                }
            )
            if (!searching && unusedIds.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Tok.pad, vertical = 2.dp)
                ) {
                    GlassCard(
                        onClick = {
                            unusedOnly = !unusedOnly
                            prefs.edit().putBoolean("tool_unused", unusedOnly).apply()
                        },
                        fluid = false,
                        shape = RoundedCornerShape(Tok.rPill),
                        padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            if (unusedOnly) tr("只看未用过") else trf("未用过 {n} 项", unusedIds.size),
                            fontSize = Tok.fsSub,
                            color = if (unusedOnly) Tok.accent else Tok.sub
                        )
                    }
                }
            }
        }

        val contentKey = if (searching) "search" else sectionKey
        AnimatedContent(
            targetState = contentKey,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                // 分类切换：新列表从行进方向浮入，旧列表反向退场；搜索仍走轻淡入，避免每个字都闪。
                (fadeIn(tween(260)) + slideInHorizontally(tween(320)) { it / 10 }) togetherWith
                    (fadeOut(tween(170)) + slideOutHorizontally(tween(230)) { -it / 12 })
            },
            label = "toolsList"
        ) { key ->
            // distinctBy：以后万一再有人给两个工具起同一个 id，列表也不会因重复 key 直接崩
            val list = (if (key == "search") ToolRepo.search(query) else ToolRepo.ofSection(key)).distinctBy { it.id }
            if (list.isEmpty()) {
                EmptySearch(
                    onClear = {
                        rawQuery = ""
                        query = ""
                    },
                    suggestions = if (key == "search") ToolRepo.hot().take(3) else emptyList(),
                    onOpen = onOpenTool,
                    // 5.6.64：搜不到时把最近搜过的词摆出来，一点就换个词试
                    recentQueries = if (key == "search") Usage.searches(ctx).take(4) else emptyList(),
                    onPickQuery = { rawQuery = it }
                )
            } else {
                // 5.6.64：每个分类记住自己滚到哪，切回来不用重新找位置；搜索仍从头看
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = posMap[key] ?: 0)
                LaunchedEffect(key, query) {
                    if (query.isEmpty()) listState.scrollToItem(posMap[key] ?: 0) else listState.scrollToItem(0)
                }
                LaunchedEffect(listState) {
                    snapshotFlow { listState.firstVisibleItemIndex }.collect {
                        if (query.isEmpty()) posMap[key] = it
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = Tok.pad, vertical = Tok.gap),
                    verticalArrangement = Arrangement.spacedBy(Tok.gap)
                ) {
                    // 按「高频入口 / 影音媒体 / 设备检测 …」分组，组内按 Tools.rankOf 的顺序；
                    // 不再把 70+ 个按钮平铺成一条没有层次的流水线。
                    if (list.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                if (unusedOnly) tr("这一分类都用过了") else tr("这一分类还没有工具"),
                                fontSize = Tok.fsBody,
                                color = Tok.dim,
                                modifier = Modifier.padding(horizontal = Tok.pad, vertical = 24.dp)
                            )
                        }
                    }
                    // 5.6.67：搜索时先报一句结果数，太多/太少一眼知道该不该换词
                    if (searching) {
                        item(key = "hitcount") {
                            Text(
                                trf("{n} 个结果", list.size),
                                fontSize = Tok.fsSub,
                                color = Tok.dim,
                                modifier = Modifier.padding(horizontal = Tok.pad, vertical = 2.dp)
                            )
                        }
                    }
                    val grouped0 = list.groupBy { it.group.ifBlank { "其他" } }
                    // 按常用排序时保留分组，只调整组内顺序——跨组重排会让分组标题失去意义
                    val grouped = if (byUse) {
                        @Suppress("UNUSED_EXPRESSION") usageVer
                        grouped0.mapValues { (_, ts) ->
                            ts.sortedWith(
                                compareByDescending<ToolItem> { Usage.monthCount(ctx, it.id) }
                                    .thenBy { it.rank }
                            )
                        }
                    } else grouped0
                    grouped.forEach { (group, tools) ->
                        item(key = "group_$group") {
                            GroupHeader(tr(group), tools.size)
                        }
                        // 5.6.58：长分组默认只露 4 个，点「展开」看全部；搜索时不折叠
                        val open = searching || expanded[group] == true
                        val shown = if (open) tools else tools.take(4)
                        items(shown.size, key = { shown[it].id }) { idx ->
                            val tool = shown[idx]
                            ToolRow(
                                tool = tool,
                                query = query,
                                fav = favs[tool.id] == true,
                                onOpen = { onOpenTool(tool) },
                                onLongPress = { sheetTool = tool },
                                onMenu = { sheetTool = tool },
                                onToggleFav = {
                                    val now = ToolRepo.toggleFav(ctx, tool.id)
                                    favs[tool.id] = now
                                }
                            )
                        }
                        if (!searching && tools.size > 4) {
                            item(key = "more_$group") {
                                GroupMore(open = open, rest = tools.size - 4) {
                                    expanded[group] = !open
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5.6.63：长按面板（Dialog 独立窗口，不占列表布局）
        sheetTool?.let { tool ->
            ToolQuickSheet(
                tool = tool,
                fav = favs[tool.id] == true,
                total = Usage.count(ctx, tool.id),
                month = Usage.monthCount(ctx, tool.id),
                onDismiss = { sheetTool = null },
                onOpen = { onOpenTool(tool) },
                onToggleFav = {
                    val now = ToolRepo.toggleFav(ctx, tool.id)
                    favs[tool.id] = now
                },
                onForget = {
                    Usage.forget(ctx, tool.id)
                    usageVer++
                }
            )
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    focusRequester: FocusRequester,
    hint: String,
    onFocus: (Boolean) -> Unit = {}
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tok.pad)
            .glassSurface(radius = Tok.rPill, strength = 0.9f)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = Tok.dim, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(hint, fontSize = Tok.fsBody, color = Tok.dim)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Tok.accentSoft),
                    textStyle = androidx.compose.ui.text.TextStyle(color = Tok.text, fontSize = Tok.fsBody),
                    modifier = Modifier.focusRequester(focusRequester).onFocusChanged { onFocus(it.isFocused) }
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            onQueryChange("")
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Close, contentDescription = tr("清空"), tint = Tok.sub, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionTabs(
    sections: List<Pair<String, String>>,
    current: String,
    onSelect: (String) -> Unit
) {
    val target = sections.indexOfFirst { it.first == current }.coerceAtLeast(0)
    val position by animateFloatAsState(
        targetValue = target.toFloat(),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "sectionThumb"
    )
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tok.pad, vertical = 4.dp)
            .glassSurface(radius = Tok.rPill, strength = 0.85f)
            .padding(4.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(38.dp)) {
            val cell = maxWidth / sections.size
            // 单个选中块横向滑动，分类切换不再靠每个按钮自己换底色。
            Box(
                Modifier
                    .offset(x = cell * position)
                    .width(cell)
                    .height(38.dp)
                    .clip(RoundedCornerShape(Tok.rPill))
                    // v5.5.103：选中块从实色改成玻璃——半透明蓝紫 + 顶部高光 + 亮边
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Tok.accent.copy(alpha = if (Tok.dark) 0.86f else 0.72f),
                                Tok.accentAlt.copy(alpha = if (Tok.dark) 0.78f else 0.58f)
                            )
                        )
                    )
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.32f),
                                Color.White.copy(alpha = 0.05f),
                                Color.Transparent
                            )
                        )
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.10f))
                        ),
                        RoundedCornerShape(Tok.rPill)
                    )
            )
            Row(Modifier.fillMaxSize()) {
                sections.forEach { (key, label) ->
                    val selected = key == current
                    val color by animateColorAsState(
                        targetValue = if (selected) Color.White else Tok.sub,
                        animationSpec = tween(220),
                        label = "sectionLabel"
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(key) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label,
                            fontSize = Tok.fsSub,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = color
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(name: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, top = 6.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(width = 3.dp, height = 16.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Tok.accentSoft)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            name,
            fontSize = Tok.fsBody,
            fontWeight = FontWeight.Bold,
            color = Tok.text,
            modifier = Modifier.weight(1f)
        )
        Text(trf("{n} 项", count), fontSize = Tok.fsSub, color = Tok.dim)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ToolRow(
    tool: ToolItem,
    query: String = "",
    fav: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit = {},
    onMenu: () -> Unit = {},
    onToggleFav: () -> Unit
) {
    GlassCard(
        padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        // onClick 交给 combinedClickable 统一处理，避免和地方面板的手势叠一层
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ToolIconBlock(tool)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    highlightHit(tool.enName(), query),
                    fontSize = Tok.fsBody,
                    fontWeight = FontWeight.SemiBold,
                    color = Tok.text
                )
                if (tool.enDesc().isNotEmpty()) {
                    Text(
                        highlightHit(tool.enDesc(), query),
                        fontSize = Tok.fsSub,
                        color = Tok.sub,
                        maxLines = 1
                    )
                }
            }
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onToggleFav),
                contentAlignment = Alignment.Center
            ) {
                // 5.5.142：收藏时星标"咚"一下（放大 1.3 再弹回），取消收藏直接复位，不弹。
                val starScale = remember { Animatable(1f) }
                LaunchedEffect(fav) {
                    if (fav) {
                        starScale.animateTo(1.3f, tween(110))
                        starScale.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow))
                    } else {
                        starScale.snapTo(1f)
                    }
                }
                Icon(
                    if (fav) Icons.Filled.Star else Icons.Filled.FavoriteBorder,
                    contentDescription = tr("收藏"),
                    tint = if (fav) Tok.warn else Tok.dim,
                    modifier = Modifier.size(20.dp).scale(starScale.value)
                )
            }
            // 5.6.65：长按菜单藏得深，行末给一个看得见的「⋯」，点它同样弹面板
            Box(
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onMenu
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = tr("更多操作"),
                    tint = Tok.dim,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/** 5.6.59：搜索时把名字/描述里命中的那一段染成强调色，扫一眼就知道为什么命中 */
private fun highlightHit(text: String, query: String): AnnotatedString {
    if (query.isEmpty()) return AnnotatedString(text)
    // 5.6.66 的搜索是空格分词，高亮也得按词来。以前拿整串 "备份 恢复" 去 indexOf，
    // 一定找不到，结果是分词搜索下所有行都不高亮。
    val words = query.trim().split(' ').filter { it.isNotEmpty() }.distinct()
    if (words.isEmpty()) return AnnotatedString(text)
    val ranges = ArrayList<IntRange>()
    for (w in words) {
        var from = 0
        while (from <= text.length - w.length) {
            val i = text.indexOf(w, from, ignoreCase = true)
            if (i < 0) break
            val end = (i + w.length).coerceAtMost(text.length)
            ranges.add(i until end)
            from = end.coerceAtLeast(i + 1)
        }
    }
    if (ranges.isEmpty()) return AnnotatedString(text)
    ranges.sortBy { it.first }
    val merged = ArrayList<IntRange>()
    for (r in ranges) {
        val last = merged.lastOrNull()
        if (last != null && r.first <= last.last + 1) {
            if (r.last > last.last) merged[merged.size - 1] = last.first..r.last
        } else merged.add(r)
    }
    return buildAnnotatedString {
        var at = 0
        for (r in merged) {
            if (r.first > at) append(text.substring(at, r.first))
            withStyle(SpanStyle(color = Tok.accent, fontWeight = FontWeight.SemiBold)) {
                append(text.substring(r.first, (r.last + 1).coerceAtMost(text.length)))
            }
            at = r.last + 1
        }
        if (at < text.length) append(text.substring(at))
    }
}

/** 40dp 圆角图标块：底色取工具主题色，图标由 Icons 代码绘制 */
@Composable
fun ToolIconBlock(tool: ToolItem, size: androidx.compose.ui.unit.Dp = 40.dp) {
    val ctx = LocalContext.current
    val bitmap = remember(tool.id, Tok.dark) {
        val iconColor = if (Tok.dark) 0xFFFFFFFF.toInt() else 0xFF0B1526.toInt()
        AppIcons.of(ctx, tool.icon, iconColor, 22).toBitmap(64, 64).asImageBitmap()
    }
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(tool.color).copy(alpha = 0.32f),
                        Color(tool.color).copy(alpha = 0.16f)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.foundation.Image(
            bitmap = bitmap,
            contentDescription = tool.enName(),
            modifier = Modifier.size(22.dp)
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SearchHistoryStrip(
    items: List<String>,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Tok.pad, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items.forEach { q ->
            // 5.6.60：长按删掉这一个词，不用为删一个词去清空全部
            Box(
                Modifier
                    .clip(RoundedCornerShape(Tok.rPill))
                    .background(Tok.glass)
                    .combinedClickable(
                        onClick = { onPick(q) },
                        onLongClick = { onRemove(q) }
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(q, fontSize = Tok.fsSub, color = Tok.sub, maxLines = 1)
            }
        }
        // 5.6.62：不想一个个长按，给一个总清
        Box(
            Modifier
                .clip(RoundedCornerShape(Tok.rPill))
                .background(Tok.glass)
                .clickable(onClick = onClearAll)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(tr("清空"), fontSize = Tok.fsSub, color = Tok.dim, maxLines = 1)
        }
    }
}

@Composable
private fun GroupMore(open: Boolean, rest: Int, onToggle: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = 2.dp)
            .clip(RoundedCornerShape(Tok.rPill))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onToggle)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (open) tr("收起") else trf("展开其余 {n} 个", rest),
            fontSize = Tok.fsSub,
            color = Tok.dim
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RecentStrip(
    items: List<ToolItem>,
    onOpen: (ToolItem) -> Unit,
    onRemove: (ToolItem) -> Unit
) {
    Column {
        Text(
            tr("最近使用"),
            fontSize = Tok.fsSub,
            color = Tok.dim,
            modifier = Modifier.padding(horizontal = Tok.pad, vertical = 2.dp)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Tok.pad, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items.forEach { tool ->
                // 5.6.61：和台账同源，长按就把这一条从「最近使用」里拿掉
                GlassCard(
                    fluid = false,
                    shape = RoundedCornerShape(Tok.rPill),
                    padding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                    // onClick 留给 combinedClickable 统一处理，避免两套手势叠加
                    modifier = Modifier.combinedClickable(
                        onClick = { onOpen(tool) },
                        onLongClick = { onRemove(tool) }
                    )
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ToolIconBlock(tool, 22.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(tool.enName(), fontSize = Tok.fsSub, color = Tok.text, maxLines = 1)
                    }
                }
            }
        }
        Box(Modifier.height(4.dp))
    }
}

@Composable
private fun EmptySearch(
    onClear: () -> Unit,
    suggestions: List<ToolItem> = emptyList(),
    onOpen: (ToolItem) -> Unit = {},
    recentQueries: List<String> = emptyList(),
    onPickQuery: (String) -> Unit = {}
) {
    Column(
        Modifier.fillMaxSize().padding(Tok.pad),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(tr("没有匹配的工具"), fontSize = Tok.fsH, color = Tok.sub)
        Spacer(Modifier.height(6.dp))
        Text(tr("可以只打拼音首字母，例如 bf 找备份、kjql 找空间清理"), fontSize = Tok.fsSub, color = Tok.dim)
        Spacer(Modifier.height(Tok.gap))
        GlassCard(
            onClick = onClear,
            shape = RoundedCornerShape(Tok.rPill),
            padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
        ) {
            Text(tr("清空搜索"), fontSize = Tok.fsBody, color = Tok.text)
        }
        if (recentQueries.isNotEmpty()) {
            Spacer(Modifier.height(Tok.gap))
            Text(tr("换个词试试"), fontSize = Tok.fsSub, color = Tok.dim)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                recentQueries.take(4).forEach { q ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(Tok.rPill))
                            .background(Tok.glass)
                            .clickable(onClick = { onPickQuery(q) })
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(q, fontSize = Tok.fsSub, color = Tok.sub, maxLines = 1)
                    }
                }
            }
        }
        if (suggestions.isNotEmpty()) {
            Spacer(Modifier.height(Tok.gap))
            Text(tr("也可以直接打开这些"), fontSize = Tok.fsSub, color = Tok.dim)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                suggestions.take(3).forEach { t ->
                    GlassCard(
                        onClick = { onOpen(t) },
                        fluid = false,
                        shape = RoundedCornerShape(Tok.rPill),
                        padding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(t.enName(), fontSize = Tok.fsSub, color = Tok.text, maxLines = 1)
                    }
                }
            }
        }
    }
}
