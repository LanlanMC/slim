package com.storm.shijuan.ui.comic

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storm.shijuan.data.source.comic.*
import com.storm.shijuan.data.storage.Store
import com.storm.shijuan.ui.components.*
import com.storm.shijuan.ui.theme.AppThemeStyle
import com.storm.shijuan.ui.theme.LocalAppThemeStyle
import com.storm.shijuan.ui.theme.LocalEinkMode
import com.storm.shijuan.ui.theme.prismShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/** 漫画界面状态容器：页面切换/进入阅读器返回后保留搜索词、选源和列表结果，避免搜索后打开漫画返回时掉回书架或清空结果 */
class ComicSearchState {
    var query by mutableStateOf("")
    var list by mutableStateOf<List<Comic>>(emptyList())
    var hits by mutableStateOf<List<ComicHit>>(emptyList())
    var fromRank by mutableStateOf(true)
    var picked by mutableStateOf("all")
    var tab by mutableIntStateOf(0)
    var searchToken by mutableIntStateOf(0)
    var error by mutableStateOf("")
    var tick by mutableIntStateOf(0)
    var rankLoaded by mutableStateOf(false)
    var lastRankTick by mutableIntStateOf(-1)
    val gridState = androidx.compose.foundation.lazy.grid.LazyGridState()
}

