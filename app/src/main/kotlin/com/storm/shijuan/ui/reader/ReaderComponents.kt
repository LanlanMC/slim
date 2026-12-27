package com.storm.shijuan.ui.reader

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.system.Os
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.storm.shijuan.data.model.ReaderPrefs
import com.storm.shijuan.data.notes.BookNoteEntry
import com.storm.shijuan.data.notes.NoteHighlightColor
import com.storm.shijuan.data.storage.ReaderFontManager
import com.storm.shijuan.data.storage.ReadingStatsStore
import com.storm.shijuan.ui.theme.LocalEinkMode
import com.storm.shijuan.ui.theme.ReaderTheme
import com.storm.shijuan.ui.theme.ThemeColorGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 生命周期感知的前台阅读计时器：
 * - 仅在页面处于 RESUMED 前台时累计阅读时长，每 15 秒落盘一次
 * - 退到后台或离开阅读器时立刻结算残余秒数并刷新桌面小组件
 */
@Composable
internal fun ReadingSessionTimeTracker(
    bookId: String = "",
    bookTitle: String = "",
    isComic: Boolean = false,
) {
    val ctx = LocalContext.current.applicationContext
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val curBookId by rememberUpdatedState(bookId)
    val curBookTitle by rememberUpdatedState(bookTitle)
    val curIsComic by rememberUpdatedState(isComic)
    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
    }
    var segmentStartMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    fun flushElapsed(forceWidgetRefresh: Boolean) {
        val now = System.currentTimeMillis()
        val elapsedSec = ((now - segmentStartMs) / 1000L).coerceIn(0L, 600L)
        segmentStartMs = now
        if (elapsedSec > 0L) {
            ReadingStatsStore.recordReadingSeconds(
                context = ctx,
                deltaSeconds = elapsedSec,
                bookId = curBookId,
                bookTitle = curBookTitle,
                isComic = curIsComic,
                forceWidgetRefresh = forceWidgetRefresh,
            )
        } else if (forceWidgetRefresh) {
            ReadingStatsStore.notifyWidgetsNow(ctx)
        }
    }

    DisposableEffect(lifecycleOwner) {
        ReadingStatsStore.isReaderForeground.set(isResumed)
        segmentStartMs = System.currentTimeMillis()
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    segmentStartMs = System.currentTimeMillis()
                    ReadingStatsStore.isReaderForeground.set(true)
                }
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                    if (isResumed) flushElapsed(forceWidgetRefresh = true)
                    isResumed = false
                    ReadingStatsStore.isReaderForeground.set(false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (isResumed) flushElapsed(forceWidgetRefresh = true)
            ReadingStatsStore.isReaderForeground.set(false)
        }
    }

    LaunchedEffect(isResumed) {
        if (!isResumed) return@LaunchedEffect
        while (true) {
            delay(15_000L)
            withContext(Dispatchers.IO) {
                flushElapsed(forceWidgetRefresh = false)
            }
        }
    }
}


