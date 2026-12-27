package com.storm.shijuan.ui.reader

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storm.shijuan.data.model.Book
import com.storm.shijuan.data.storage.Store
import com.storm.shijuan.data.tts.MobeiModelManager
import com.storm.shijuan.data.tts.TtsPlayer
import com.storm.shijuan.ui.components.BookCover
import com.storm.shijuan.ui.theme.ReaderTheme
import kotlinx.coroutines.FlowPreview

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)

@Composable
internal fun ReaderTtsPlayerOverlay(
    store: Store,
    currentBook: Book,
    chapterTitle: String,
    theme: ReaderTheme,
    einkMode: Boolean,
    showBar: Boolean,
    ttsSheetMode: Int,
    onTtsSheetModeChange: (Int) -> Unit,
    onStopTts: () -> Unit,
) {
    val ttsProgress = if (TtsPlayer.totalCount > 1) {
        (TtsPlayer.currentIndex.toFloat() / (TtsPlayer.totalCount - 1)).coerceIn(0f, 1f)
    } else if (TtsPlayer.totalCount == 1) 1f else 0f
    val animTtsProgress by animateFloatAsState(
        targetValue = ttsProgress,
        animationSpec = tween(durationMillis = 280),
        label = "ttsProgress",
    )

    if (TtsPlayer.isActive && ttsSheetMode == 0 && !showBar) {
        Box(
            Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = theme.bar,
                tonalElevation = if (einkMode) 0.dp else 4.dp,
                shadowElevation = if (einkMode) 0.dp else 8.dp,
                border = if (einkMode) BorderStroke(1.dp, theme.text) else null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    // 顶部：左上 ^ 展开、中间不可拖动进度条（或加载/报错提示）、右上 X 关闭
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { onTtsSheetModeChange(1) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Rounded.KeyboardArrowUp, "展开播放器", tint = theme.text)
                        }
                        Spacer(Modifier.width(6.dp))
                        if (TtsPlayer.isLoading || TtsPlayer.errorMsg.isNotBlank()) {
                            Text(
                                text = if (TtsPlayer.isLoading) "正在准备语音…" else TtsPlayer.errorMsg,
                                color = if (TtsPlayer.errorMsg.isNotBlank()) MaterialTheme.colorScheme.error else theme.text.copy(alpha = 0.75f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            // 仅展示进度的不可拖动进度条（带圆点）
                            BoxWithConstraints(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(16.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                val trackColor = theme.text.copy(alpha = 0.16f)
                                val fillColor = if (einkMode) theme.text else MaterialTheme.colorScheme.primary
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(CircleShape)
                                        .background(trackColor),
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth(animTtsProgress)
                                        .height(3.dp)
                                        .clip(CircleShape)
                                        .background(fillColor),
                                )
                                val thumbOffset = ((maxWidth - 9.dp) * animTtsProgress).coerceAtLeast(0.dp)
                                Box(
                                    Modifier
                                        .offset(x = thumbOffset)
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(fillColor),
                                )
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        IconButton(
                            onClick = { onStopTts() },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Rounded.Close, "关闭听书", tint = theme.text.copy(alpha = 0.75f), modifier = Modifier.size(18.dp))
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    // 底部（全无边框）：倍速 | 上一句 播放暂停 下一句 | 定时
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { TtsPlayer.cycleSpeed(store) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "${TtsPlayer.speed}x",
                                color = theme.text.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            IconButton(onClick = { TtsPlayer.prevSegment() }) {
                                Icon(Icons.Rounded.SkipPrevious, "上一句", tint = theme.text)
                            }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { TtsPlayer.togglePause() },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                MorphPlayPauseIcon(
                                    isPlaying = TtsPlayer.isPlaying,
                                    tint = theme.text,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            IconButton(onClick = { TtsPlayer.nextSegment() }) {
                                Icon(Icons.Rounded.SkipNext, "下一句", tint = theme.text)
                            }
                        }

                        TextButton(
                            onClick = { TtsPlayer.cycleSleepTimer() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                if (TtsPlayer.sleepRemainingMin > 0) "${TtsPlayer.sleepRemainingMin}m" else "定时",
                                color = if (TtsPlayer.sleepRemainingMin > 0) MaterialTheme.colorScheme.primary
                                else theme.text.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }

    AnimatedVisibility(
        visible = TtsPlayer.isActive && ttsSheetMode > 0,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        val lyricsListState = rememberLazyListState()
        val activePlayScale by animateFloatAsState(
            targetValue = if (TtsPlayer.isPlaying) 1.0f else 0.92f,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = 260f),
            label = "coverBreathScale",
        )
        val activeCoverElevation by animateFloatAsState(
            targetValue = if (TtsPlayer.isPlaying) 14f else 4f,
            animationSpec = tween(260),
            label = "coverElevation",
        )

        LaunchedEffect(ttsSheetMode, TtsPlayer.currentIndex) {
            if (ttsSheetMode == 2 && TtsPlayer.segmentList.isNotEmpty()) {
                val target = TtsPlayer.currentIndex.coerceIn(0, TtsPlayer.segmentList.lastIndex)
                val vpHeight = lyricsListState.layoutInfo.viewportSize.height
                val offset = if (vpHeight > 0) -(vpHeight / 3) else -220
                runCatching { lyricsListState.animateScrollToItem(target, scrollOffset = offset) }
            }
        }

        Surface(
            color = theme.bg,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                // 顶部栏（仿网易云：左上 v 收起 | 居中书名与章节 | 右上 封面/歌词切换 & 定时，全无边框）
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { onTtsSheetModeChange(0) }) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            "收起播放器",
                            tint = theme.text.copy(alpha = 0.88f),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = currentBook.name,
                            color = theme.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = chapterTitle,
                            color = theme.text.copy(alpha = 0.52f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { onTtsSheetModeChange(if (ttsSheetMode == 1) 2 else 1) }) {
                        Icon(
                            imageVector = if (ttsSheetMode == 2) Icons.AutoMirrored.Rounded.MenuBook else Icons.AutoMirrored.Rounded.Notes,
                            contentDescription = if (ttsSheetMode == 2) "切换到封面" else "切换到歌词正文",
                            tint = theme.text.copy(alpha = 0.78f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                // 中间区域：形态② 封面页 <-> 形态③ 纯歌词（按句断句），平滑 AnimatedContent 切换
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = ttsSheetMode == 2,
                        transitionSpec = {
                            if (targetState) {
                                // 封面 -> 歌词：封面轻缩淡出，歌词轻柔上浮淡入
                                (fadeIn(tween(280, delayMillis = 50)) +
                                    slideInVertically(tween(300)) { it / 12 } +
                                    scaleIn(initialScale = 0.96f, animationSpec = tween(280)))
                                    .togetherWith(
                                        fadeOut(tween(220)) +
                                            slideOutVertically(tween(220)) { -it / 12 } +
                                            scaleOut(targetScale = 0.90f, animationSpec = tween(220))
                                    )
                            } else {
                                // 歌词 -> 封面：歌词淡出微降，封面弹簧放大浮现
                                (fadeIn(tween(280, delayMillis = 40)) +
                                    scaleIn(
                                        initialScale = 0.90f,
                                        animationSpec = spring(dampingRatio = 0.80f, stiffness = 320f),
                                    ))
                                    .togetherWith(
                                        fadeOut(tween(200)) +
                                            slideOutVertically(tween(200)) { it / 12 }
                                    )
                            }
                        },
                        label = "coverLyricsMorph",
                    ) { isLyrics ->
                        if (!isLyrics) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { onTtsSheetModeChange(2) }
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                Spacer(Modifier.height(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    shadowElevation = if (einkMode) 0.dp else activeCoverElevation.dp,
                                    border = if (einkMode) BorderStroke(1.dp, theme.text.copy(alpha = 0.25f)) else null,
                                    modifier = Modifier
                                        .width(216.dp)
                                        .aspectRatio(0.72f)
                                        .graphicsLayer {
                                            scaleX = activePlayScale
                                            scaleY = activePlayScale
                                        },
                                ) {
                                    BookCover(
                                        cover = currentBook.cover,
                                        name = currentBook.name,
                                        modifier = Modifier.fillMaxSize(),
                                        corner = 18.dp,
                                    )
                                }

                                // 仿网易云封面页左下角排版：当前朗读句 + 作者/来源提示
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp),
                                    horizontalAlignment = Alignment.Start,
                                ) {
                                    Text(
                                        text = when {
                                            TtsPlayer.isLoading -> "正在准备语音…"
                                            TtsPlayer.errorMsg.isNotBlank() -> TtsPlayer.errorMsg
                                            TtsPlayer.currentText.isNotBlank() -> TtsPlayer.currentText
                                            else -> "准备就绪"
                                        },
                                        color = if (TtsPlayer.errorMsg.isNotBlank()) MaterialTheme.colorScheme.error
                                        else theme.text,
                                        fontSize = 17.sp,
                                        lineHeight = 25.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = buildString {
                                            append(currentBook.author.ifBlank { currentBook.name })
                                            append("  轻触切至全文歌词")
                                        },
                                        color = theme.text.copy(alpha = 0.55f),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        } else {
                            val segs = TtsPlayer.segmentList
                            LazyColumn(
                                state = lyricsListState,
                                contentPadding = PaddingValues(vertical = 170.dp),
                                verticalArrangement = Arrangement.spacedBy(20.dp),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(
                                        if (!einkMode) {
                                            Modifier
                                                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                                .drawWithContent {
                                                    drawContent()
                                                    drawRect(
                                                        brush = Brush.verticalGradient(
                                                            0f to Color.Transparent,
                                                            0.13f to Color.Black,
                                                            0.87f to Color.Black,
                                                            1f to Color.Transparent,
                                                        ),
                                                        blendMode = BlendMode.DstIn,
                                                    )
                                                }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { onTtsSheetModeChange(1) },
                            ) {
                                itemsIndexed(segs) { idx, seg ->
                                    val isCurrent = idx == TtsPlayer.currentIndex
                                    val lineColor by animateColorAsState(
                                        targetValue = if (isCurrent) theme.text else theme.text.copy(alpha = 0.34f),
                                        animationSpec = tween(260),
                                        label = "lyricColor",
                                    )
                                    val lineScale by animateFloatAsState(
                                        targetValue = if (isCurrent) 1.05f else 0.96f,
                                        animationSpec = spring(dampingRatio = 0.8f, stiffness = 360f),
                                        label = "lyricScale",
                                    )
                                    Text(
                                        text = seg.text,
                                        color = lineColor,
                                        fontSize = 17.sp,
                                        lineHeight = 27.sp,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                scaleX = lineScale
                                                scaleY = lineScale
                                            }
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                            ) {
                                                if (isCurrent) {
                                                    onTtsSheetModeChange(1)
                                                } else {
                                                    TtsPlayer.seekTo(idx)
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // 固定在底部的通用进度条 + 全无边框控制栏（切换封面/歌词时底部纹丝不动）
                Column(Modifier.fillMaxWidth()) {
                    // 细进度条 + 左右句数/定时提示
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(2.5.dp)
                                .clip(CircleShape)
                                .background(theme.text.copy(alpha = 0.16f)),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth(animTtsProgress)
                                .height(2.5.dp)
                                .clip(CircleShape)
                                .background(theme.text.copy(alpha = 0.85f)),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (TtsPlayer.totalCount > 0) "${TtsPlayer.currentIndex + 1} / ${TtsPlayer.totalCount}" else "0 / 0",
                            color = theme.text.copy(alpha = 0.45f),
                            fontSize = 10.sp,
                        )
                        val readerCtx = androidx.compose.ui.platform.LocalContext.current
                        val activeVoiceLabel = TtsPlayer.activeVoiceLabel(readerCtx)
                        Text(
                            text = activeVoiceLabel,
                            color = theme.text.copy(alpha = 0.55f),
                            fontSize = 10.sp,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                when (TtsPlayer.engineMode) {
                                    "local_onnx" -> {
                                        val speakers = MobeiModelManager.availableLocalSpeakers(readerCtx)
                                        if (speakers.size > 1) {
                                            val curSid = if (TtsPlayer.localSpeakerSid >= 0) TtsPlayer.localSpeakerSid else speakers.first().sid
                                            val idx = speakers.indexOfFirst { it.sid == curSid }
                                            val next = speakers[(idx + 1) % speakers.size]
                                            TtsPlayer.setLocalSpeakerSid(next.sid, store)
                                        } else {
                                            TtsPlayer.setEngineMode("system", store)
                                        }
                                    }
                                    else -> {
                                        if (MobeiModelManager.isModelReady(readerCtx)) {
                                            TtsPlayer.setEngineMode("local_onnx", store)
                                        } else {
                                            Toast.makeText(readerCtx, "请先在「设置 - 转文字引擎」下载本地语音包", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                        )
                        Text(
                            text = when {
                                TtsPlayer.isBuffering -> "正在合成…"
                                TtsPlayer.sleepRemainingMin > 0 -> "定时 ${TtsPlayer.sleepRemainingMin} 分钟"
                                TtsPlayer.isPlaying -> "正在朗读"
                                else -> "已暂停"
                            },
                            color = theme.text.copy(alpha = 0.45f),
                            fontSize = 10.sp,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { TtsPlayer.cycleSleepTimer() },
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    // 全无边框大厂控制栏：读顺序 | 上一句 | 变形播放暂停 | 下一句 | 倍速
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { TtsPlayer.toggleReadOrder() },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = if (TtsPlayer.autoNextChapter) Icons.Rounded.Repeat else Icons.Rounded.RepeatOne,
                                contentDescription = if (TtsPlayer.autoNextChapter) "顺序朗读" else "只读本章（读完停）",
                                tint = theme.text.copy(alpha = 0.80f),
                                modifier = Modifier.size(23.dp),
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(22.dp),
                        ) {
                            IconButton(
                                onClick = { TtsPlayer.prevSegment() },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.SkipPrevious,
                                    "上一句",
                                    tint = theme.text,
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { TtsPlayer.togglePause() },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                MorphPlayPauseIcon(
                                    isPlaying = TtsPlayer.isPlaying,
                                    tint = theme.text,
                                    modifier = Modifier.size(40.dp),
                                )
                            }
                            IconButton(
                                onClick = { TtsPlayer.nextSegment() },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.SkipNext,
                                    "下一句",
                                    tint = theme.text,
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                        }

                        TextButton(
                            onClick = { TtsPlayer.cycleSpeed(store) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Text(
                                "${TtsPlayer.speed}x",
                                color = theme.text.copy(alpha = 0.85f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
