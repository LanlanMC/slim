package com.storm.shijuan.ui.comic

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.SubcomposeAsyncImage
import com.storm.shijuan.data.model.PAGE_MODE_CURL
import com.storm.shijuan.data.model.PAGE_MODE_MANGA
import com.storm.shijuan.data.model.PAGE_MODE_SLIDE
import com.storm.shijuan.data.network.Offline
import com.storm.shijuan.data.source.comic.Comic
import com.storm.shijuan.data.source.comic.ComicChapter
import com.storm.shijuan.data.source.comic.ComicDownloader
import com.storm.shijuan.data.source.comic.ComicRepo
import com.storm.shijuan.data.storage.ReadingStatsStore
import com.storm.shijuan.data.storage.Store
import com.storm.shijuan.ui.ComicImages
import com.storm.shijuan.ui.components.*
import com.storm.shijuan.ui.reader.*
import com.storm.shijuan.ui.theme.LocalEinkMode
import com.storm.shijuan.ui.theme.ThemeColorGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt


@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ComicReaderScreen(
    comic: Comic,
    chapters: List<ComicChapter>,
    startIndex: Int,
    store: Store,
    onBack: () -> Unit,
    initialPage: Int = 0,
) {
    var activeComic by remember(comic.url) { mutableStateOf(comic) }
    var activeChapters by remember(comic.url) { mutableStateOf(chapters) }
    var index by remember(comic.url, startIndex) { mutableIntStateOf(startIndex.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))) }
    var targetPage by remember(comic.url) { mutableIntStateOf(initialPage) }
    var images by remember(activeComic.url, index) { mutableStateOf<List<String>>(emptyList()) }
    var pageHeaders by remember(activeComic.url) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember(activeComic.url, index) { mutableStateOf(true) }
    var error by remember(activeComic.url, index) { mutableStateOf("") }
    var attempt by remember(activeComic.url, index) { mutableIntStateOf(0) }
    var chrome by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }
    var showSourceSwitcher by remember { mutableStateOf(false) }
    var searchingAltSources by remember { mutableStateOf(false) }
    var altComics by remember { mutableStateOf<List<Comic>>(emptyList()) }
    var altSourceError by remember { mutableStateOf("") }
    val einkMode = LocalEinkMode.current
    var mode by remember { mutableStateOf(store.comicMode()) }
    val isCurlMode = (mode == "curl" && !einkMode)
    var zoomable by remember { mutableStateOf(store.comicZoom()) }
    var fromCache by remember { mutableStateOf(false) }
    // 整页缩放（PDF 阅读器那种），不是单张图各缩各的
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var zoomOffset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    val scope = rememberCoroutineScope()
    val listState = key(activeComic.url, index) {
        androidx.compose.foundation.lazy.rememberLazyListState()
    }
    val pagerState = key(activeComic.url, index) {
        androidx.compose.foundation.pager.rememberPagerState(
            initialPage = 0,
            pageCount = { images.size }
        )
    }
    var curlPage by remember(activeComic.url, index) { mutableIntStateOf(0) }
    var curlViewRef by remember(activeComic.url, index) { mutableStateOf<BookCurlView?>(null) }

    fun currentComicPage(): Int = when {
        isCurlMode -> curlPage
        mode != "scroll" -> pagerState.currentPage
        else -> listState.firstVisibleItemIndex
    }

    val defaultHeaders = remember(activeComic.sourceId) { ComicRepo.imageHeaders(activeComic) }
    val activeHeaders = if (pageHeaders.isNotEmpty()) pageHeaders else defaultHeaders

    // HorizontalPager keeps the adjacent page composed; the lazy list prefetches as it scrolls.
    // Enqueuing the same URLs separately races the visible image for the same connection.
    val ctx = LocalContext.current

    LaunchedEffect(images, fromCache) {
        if (images.isEmpty() || fromCache) return@LaunchedEffect
        // 下一话的图地址也顺手要回来
        ComicRepo.prefetchPages(activeComic, activeChapters.getOrNull(index + 1))
    }

    // 章节图片加载完成或切换翻页方式后，精确定位目标页码，保持阅读进度不变
    LaunchedEffect(images, index, mode, einkMode) {
        if (images.isNotEmpty()) {
            val dest = if (targetPage < 0) images.size - 1 else targetPage.coerceIn(0, images.size - 1)
            when {
                isCurlMode -> {
                    curlPage = dest
                    curlViewRef?.jumpToPage(dest)
                }
                mode != "scroll" -> runCatching { pagerState.scrollToPage(dest) }
                else -> runCatching { listState.scrollToItem(dest) }
            }
            store.putComicRecord(activeComic, index, activeChapters.getOrNull(index)?.name.orEmpty(), dest)
        }
    }

    // 漫画阅读时长与页数统计（用于桌面小组件与应用内统计）
    ReadingSessionTimeTracker(
        bookId = activeComic.url,
        bookTitle = activeComic.name,
        isComic = true,
    )
    val countedComicPages = remember { HashSet<String>() }

    LaunchedEffect(images.size, mode, einkMode, activeHeaders, index) {
        if (images.isEmpty()) return@LaunchedEffect
        snapshotFlow { currentComicPage() }.collect { p ->
            if (p in images.indices) {
                targetPage = p
                store.putComicRecord(activeComic, index, activeChapters.getOrNull(index)?.name.orEmpty(), p)
                val pageKey = "${activeComic.url}|$index|$p"
                if (countedComicPages.add(pageKey)) {
                    withContext(Dispatchers.IO) {
                        ReadingStatsStore.recordComicPages(
                            context = ctx,
                            deltaPages = 1L,
                            bookId = activeComic.url,
                            bookTitle = activeComic.name,
                        )
                    }
                }
            }
        }
    }

    val chapter = activeChapters.getOrNull(index)

    fun switchComicChapter(newIndex: Int, fallbackLastPage: Boolean = false) {
        if (newIndex !in activeChapters.indices || newIndex == index) return
        val curPage = currentComicPage()
        if (images.isNotEmpty() && curPage in images.indices) {
            store.putComicRecord(activeComic, index, activeChapters.getOrNull(index)?.name.orEmpty(), curPage)
        }
        val saved = store.loadComicChapterPage(activeComic.url, newIndex)
        targetPage = if (saved > 0) saved else if (fallbackLastPage) -1 else 0
        index = newIndex
    }

    // 点屏幕：左边上一页、右边下一页，到头了才切话（日漫模式左右方向对调）；中间叫出/隐藏工具栏
    fun tapAt(x: Float, width: Int) {
        if (width <= 0) { chrome = !chrome; return }
        val f = x / width
        if (isCurlMode) {
            val tapPrev = f < 0.30f
            val tapNext = f > 0.70f
            when {
                tapPrev -> when {
                    curlPage > 0 -> curlViewRef?.animateToPage(curlPage - 1)
                    index > 0 -> switchComicChapter(index - 1, fallbackLastPage = true)
                    else -> chrome = !chrome
                }
                tapNext -> when {
                    curlPage < images.size - 1 -> curlViewRef?.animateToPage(curlPage + 1)
                    index < activeChapters.size - 1 -> switchComicChapter(index + 1)
                    else -> chrome = !chrome
                }
                else -> chrome = !chrome
            }
        } else if (mode != "scroll") {
            val isManga = mode == "manga"
            val tapPrev = if (isManga) f > 0.70f else f < 0.30f
            val tapNext = if (isManga) f < 0.30f else f > 0.70f
            when {
                tapPrev -> when {
                    pagerState.currentPage > 0 ->
                        scope.launch {
                            if (einkMode) pagerState.scrollToPage(pagerState.currentPage - 1)
                            else pagerState.animateScrollToPage(pagerState.currentPage - 1)
                        }
                    index > 0 -> switchComicChapter(index - 1, fallbackLastPage = true)
                    else -> chrome = !chrome
                }
                tapNext -> when {
                    pagerState.currentPage < images.size - 1 ->
                        scope.launch {
                            if (einkMode) pagerState.scrollToPage(pagerState.currentPage + 1)
                            else pagerState.animateScrollToPage(pagerState.currentPage + 1)
                        }
                    index < activeChapters.size - 1 -> switchComicChapter(index + 1)
                    else -> chrome = !chrome
                }
                else -> chrome = !chrome
            }
        } else {
            // 上下滚动模式：单击屏幕只呼出/隐藏工具栏，避免滑动看漫画时误触左右边缘切话
            chrome = !chrome
        }
    }

    LaunchedEffect(index, attempt) {
        val ch = activeChapters.getOrNull(index) ?: return@LaunchedEffect
        loading = true
        error = ""
        images = emptyList() // 清空上一话图片，防止换章时老章节残影或末页闪现
        pageHeaders = emptyMap()
        zoomScale = 1f
        zoomOffset = androidx.compose.ui.geometry.Offset.Zero
        // 本地缓存优先：这一话存过就直接读文件，不碰网络
        val local = runCatching { ComicDownloader.localPages(activeComic, index) }.getOrDefault(emptyList())
        val online = Offline.isOnline(ctx)
        val completeLocal = local.isNotEmpty() && ComicDownloader.isChapterComplete(activeComic, index)
        if (local.isNotEmpty() && (completeLocal || !online)) {
            images = local.map { "file://" + it.absolutePath }
            fromCache = true
            loading = false
            return@LaunchedEffect
        }
        if (!online) {
            // 断网又没存过：别去撞网络，直接说清楚
            images = emptyList()
            error = "离线模式：这一话没缓存过，联网后再看"
            loading = false
            return@LaunchedEffect
        }
        fromCache = false
        runCatching { withContext(Dispatchers.IO) { ComicRepo.pages(activeComic, ch) } }
            .onSuccess {
                images = it.images
                val merged = defaultHeaders.toMutableMap()
                if (it.headers.isNotEmpty()) merged.putAll(it.headers)
                if (it.referer.isNotBlank()) merged["Referer"] = it.referer
                pageHeaders = merged
            }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                // 网络没拿到但本地有半话的图：先给用户看，别白屏
                if (local.isNotEmpty()) {
                    images = local.map { f -> "file://" + f.absolutePath }
                    fromCache = true
                } else if (attempt < 2) {
                    // 自动重试最多2次：移动端网络偶发抖动无感自愈，免去用户手动点击重试
                    kotlinx.coroutines.delay(400)
                    attempt++
                    return@LaunchedEffect
                } else {
                    val raw = it.message.orEmpty().trim()
                    error = if (raw.isBlank() || raw == "IllegalStateException" || raw.contains("java.lang.")) {
                        "这一话加载失败，请检查网络或切换漫画源"
                    } else {
                        raw
                    }
                }
            }
        loading = false
    }

    val comicBarView = androidx.compose.ui.platform.LocalView.current
    val comicBarCtx = androidx.compose.ui.platform.LocalContext.current
    val comicOuterBg = MaterialTheme.colorScheme.background
    val comicOuterSurface = MaterialTheme.colorScheme.surface
    val comicOuterLightStatus = remember(comicOuterBg) {
        ThemeColorGenerator.calculateLuminance(comicOuterBg) >= 0.5f
    }
    val comicReaderLightStatus = ThemeColorGenerator.calculateLuminance(comicOuterSurface) > 0.55f
    if (!comicBarView.isInEditMode) {
        DisposableEffect(comicReaderLightStatus, comicOuterLightStatus) {
            val window = (comicBarCtx as? android.app.Activity)?.window
            val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, comicBarView) }
            controller?.isAppearanceLightStatusBars = comicReaderLightStatus
            onDispose {
                controller?.isAppearanceLightStatusBars = comicOuterLightStatus
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            // 点击：左边上一页、右边下一页、中间开关工具栏
            .pointerInput(mode, images.size, activeChapters.size, zoomable) {
                val onDouble: ((androidx.compose.ui.geometry.Offset) -> Unit)? = if (zoomable) {
                    { _: androidx.compose.ui.geometry.Offset ->
                        if (zoomScale > 1f) {
                            zoomScale = 1f
                            zoomOffset = androidx.compose.ui.geometry.Offset.Zero
                        } else {
                            zoomScale = 2.2f
                        }
                    }
                } else null
                detectTapGestures(
                    onTap = { o -> tapAt(o.x, size.width) },
                    onDoubleTap = onDouble,
                )
            }
            // 缩放：两指缩放整层；没放大时单指全部放行，翻页器/列表照常滑
            .pointerInput(zoomable) {
                if (!zoomable) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var twoFinger = false
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        if (event.changes.size >= 2) twoFinger = true
                        if (twoFinger) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            zoomScale = (zoomScale * zoom).coerceIn(1f, 4f)
                            if (zoomScale <= 1.001f) {
                                zoomScale = 1f
                                zoomOffset = androidx.compose.ui.geometry.Offset.Zero
                            } else {
                                zoomOffset = clampPan(zoomOffset + pan, zoomScale, size)
                            }
                            event.changes.forEach { if (it.pressed) it.consume() }
                        } else if (zoomScale > 1f) {
                            // 放大后单指拖动 = 在页面里挪着看
                            val dragged = event.changes.firstOrNull { it.pressed }
                            if (dragged != null) {
                                zoomOffset = clampPan(
                                    zoomOffset + (dragged.position - dragged.previousPosition),
                                    zoomScale,
                                    size,
                                )
                                dragged.consume()
                            }
                        }
                    }
                }
            }
    ) {
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SlimLoadingIndicator(
                    message = chapter?.name.orEmpty().ifBlank { "正在加载画页…" },
                )
            }

            error.isNotBlank() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { attempt++ }) { Text("重试") }
                        if (activeComic.sourceId !in listOf("jm", "local")) {
                            Button(onClick = {
                                showSourceSwitcher = true
                                searchingAltSources = true
                                altSourceError = ""
                                altComics = emptyList()
                                scope.launch {
                                    val hits = withContext(Dispatchers.IO) {
                                        val otherIds = ComicRepo.sources.map { it.id }.filter { it != activeComic.sourceId }
                                        ComicRepo.searchAll(activeComic.name, otherIds)
                                    }
                                    val matched = hits.filter { it.ok }.flatMap { it.list }
                                        .filter {
                                            com.storm.shijuan.data.source.novel.NovelAliasHelper.matchScore(
                                                it.name,
                                                it.author,
                                                activeComic.name,
                                            ) >= 1.5
                                        }
                                    altComics = matched
                                    if (matched.isEmpty()) {
                                        altSourceError = "其他漫画源暂未搜到「${activeComic.name}」"
                                    }
                                    searchingAltSources = false
                                }
                            }) { Text("切换其他漫画源") }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { switchComicChapter(index + 1) }) { Text("下一话") }
                }
            }

            isCurlMode && images.isNotEmpty() -> {
                val curlBgColor = MaterialTheme.colorScheme.surface.toArgb()
                val curlTextColor = MaterialTheme.colorScheme.onSurface.toArgb()
                val comicCurlLoader = remember(ctx, activeComic.url, index) {
                    CurlBitmapLoader(ctx, scope, maxEntries = 14)
                }
                val hasNext = index < activeChapters.lastIndex
                val hasPrev = index > 0
                val switchPrev = rememberUpdatedState { switchComicChapter(index - 1, fallbackLastPage = true) }
                val switchNext = rememberUpdatedState { switchComicChapter(index + 1) }
                val toggleChrome = rememberUpdatedState { chrome = !chrome }
                val toggleZoom = rememberUpdatedState {
                    if (zoomable) {
                        if (zoomScale > 1f) {
                            zoomScale = 1f
                            zoomOffset = androidx.compose.ui.geometry.Offset.Zero
                        } else {
                            zoomScale = 2.2f
                        }
                    }
                }
                val initPage = remember(images, index, mode, einkMode) {
                    if (targetPage < 0) images.size - 1 else targetPage.coerceIn(0, (images.size - 1).coerceAtLeast(0))
                }
                key(activeComic.url, index, images) {
                    val curlView = remember(ctx) { BookCurlView(ctx) }
                    DisposableEffect(curlView) {
                        curlViewRef = curlView
                        onDispose {
                            if (curlViewRef === curlView) curlViewRef = null
                        }
                    }
                    val provideBitmap: (Int, Int, Int) -> android.graphics.Bitmap? = { pageIdx, w, h ->
                        val imgUrl = images.getOrNull(pageIdx)
                        if (imgUrl == null) {
                            val bmp = android.graphics.Bitmap.createBitmap(
                                w.coerceAtLeast(1),
                                h.coerceAtLeast(1),
                                android.graphics.Bitmap.Config.ARGB_8888,
                            )
                            val canvas = android.graphics.Canvas(bmp)
                            canvas.drawColor(curlBgColor)
                            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                                color = curlTextColor
                                alpha = 150
                                textSize = (w * 0.042f).coerceIn(32f, 48f)
                                textAlign = android.graphics.Paint.Align.CENTER
                            }
                            canvas.drawText("下一话", w * 0.5f, h * 0.5f, p)
                            bmp
                        } else {
                            val onImgReady = {
                                curlView.invalidatePageCache()
                                curlView.invalidate()
                            }
                            // 预加载相邻页漫画图片，仿真翻书顺滑不卡顿
                            listOf(pageIdx + 1, pageIdx + 2, pageIdx - 1).forEach { adjIdx ->
                                images.getOrNull(adjIdx)?.let { adjUrl ->
                                    comicCurlLoader.request(adjUrl, w, h, activeHeaders, onImgReady)
                                }
                            }
                            renderImagePageToBitmap(
                                url = imgUrl,
                                headers = activeHeaders,
                                width = w,
                                height = h,
                                bgColorInt = curlBgColor,
                                textColorInt = curlTextColor,
                                paddingX = 0f,
                                paddingY = 0f,
                                cornerRadiusPx = 0f,
                                placeholderText = "第 ${pageIdx + 1} 页 加载中…",
                                failedText = "第 ${pageIdx + 1} 页 加载失败（点中间重试）",
                                imageLoader = comicCurlLoader,
                                onImageReady = onImgReady,
                            )
                        }
                    }
                    AndroidView(
                        factory = {
                            curlView.apply {
                                totalPages = images.size
                                hasNextChapterPlaceholder = hasNext
                                curlEnabled = (zoomScale <= 1.01f)
                                bgColorInt = curlBgColor
                                this.onPageSettled = { p -> curlPage = p.coerceIn(0, images.lastIndex) }
                                this.onNextChapterRequested = { switchNext.value.invoke() }
                                this.onPrevChapterRequested = if (hasPrev) ({ switchPrev.value.invoke() }) else null
                                this.onCenterTap = { toggleChrome.value.invoke() }
                                this.onDoubleTap = if (zoomable) ({ toggleZoom.value.invoke() }) else null
                                this.onMiddleTap = { pageIdx, normY ->
                                    val url = images.getOrNull(pageIdx)
                                    val vw = width.coerceAtLeast(1)
                                    val vh = height.coerceAtLeast(1)
                                    if (url != null && normY in 0.20f..0.80f && comicCurlLoader.isFailed(url, vw, vh)) {
                                        comicCurlLoader.retry(url, vw, vh, activeHeaders) {
                                            invalidatePageCache()
                                            invalidate()
                                        }
                                        true
                                    } else {
                                        false
                                    }
                                }
                                pageBitmapProvider = provideBitmap
                                jumpToPage(initPage)
                            }
                        },
                        update = { v ->
                            v.totalPages = images.size
                            v.hasNextChapterPlaceholder = hasNext
                            v.curlEnabled = (zoomScale <= 1.01f)
                            v.bgColorInt = curlBgColor
                            v.onPageSettled = { p -> curlPage = p.coerceIn(0, images.lastIndex) }
                            v.onNextChapterRequested = { switchNext.value.invoke() }
                            v.onPrevChapterRequested = if (hasPrev) ({ switchPrev.value.invoke() }) else null
                            v.onCenterTap = { toggleChrome.value.invoke() }
                            v.onDoubleTap = if (zoomable) ({ toggleZoom.value.invoke() }) else null
                            v.onMiddleTap = { pageIdx, normY ->
                                val url = images.getOrNull(pageIdx)
                                val vw = v.width.coerceAtLeast(1)
                                val vh = v.height.coerceAtLeast(1)
                                if (url != null && normY in 0.20f..0.80f && comicCurlLoader.isFailed(url, vw, vh)) {
                                    comicCurlLoader.retry(url, vw, vh, activeHeaders) {
                                        v.invalidatePageCache()
                                        v.invalidate()
                                    }
                                    true
                                } else {
                                    false
                                }
                            }
                            v.pageBitmapProvider = provideBitmap
                        },
                        modifier = Modifier.fillMaxSize().canvasZoom(zoomScale, zoomOffset),
                    )
                }
            }

            mode != "scroll" -> {
                // 左右/日漫/仿真翻页：一屏一页，划屏翻页。缩放作用在整页上（PDF 阅读器那种）
                val animMode = when (mode) {
                    "manga" -> PAGE_MODE_MANGA
                    "curl" -> PAGE_MODE_CURL
                    else -> PAGE_MODE_SLIDE
                }
                androidx.compose.foundation.pager.HorizontalPager(
                    state = pagerState,
                    reverseLayout = (mode == "manga"),
                    modifier = Modifier.fillMaxSize().canvasZoom(zoomScale, zoomOffset),
                    beyondViewportPageCount = 1,
                ) { page ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (einkMode) Modifier
                                else Modifier.pageTurnEffect(
                                    pagerState = pagerState,
                                    page = page,
                                    pageMode = animMode,
                                    bgColor = Color.Black,
                                )
                            )
                    ) {
                        ComicPage(
                            src = images.getOrNull(page).orEmpty(),
                            headers = activeHeaders,
                        )
                    }
                }
            }

            else -> LazyColumn(
                state = listState,
                // 整列一起缩放、一起平移，页面之间不留缝，像看 PDF
                modifier = Modifier.fillMaxSize().canvasZoom(zoomScale, zoomOffset),
            ) {
                items(images.size) { i ->
                    ComicPage(
                        src = images[i],
                        headers = activeHeaders,
                        fillWidth = true,
                    )
                }
                items(1) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 96.dp)) {
                        TextButton(
                            onClick = { switchComicChapter(index + 1) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (index < activeChapters.size - 1) "下一话" else "已经是最后一话") }
                    }
                }
            }
        }

        // 沉浸式阅读底部常驻进度指示（页码与细进度条，无控制条时也一眼可知阅读进度；唤出控制条时隐藏，避免与底栏滑块叠影）
        if (!chrome && images.isNotEmpty() && !loading) {
            val curPage = currentComicPage()
            val progress = ((curPage + 1).toFloat() / images.size.toFloat()).coerceIn(0f, 1f)
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 14.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "${(curPage + 1).coerceAtMost(images.size)} / ${images.size}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(2.dp))
                    AdaptiveLinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .width(68.dp)
                            .height(3.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.35f),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = chrome,
            enter = if (einkMode) androidx.compose.animation.EnterTransition.None else fadeIn(),
            exit = if (einkMode) androidx.compose.animation.ExitTransition.None else fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            activeComic.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            buildString {
                                append(chapter?.name.orEmpty())
                                append("  ")
                                append(index + 1)
                                append("/")
                                append(activeChapters.size)
                                if (fromCache) append(" 本地")
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = chrome,
            enter = if (einkMode) androidx.compose.animation.EnterTransition.None else fadeIn(),
            exit = if (einkMode) androidx.compose.animation.ExitTransition.None else fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    // 页面进度条与页码指示
                    if (images.isNotEmpty()) {
                        val curPage = currentComicPage()
                        var sliderPos by remember(curPage) { mutableFloatStateOf(curPage.toFloat()) }
                        val displayPage = (sliderPos.roundToInt() + 1).coerceIn(1, images.size)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "$displayPage / ${images.size}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(64.dp),
                            )
                            AdaptiveSlider(
                                value = sliderPos,
                                onValueChange = { sliderPos = it },
                                vibrateOnSteps = true,
                                onValueChangeFinished = {
                                    val target = sliderPos.roundToInt().coerceIn(0, images.size - 1)
                                    targetPage = target
                                    scope.launch {
                                        when {
                                            isCurlMode -> {
                                                curlPage = target
                                                curlViewRef?.jumpToPage(target)
                                            }
                                            mode != "scroll" -> pagerState.scrollToPage(target)
                                            else -> listState.scrollToItem(target)
                                        }
                                    }
                                },
                                valueRange = 0f..(images.size - 1).coerceAtLeast(0).toFloat(),
                                steps = (images.size - 2).coerceAtLeast(0),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { switchComicChapter(index - 1) },
                            enabled = index > 0,
                            modifier = Modifier.weight(1f),
                        ) { Text("上一话") }
                        OutlinedButton(
                            onClick = { showSettings = true },
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("设置", fontSize = 12.sp) }
                        Button(
                            onClick = { switchComicChapter(index + 1) },
                            enabled = index < activeChapters.size - 1,
                            modifier = Modifier.weight(1f),
                        ) { Text("下一话") }
                    }
                }
            }
        }
    }

    if (showSettings) {
        AdaptiveDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("阅读设置", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column {
                    Text("翻页方式", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    PageTurnModeGrid(
                        items = listOf(
                            "scroll" to "上下滚动",
                            "page" to "左右翻页",
                            "manga" to "日漫翻书",
                            "curl" to "仿真翻书",
                        ),
                        selectedItem = mode,
                        onSelect = { newMode ->
                            if (mode != newMode) {
                                val cur = currentComicPage()
                                if (images.isNotEmpty()) {
                                    targetPage = cur.coerceIn(0, images.size - 1)
                                }
                                mode = newMode
                                store.setComicMode(newMode)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("允许放大缩小", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "双指缩放，双击放大 / 复位",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        AdaptiveSwitch(
                            checked = zoomable,
                            onCheckedChange = { zoomable = it; store.setComicZoom(it) },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettings = false }) { Text("完成") }
            },
        )
    }

    if (showSourceSwitcher) {
        AdaptiveDialog(
            onDismissRequest = { showSourceSwitcher = false },
            title = { Text("切换漫画源", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    if (searchingAltSources) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("正在搜索其他免费漫画源…", fontSize = 13.sp)
                        }
                    } else if (altSourceError.isNotBlank()) {
                        Text(altSourceError, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(altComics, key = { it.sourceId + "|" + it.url }) { cand ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        showSourceSwitcher = false
                                        loading = true
                                        error = ""
                                        val curChapterName = chapter?.name.orEmpty()
                                        val curIdx = index
                                        scope.launch {
                                            val newChs = withContext(Dispatchers.IO) {
                                                runCatching { ComicRepo.chapters(cand) }.getOrDefault(emptyList())
                                            }
                                            if (newChs.isEmpty()) {
                                                error = "目标源「${cand.sourceName}」目录加载失败"
                                                loading = false
                                            } else {
                                                val mappedIdx = com.storm.shijuan.data.source.novel.NovelAliasHelper.matchChapterIndex(
                                                    curChapterName,
                                                    curIdx,
                                                    newChs.map { com.storm.shijuan.data.model.Chapter(it.name, it.url, it.index) },
                                                ).coerceIn(0, newChs.lastIndex)
                                                activeComic = cand
                                                activeChapters = newChs
                                                targetPage = 0
                                                index = mappedIdx
                                                attempt++
                                            }
                                        }
                                    },
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(cand.sourceName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                                        Text(
                                            listOfNotNull(cand.name, cand.latest.ifBlank { null }).joinToString("  "),
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSourceSwitcher = false }) { Text("关闭") }
            },
        )
    }
}

/** 一页漫画。缩放和翻页手势统一在阅读器外层处理，这里只管把图画好 */
@Composable
private fun ComicPage(
    src: String,
    headers: Map<String, String>,
    fillWidth: Boolean = false,
) {
    val ctx = LocalContext.current
    val einkMode = LocalEinkMode.current
    val grayscaleFilter = remember(einkMode) {
        if (einkMode) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null
    }
    var retryKey by remember(src) { mutableIntStateOf(0) }
    key(src, retryKey) { SubcomposeAsyncImage(
        model = remember(ctx, src, headers, retryKey) {
            ComicImages.pageRequest(ctx, src, headers).apply {
                if (retryKey > 0) diskCachePolicy(coil.request.CachePolicy.WRITE_ONLY)
            }.build()
        },
        contentDescription = null,
        contentScale = if (fillWidth) ContentScale.FillWidth else ContentScale.Fit,
        colorFilter = grayscaleFilter,
        modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
        loading = {
            Box(
                modifier = if (fillWidth) Modifier.fillMaxWidth().height(260.dp) else Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(36.dp),
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        error = {
            Box(
                modifier = if (fillWidth) Modifier.fillMaxWidth().height(200.dp) else Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable { retryKey++ }.padding(12.dp),
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = "重试",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(32.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("加载失败，点击重试", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        },
    ) }
}

/** 整层缩放 + 平移，作用在翻页器 / 滚动列表上，跟 PDF 阅读器一样 */
private fun Modifier.canvasZoom(
    scale: Float,
    offset: androidx.compose.ui.geometry.Offset,
): Modifier = this.graphicsLayer {
    scaleX = scale
    scaleY = scale
    translationX = offset.x
    translationY = offset.y
}

/** 放大后拖动时别把图拖出屏幕外 */
private fun clampPan(
    o: androidx.compose.ui.geometry.Offset,
    scale: Float,
    size: androidx.compose.ui.unit.IntSize,
): androidx.compose.ui.geometry.Offset {
    val maxX = size.width * (scale - 1f) / 2f
    val maxY = size.height * (scale - 1f) / 2f
    return androidx.compose.ui.geometry.Offset(
        o.x.coerceIn(-maxX, maxX),
        o.y.coerceIn(-maxY, maxY),
    )
}