internal fun importReaderBackground(context: Context, uri: Uri, destination: File) {
    val staged = File.createTempFile("reader-background-", ".tmp", destination.parentFile)
    try {
        val input = context.contentResolver.openInputStream(uri) ?: error("无法读取背景图片")
        input.use { source ->
            staged.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val read = source.read(buffer)
                    if (read == -1) break
                    total += read
                    require(total <= 25L * 1024 * 1024)
                    output.write(buffer, 0, read)
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(staged.path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        // 暂存与目标在同一目录，校验通过后才原子替换上一张背景。
        Os.rename(staged.path, destination.path)
    } finally {
        staged.delete()
    }
}

@Composable
internal fun ChapterTitle(title: String, volume: String = "", prefs: ReaderPrefs, theme: ReaderTheme) {
    if (title.isBlank()) return
    val ctx = LocalContext.current
    val readerFontFamily = remember(prefs.fontId) {
        ReaderFontManager.resolveComposeFontFamily(ctx, prefs.fontId)
    }
    Column(Modifier.padding(top = 8.dp, bottom = 14.dp)) {
        if (volume.isNotBlank()) {
            Text(
                volume,
                color = theme.text.copy(alpha = 0.55f),
                fontSize = (prefs.fontSize * 0.72f).sp,
                fontFamily = readerFontFamily,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Text(
            title,
            color = theme.text,
            fontSize = (prefs.fontSize + 3).sp,
            fontFamily = readerFontFamily,
            fontWeight = FontWeight.SemiBold,
            lineHeight = (prefs.fontSize * prefs.lineHeight).sp,
        )
    }
}

internal data class ReaderNoteEditorTarget(
    val quote: String,
    val existingNote: BookNoteEntry?,
    val paraOffset: Int,
    val charOffset: Int,
    val initialColor: NoteHighlightColor,
)

@Composable
internal fun BodyText(
    text: String,
    prefs: ReaderPrefs,
    theme: ReaderTheme,
    highlights: List<String> = emptyList(),
    chapterNotes: List<BookNoteEntry> = emptyList(),
    activeSelection: ActiveReaderSelection? = null,
    onImageClick: (String) -> Unit = {},
    onTap: (x: Float, width: Int) -> Unit = { _, _ -> },
    onNoteTap: (BookNoteEntry) -> Unit = {},
    onParagraphLongPress: (paraIdx: Int, paraText: String, charOffset: Int, anchorYFraction: Float) -> Unit = { _, _, _, _ -> },
) {
    val ctx = LocalContext.current
    val isEink = LocalEinkMode.current
    val readerFontFamily = remember(prefs.fontId) {
        ReaderFontManager.resolveComposeFontFamily(ctx, prefs.fontId)
    }
    val paragraphs = remember(text) {
        text.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }
    val imgRegex = remember { Regex("^<!--image-->([\\s\\S]*?)<!--image-->$") }
    val isDarkPaper = remember(theme.bg) { ThemeColorGenerator.calculateLuminance(theme.bg) < 0.45f }
    val highlightBg = if (isDarkPaper) Color(0x4CD4A84F) else Color(0x44E8A838)
    val selectionBg = if (isDarkPaper) Color(0x667C9BFF) else Color(0x554F6EF7)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val cfg = LocalConfiguration.current
    val screenWidthPx = with(density) { cfg.screenWidthDp.dp.toPx() }.coerceAtLeast(1f)
    val screenHeightPx = with(density) { cfg.screenHeightDp.dp.toPx() }.coerceAtLeast(1f)
    val tapState = rememberUpdatedState(onTap)
    val noteTapState = rememberUpdatedState(onNoteTap)
    val chapterNotesState = rememberUpdatedState(chapterNotes)
    val activeSelectionState = rememberUpdatedState(activeSelection)
    val longPressState = rememberUpdatedState(onParagraphLongPress)

    Column {
        paragraphs.forEachIndexed { paraIdx, p ->
            val match = imgRegex.find(p)
            if (match != null) {
                val imgUrl = match.groupValues[1].trim()
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(containerColor = theme.bar.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onImageClick(imgUrl) }
                    ) {
                        val ref = when {
                            imgUrl.contains("wenku8", ignoreCase = true) || imgUrl.contains("777743", ignoreCase = true) -> "https://www.wenku8.cc/"
                            imgUrl.contains("sfacg", ignoreCase = true) -> "https://m.sfacg.com/"
                            imgUrl.contains("esjzone", ignoreCase = true) -> "https://www.esjzone.cc/"
                            imgUrl.contains("faloo", ignoreCase = true) -> "https://wap.faloo.com/"
                            else -> ""
                        }
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(imgUrl)
                                .addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36")
                                .apply {
                                    if (ref.isNotBlank()) addHeader("Referer", ref)
                                }
                                .crossfade(true)
                                .build(),
                            contentDescription = "插图",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 100.dp, max = 560.dp)
                        )
                    }
                }
            } else {
                val displayText = if (prefs.indent) "　　$p" else p
                val selRange = if (activeSelection != null && activeSelection.paragraphIndex == paraIdx) {
                    activeSelection.range
                } else {
                    null
                }
                val annotated = remember(displayText, highlights, chapterNotes, selRange, highlightBg, selectionBg, isDarkPaper, isEink) {
                    if (chapterNotes.isNotEmpty()) {
                        ReaderTextSelection.buildAnnotatedForNotes(
                            text = displayText,
                            notes = chapterNotes,
                            activeSelection = selRange,
                            isDarkPaper = isDarkPaper,
                            isEink = isEink,
                            selectionBg = selectionBg,
                        )
                    } else {
                        ReaderTextSelection.buildAnnotated(
                            text = displayText,
                            highlights = highlights,
                            activeSelection = selRange,
                            highlightBg = highlightBg,
                            selectionBg = selectionBg,
                        )
                    }
                }
                val layoutResultRef = remember(paraIdx) { mutableStateOf<TextLayoutResult?>(null) }
                val leftInWindowPx = remember(paraIdx) { mutableFloatStateOf(0f) }
                val topInWindowPx = remember(paraIdx) { mutableFloatStateOf(0f) }
                Text(
                    text = annotated,
                    color = theme.text,
                    fontSize = prefs.fontSize.sp,
                    fontFamily = readerFontFamily,
                    lineHeight = (prefs.fontSize * prefs.lineHeight).sp,
                    onTextLayout = { layoutResultRef.value = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = (prefs.fontSize * 0.45f).dp)
                        .drawBehind {
                            val layout = layoutResultRef.value
                            if (layout != null && chapterNotes.isNotEmpty()) {
                                ReaderTextSelection.drawAnnotatedNoteMarksOnDrawScope(
                                    drawScope = this,
                                    layout = layout,
                                    text = displayText,
                                    notes = chapterNotes,
                                    isEink = isEink,
                                )
                            }
                        }
                        .onGloballyPositioned { coords ->
                            val pos = coords.positionInWindow()
                            leftInWindowPx.floatValue = pos.x
                            topInWindowPx.floatValue = pos.y
                        }
                        .pointerInput(displayText, paraIdx) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val notes = chapterNotesState.value
                                    val hitNote = if (notes.isNotEmpty() && activeSelectionState.value == null) {
                                        val charIdx = layoutResultRef.value?.getOffsetForPosition(offset)
                                            ?.coerceIn(0, (displayText.length - 1).coerceAtLeast(0))
                                        if (charIdx != null) {
                                            ReaderTextSelection.findNoteAtCharOffset(displayText, notes, charIdx)
                                        } else null
                                    } else null
                                    if (hitNote != null) {
                                        noteTapState.value(hitNote)
                                    } else {
                                        tapState.value(leftInWindowPx.floatValue + offset.x, screenWidthPx.toInt())
                                    }
                                },
                                onLongPress = { offset ->
                                    val charIdx = layoutResultRef.value?.getOffsetForPosition(offset)
                                        ?.coerceIn(0, (displayText.length - 1).coerceAtLeast(0)) ?: 0
                                    val yFrac = ((topInWindowPx.floatValue + offset.y) / screenHeightPx).coerceIn(0f, 1f)
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    longPressState.value(paraIdx, displayText, charIdx, yFrac)
                                },
                            )
                        },
                )
            }
        }
    }
}