/* ──────────────────────────── 漫画首页 ──────────────────────────── */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComicScreen(
    store: Store,
    onOpen: (Comic) -> Unit,
    onOpenDrawer: () -> Unit = {},
    offline: Boolean = false,
    onOpenCache: () -> Unit = {},
    state: ComicSearchState = remember { ComicSearchState() },
) {
    var query by state::query
    var list by state::list
    var hits by state::hits
    var fromRank by state::fromRank
    var picked by state::picked
    var tab by state::tab
    var searchToken by state::searchToken
    var error by state::error
    var tick by state::tick
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isMiuix = LocalAppThemeStyle.current == AppThemeStyle.MiuiX

    val records = remember(tick, store.comicTick) {
        store.comicRecords().filter { it.comic.sourceId != "jm" }
    }

    // 顶部三个入口：探索 / 书架 / 缓存
    var shelfTick by remember { mutableStateOf(0) }
    val shelfList = remember(tab, shelfTick, store.comicTick) {
        store.comicShelf().filter { it.sourceId != "jm" }
    }
    val dlTasks = ComicDownloader.tasks
    // 首次进入优先渲染本地缓存榜单（0 秒出内容），后台静默刷新
    val cachedHits = remember { store.cachedComicHits() }
    if (hits.isEmpty() && cachedHits.isNotEmpty()) {
        hits = cachedHits
        list = ComicRepo.merge(cachedHits)
        fromRank = true
    }
    // 封面补全的触发器：列表先出来，封面随后一批批填上
    var coverToken by remember { mutableStateOf(0) }

    LaunchedEffect(tick, query.isNotBlank()) {
        if (offline) return@LaunchedEffect
        if (query.isNotBlank()) return@LaunchedEffect
        if (state.rankLoaded && tick == state.lastRankTick && hits.isNotEmpty()) return@LaunchedEffect
        state.lastRankTick = tick
        if (hits.isEmpty()) loading = true
        error = ""
        val activeSources = ComicRepo.sources
        coroutineScope {
            activeSources.forEach { src ->
                launch(Dispatchers.IO) {
                    val t0 = System.currentTimeMillis()
                    val hit = runCatching {
                        val future = ComicRepo.pool.submit(java.util.concurrent.Callable { src.home() })
                        runCatching { future.get(15, java.util.concurrent.TimeUnit.SECONDS) }.getOrElse {
                            future.cancel(true)
                            emptyList()
                        }
                    }.fold(
                        onSuccess = { clist ->
                            if (clist.isEmpty()) {
                                ComicHit(src.id, src.name, emptyList(), false, System.currentTimeMillis() - t0, "无数据")
                            } else {
                                ComicHit(src.id, src.name, clist, true, System.currentTimeMillis() - t0)
                            }
                        },
                        onFailure = {
                            ComicHit(src.id, src.name, emptyList(), false, System.currentTimeMillis() - t0, it.message ?: "失败")
                        },
                    )
                    withContext(Dispatchers.Main) {
                        // 谁先回谁先上！增量刷新列表，无需等待其它慢源
                        hits = (hits.filterNot { it.sourceId == hit.sourceId } + hit)
                        list = ComicRepo.merge(hits)
                        fromRank = true
                        loading = false
                        if (hit.ok && hit.list.isNotEmpty()) {
                            store.saveComicHits(hits)
                            coverToken++
                        }
                    }
                }
            }
        }
        if (list.isNotEmpty()) state.rankLoaded = true
        if (list.isEmpty()) error = "榜单没解析出内容，换个时间再试"
        loading = false
    }

    // 搜索触发：用 searchToken 驱动（复用状态容器里的 gridState，详情页返回时保持滚动位置不回顶）
    val gridState = state.gridState
    LaunchedEffect(searchToken) {
        val kw = query.trim()
        if (searchToken == 0) return@LaunchedEffect
        if (kw.isEmpty()) return@LaunchedEffect
        loading = true
        error = ""
        gridState.scrollToItem(0)
        hits = emptyList()
        list = emptyList()
        fromRank = false
        val allSources = ComicRepo.sources.map { it.id }
        withContext(Dispatchers.IO) {
            ComicRepo.searchAll(kw, allSources) { hit ->
                // 增量流式渲染：任一源出结果立刻呈现在屏幕上，无需等待其它慢源
                scope.launch(Dispatchers.Main) {
                    val updatedHits = hits.filterNot { it.sourceId == hit.sourceId } + hit
                    hits = updatedHits
                    val merged = ComicRepo.merge(updatedHits, kw)
                    list = merged
                    if (merged.isNotEmpty()) {
                        loading = false
                        coverToken++
                    }
                }
            }
        }
        loading = false
        if (list.isEmpty()) {
            error = if (hits.all { !it.ok }) "几个源都连不上，检查一下网络" else "没搜到「$kw」，换个关键词"
        }
        coverToken++
    }

    // 封面按源并发补，补好一个就地刷新，不影响已经显示出来的列表
    LaunchedEffect(coverToken) {
        if (coverToken == 0) return@LaunchedEffect
        val snapshot = hits
        val pend = snapshot.filter { it.ok && it.list.any { c -> c.cover.isBlank() } }
        if (pend.isEmpty()) return@LaunchedEffect
        coroutineScope {
            pend.forEach { h ->
                launch(Dispatchers.IO) {
                    val src = ComicRepo.byIdOrNull(h.sourceId) ?: return@launch
                    val future = ComicRepo.pool.submit(java.util.concurrent.Callable { src.fillCovers(h.list) })
                    val got = runCatching { future.get(15, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()
                    if (got != null && got.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            val updated = h.copy(list = got)
                            val nextHits = hits.map { if (it.sourceId == updated.sourceId) updated else it }
                            hits = nextHits
                            list = ComicRepo.merge(nextHits, query)
                            if (query.isBlank()) store.saveComicHits(nextHits)
                        }
                    }
                }
            }
        }
    }

    // 当前选中源要展示的列表（支持智能相关度排序）
    val shown = remember(hits, picked, query) {
        if (picked == "all") ComicRepo.merge(hits, query)
        else hits.firstOrNull { it.sourceId == picked }?.list ?: emptyList()
    }

    val isPrism = LocalAppThemeStyle.current == AppThemeStyle.Prism && !LocalEinkMode.current
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawerButton(onClick = onOpenDrawer)
            Spacer(Modifier.width(10.dp))
            Text(
                "漫画",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(6.dp))

        run {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜漫画名，回车开始") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                singleLine = true,
                shape = if (isPrism) prismShape(16.dp) else RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    searchToken++
                }),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (query.isNotBlank()) {
                            IconButton(onClick = {
                                query = ""
                                error = ""
                                tick++
                            }) {
                                Icon(Icons.Rounded.Delete, "清除", Modifier.size(18.dp))
                            }
                        }
                        IconButton(onClick = { searchToken++ }) {
                            Icon(Icons.Rounded.Search, "搜索", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isMiuix) {
                top.yukonga.miuix.kmp.basic.SmallTitle(
                    text = if (fromRank) "热门榜" else "搜索结果",
                    insideMargin = PaddingValues(0.dp),
                )
            } else {
                Text(
                    if (fromRank) "热门榜" else "搜索结果",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                if (loading) "加载中…" else "${shown.size} 部",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = {
                if (query.isBlank()) tick++ else searchToken++
            }) {
                Icon(Icons.Rounded.Refresh, "刷新", Modifier.size(19.dp))
            }
        }

        if (store.isDevModeEnabled) {
            var showComicDevLog by remember { mutableStateOf(false) }
            val devLogCtx = LocalContext.current
            Surface(
                shape = if (isPrism) prismShape(16.dp) else RoundedCornerShape(14.dp),
                color = if (isPrism) prismCardColor() else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 4.dp),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "开发者 漫画源详情 (${hits.size}/${ComicRepo.sources.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { showComicDevLog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) { Text("完整日志", fontSize = 12.sp) }
                    }
                    val hitMap = hits.associateBy { it.sourceId }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 150.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ComicRepo.sources.forEach { src ->
                            val h = hitMap[src.id]
                            val txt = when {
                                h == null -> if (loading) "请求中…" else "未触发"
                                h.ok -> "成功 ${h.list.size}部 ${h.ms}ms"
                                else -> "失败 ${h.ms}ms ${h.error}"
                            }
                            val col = when {
                                h == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                h.ok -> Color(0xFF4C7A54)
                                else -> MaterialTheme.colorScheme.error
                            }
                            Text(
                                "${src.name}: $txt",
                                fontSize = 11.sp,
                                color = col,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (showComicDevLog) {
                val rev = com.storm.shijuan.data.core.DevLog.revision
                val logLines = remember(rev) { com.storm.shijuan.data.core.DevLog.entries() }
                AdaptiveDialog(
                    onDismissRequest = { showComicDevLog = false },
                    title = { Text("完整运行日志 (${logLines.size} 条)", fontSize = 16.sp) },
                    text = {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 160.dp, max = 380.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                if (logLines.isEmpty()) "暂无日志" else logLines.joinToString("\n"),
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showComicDevLog = false }) { Text("关闭") }
                    },
                    dismissButton = {
                        Row {
                            TextButton(onClick = { com.storm.shijuan.data.core.DevLog.clear() }) { Text("清空") }
                            TextButton(onClick = {
                                copyTextToClipboard(devLogCtx, com.storm.shijuan.data.core.DevLog.dumpText(), "拾卷日志")
                            }) { Text("复制") }
                        }
                    },
                )
            }
        }



        if (error.isNotBlank() && shown.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { if (query.isBlank()) tick++ else searchToken++ },
                    ) {
                        Text("重试")
                    }
                }
            }
        }

        if (loading && shown.isEmpty() && error.isBlank()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                SlimLoadingIndicator(message = "正在加载漫画…")
            }
        } else {
            LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            state = gridState,
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
            if (fromRank && records.isNotEmpty()) {
                item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "继续看",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        androidx.compose.foundation.lazy.LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(records, key = { it.comic.url }) { rec ->
                                Column(
                                    Modifier.width(78.dp).clickable {
                                        onOpen(rec.comic)
                                    }
                                ) {
                                    BookCover(
                                        cover = rec.comic.cover,
                                        name = rec.comic.name,
                                        modifier = Modifier.fillMaxWidth().aspectRatio(0.74f),
                                        corner = 9.dp,
                                    )
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        rec.comic.name,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        rec.chapterName,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    }
                }
            }

            itemsIndexed(shown, key = { _, c -> c.url }) { i, c ->
                val comicItem: @Composable () -> Unit = {
                Column(
                    Modifier.clickable { onOpen(c) }
                        .then(if (isMiuix) Modifier.padding(8.dp) else Modifier)
                ) {
                    BookCover(
                        cover = c.cover,
                        name = c.name,
                        modifier = Modifier.fillMaxWidth().aspectRatio(0.74f),
                        corner = 10.dp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        c.name,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (c.author.isNotBlank()) {
                        Text(
                            "作者：${c.author}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (c.latest.isNotBlank()) {
                        Text(
                            c.latest,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (picked == "all") {
                        Text(
                            c.sourceName,
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                            maxLines = 1,
                        )
                    }
                }
                }
                if (isMiuix) {
                    top.yukonga.miuix.kmp.basic.Card(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 16.dp,
                    ) { comicItem() }
                } else {
                    comicItem()
                }
            }
        }
        }
    }
}

/* ──────────────────── 漫画书架 ──────────────────── */

@Composable
private fun ComicShelfGrid(
    items: List<Comic>,
    store: Store,
    onOpen: (Comic) -> Unit,
    onChanged: () -> Unit,
    offline: Boolean = false,
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (offline) "离线模式：没有缓存过的漫画" else "漫画书架还空着",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    if (offline) "联网后进漫画详情页点「缓存整本」，下载完断网也能看"
                    else "在详情页点「加入书架」，看过的也会自动进这里",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(items, key = { _, c -> c.sourceId + c.url }) { _, c ->
            val cached = remember(c.url) { ComicDownloader.cachedChapters(c).size }
            Column(Modifier.clickable { onOpen(c) }) {
                Box {
                    BookCover(
                        cover = c.cover,
                        name = c.name,
                        modifier = Modifier.fillMaxWidth().aspectRatio(0.74f),
                        corner = 10.dp,
                    )
                    if (cached > 0) {
                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(5.dp)
                                .background(Color(0xCC000000), RoundedCornerShape(6.dp))
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Text("已存 $cached", fontSize = 9.sp, color = Color.White)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    c.name,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        c.sourceName,
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    Text(
                        "移出",
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable {
                            store.removeComicFromShelf(c)
                            onChanged()
                        },
                    )
                }
            }
        }
    }
}

/* ──────────────────── 缓存下载管理 ──────────────────── */

@Composable
internal fun DownloadPanel(
    tasks: List<DownloadTask>,
    onOpenComic: (Comic) -> Unit,
    onOpenCache: () -> Unit = {},
) {
    if (tasks.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("还没有缓存任务", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(
                    "进漫画详情页，右上角 ⋮ → 缓存整本",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                OutlinedButton(onClick = onOpenCache) { Text("下载管理", fontSize = 12.sp) }
            }
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            OutlinedButton(
                onClick = onOpenCache,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("下载管理 (占用 / 进度 / 删除)", fontSize = 12.sp)
            }
        }
        items(tasks, key = { it.key }) { t ->
            val isPrismCard = LocalAppThemeStyle.current == AppThemeStyle.Prism && !LocalEinkMode.current
            Card(
                shape = if (isPrismCard) prismShape(16.dp) else RoundedCornerShape(14.dp),
                colors = if (isPrismCard) CardDefaults.cardColors(containerColor = prismCardColor()) else CardDefaults.cardColors(),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BookCover(
                            cover = t.comic.cover,
                            name = t.comic.name,
                            modifier = Modifier.width(46.dp).aspectRatio(0.74f),
                            corner = 8.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.comic.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                when (t.state) {
                                    STATE_RUNNING -> {
                                        val spd = if (t.speedFormatted.isNotBlank()) "  ${t.speedFormatted}" else ""
                                        "${t.currentChapter.ifBlank { "准备中…" }}$spd"
                                    }
                                    STATE_PAUSED -> "已暂停"
                                    STATE_DONE -> "已缓存完 ${t.pagesDone} 张"
                                    STATE_ERROR -> t.error.ifBlank { "出错了" }
                                    else -> "等待中"
                                },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        when (t.state) {
                            STATE_RUNNING -> TextButton(onClick = { ComicDownloader.pause(t.key) }) { Text("暂停", fontSize = 12.sp) }
                            STATE_PAUSED, STATE_ERROR -> TextButton(onClick = { ComicDownloader.resume(t.key) }) { Text("继续", fontSize = 12.sp) }
                            STATE_DONE -> TextButton(onClick = { onOpenComic(t.comic) }) { Text("去看", fontSize = 12.sp) }
                        }
                        IconButton(onClick = { ComicDownloader.remove(t.key) }) {
                            Icon(Icons.Rounded.Delete, "删除", Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    AdaptiveLinearProgressIndicator(
                        progress = { t.percent },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                    )
                    Spacer(Modifier.height(5.dp))
                    Row {
                        Text(
                            "${t.doneChapters}/${t.total} 话  ${t.pagesDone} 张" +
                                (if (t.bytes > 0) "  ${fmtSize(t.bytes)}" else "") +
                                (if (t.speedFormatted.isNotBlank()) "  ${t.speedFormatted}" else ""),
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        Text("${(t.percent * 100).toInt()}%", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

internal fun fmtSize(b: Long): String = when {
    b >= 1024L * 1024 * 1024 -> "%.1fG".format(b / 1024.0 / 1024 / 1024)
    b >= 1024L * 1024 -> "%.1fM".format(b / 1024.0 / 1024)
    b >= 1024 -> "%.0fK".format(b / 1024.0)
    else -> "${b}B"
}

/* ──────────────────────────── 漫画详情 ──────────────────────────── */