@Composable
internal fun ImageViewerDialog(
    imageUrl: String,
    onDismiss: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, offsetChange, _ ->
        scale = (scale * zoomChange).coerceIn(0.8f, 5f)
        offset += offsetChange
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.94f))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            scale = if (scale > 1.2f) 1f else 2.5f
                            offset = Offset.Zero
                        },
                        onTap = { onDismiss() }
                    )
                }
        ) {
            val ref = when {
                imageUrl.contains("wenku8", ignoreCase = true) || imageUrl.contains("777743", ignoreCase = true) -> "https://www.wenku8.cc/"
                imageUrl.contains("sfacg", ignoreCase = true) -> "https://m.sfacg.com/"
                imageUrl.contains("esjzone", ignoreCase = true) -> "https://www.esjzone.cc/"
                imageUrl.contains("faloo", ignoreCase = true) -> "https://wap.faloo.com/"
                else -> ""
            }
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(imageUrl)
                    .addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36")
                    .apply {
                        if (ref.isNotBlank()) addHeader("Referer", ref)
                    }
                    .crossfade(true)
                    .build(),
                contentDescription = "全屏插图",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    )
                    .transformable(state = transformState)
            )

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp)
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "关闭",
                    tint = androidx.compose.ui.graphics.Color.White,
                )
            }
        }
    }
}

@Composable
internal fun FootNav(index: Int, total: Int, theme: ReaderTheme, onPrev: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (index >= total - 1) "—— 全书完 ——" else "—— 第 ${index + 1} / $total 章 ——",
            color = theme.text.copy(alpha = 0.45f),
            fontSize = 11.sp,
        )
    }
}

@Composable
internal fun BarAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    theme: ReaderTheme,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Icon(
            icon, label,
            tint = theme.text.copy(alpha = if (enabled) 0.9f else 0.3f),
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 10.sp, color = theme.text.copy(alpha = if (enabled) 0.7f else 0.3f))
    }
}

@Composable
internal fun MorphPlayPauseIcon(
    isPlaying: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val p by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "playPauseMorph",
    )
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        // 左半部分：从播放三角左半侧平滑形变为暂停左竖杠
        val leftPath = Path().apply {
            moveTo(w * lerp(0.26f, 0.23f, p), h * lerp(0.16f, 0.18f, p))
            lineTo(w * lerp(0.55f, 0.42f, p), h * lerp(0.33f, 0.18f, p))
            lineTo(w * lerp(0.55f, 0.42f, p), h * lerp(0.67f, 0.82f, p))
            lineTo(w * lerp(0.26f, 0.23f, p), h * lerp(0.84f, 0.82f, p))
            close()
        }
        // 右半部分：从播放三角右半尖端平滑形变为暂停右竖杠
        val rightPath = Path().apply {
            moveTo(w * lerp(0.53f, 0.58f, p), h * lerp(0.32f, 0.18f, p))
            lineTo(w * lerp(0.84f, 0.77f, p), h * lerp(0.50f, 0.18f, p))
            lineTo(w * lerp(0.84f, 0.77f, p), h * lerp(0.50f, 0.82f, p))
            lineTo(w * lerp(0.53f, 0.58f, p), h * lerp(0.68f, 0.82f, p))
            close()
        }
        drawPath(leftPath, color = tint)
        drawPath(rightPath, color = tint)
    }
}

@Composable
internal fun statusBarHeight(): androidx.compose.ui.unit.Dp {
    val cfg = LocalConfiguration.current
    return WindowInsets.statusBars.getTop(LocalDensity.current).dp
}
