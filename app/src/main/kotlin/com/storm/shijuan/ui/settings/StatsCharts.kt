package com.storm.shijuan.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storm.shijuan.data.storage.*
import kotlin.math.max
import kotlin.math.min


@Composable
internal fun StatsHeroCard(report: PeriodReadingReport, isDark: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    val dur = ReadingStatsStore.formatDuration(report.totalSeconds)
    val cardBg = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = cardBg,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(22.dp),
            ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${report.kind.label}总阅读时长",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = dur.value,
                            fontSize = 40.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 44.sp,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = dur.unit,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                }

                // 连续打卡徽章
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = primary.copy(alpha = 0.12f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalFireDepartment,
                            contentDescription = null,
                            tint = primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (report.streakDays > 0) "连续 ${report.streakDays} 天" else "今日待开卷",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = primary,
                        )
                    }
                }
            }

            // 4 宫格精简核心指标
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatMiniTile(
                    label = "小说字数",
                    value = ReadingStatsStore.formatCount(report.totalNovelWords),
                    modifier = Modifier.weight(1f),
                )
                StatMiniTile(
                    label = "漫画页数",
                    value = "${ReadingStatsStore.formatCount(report.totalComicPages)}页",
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatMiniTile(
                    label = "阅读天数",
                    value = if (report.kind == StatsPeriodKind.All) {
                        "${report.activeDays}天"
                    } else {
                        "${report.activeDays}/${report.totalSpanDays}天"
                    },
                    modifier = Modifier.weight(1f),
                )
                StatMiniTile(
                    label = "日均阅读",
                    value = ReadingStatsStore.formatDetailedDuration(report.avgDailySeconds),
                    modifier = Modifier.weight(1f),
                )
            }

            // 趣味换算彩蛋
            val funLine = buildFunEquivalence(report.totalNovelWords, report.totalComicPages)
            if (funLine != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(primary.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = funLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun StatMiniTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun StatsTrendCard(
    report: PeriodReadingReport,
    selectedIndex: Int,
    onSelectBar: (Int) -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val mutedBar = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val bars = report.trendBars
    val maxSec = max(bars.maxOfOrNull { it.readingSeconds } ?: 0L, 60L)
    val picked = bars.getOrNull(selectedIndex)

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "阅读趋势",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (picked != null) {
                        "${picked.fullLabel} · ${ReadingStatsStore.formatDetailedDuration(picked.readingSeconds)}"
                    } else {
                        "点击柱条查看明细"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (picked != null) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (picked != null) {
                Text(
                    text = "字数 ${ReadingStatsStore.formatCount(picked.novelWords)} · 漫画 ${ReadingStatsStore.formatCount(picked.comicPages)}页",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 柱状图画布
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(136.dp)
                    .pointerInput(bars.size) {
                        detectTapGestures { offset ->
                            if (bars.isEmpty() || size.width <= 0) return@detectTapGestures
                            val idx = ((offset.x / size.width) * bars.size).toInt().coerceIn(0, bars.lastIndex)
                            onSelectBar(idx)
                        }
                    },
            ) {
                if (bars.isEmpty()) return@Canvas
                val slotW = size.width / bars.size
                val barW = (slotW * if (bars.size > 15) 0.62f else 0.48f).coerceIn(4.dp.toPx(), 24.dp.toPx())
                val chartH = size.height - 6.dp.toPx()

                for (i in bars.indices) {
                    val item = bars[i]
                    val ratio = if (item.readingSeconds <= 0L) 0f else (item.readingSeconds.toFloat() / maxSec.toFloat()).coerceIn(0.06f, 1f)
                    val h = if (ratio <= 0f) 4.dp.toPx() else (chartH * ratio).coerceAtLeast(6.dp.toPx())
                    val left = slotW * i + (slotW - barW) / 2f
                    val top = chartH - h
                    val color = when {
                        i == selectedIndex -> primary
                        item.readingSeconds <= 0L -> mutedBar
                        item.isCurrent -> primary
                        else -> primary.copy(alpha = 0.58f)
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(left, top),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }

            // X 轴刻度标签
            Row(modifier = Modifier.fillMaxWidth()) {
                for (i in bars.indices) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bars[i].label.isNotEmpty()) {
                            Text(
                                text = bars[i].label,
                                fontSize = 10.sp,
                                color = if (bars[i].isCurrent || i == selectedIndex) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (bars[i].isCurrent || i == selectedIndex) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PeakHoursCard(
    hourlySeconds: LongArray,
    insight: PeakReadingInsight,
) {
    val primary = MaterialTheme.colorScheme.primary
    val mutedBar = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val maxHourSec = max(hourlySeconds.maxOrNull() ?: 0L, 60L)

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "阅读高峰时段",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = primary.copy(alpha = 0.12f),
                ) {
                    Text(
                        text = insight.personaTitle,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (insight.peakHour >= 0) {
                        "最高峰：${insight.windowLabel}（累计 ${ReadingStatsStore.formatDetailedDuration(insight.peakSeconds)}）"
                    } else {
                        insight.windowLabel
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = insight.personaSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 24 小时分布柱状图
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp),
            ) {
                val slotW = size.width / 24f
                val barW = (slotW * 0.62f).coerceIn(3.dp.toPx(), 10.dp.toPx())
                val chartH = size.height - 4.dp.toPx()

                for (h in 0 until 24) {
                    val sec = hourlySeconds.getOrElse(h) { 0L }
                    val ratio = if (sec <= 0L) 0f else (sec.toFloat() / maxHourSec.toFloat()).coerceIn(0.08f, 1f)
                    val barH = if (ratio <= 0f) 3.dp.toPx() else (chartH * ratio).coerceAtLeast(5.dp.toPx())
                    val left = slotW * h + (slotW - barW) / 2f
                    val top = chartH - barH
                    val color = when {
                        sec <= 0L -> mutedBar
                        h == insight.peakHour -> primary
                        else -> primary.copy(alpha = 0.48f)
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(left, top),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                listOf("00:00", "06:00", "12:00", "18:00", "23:00").forEach { tick ->
                    Text(
                        text = tick,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun StatsHeatmapCard(heatmap: HeatmapSummary, isDark: Boolean) {
    val levels = if (isDark) {
        listOf(
            Color(0xFF1C2128),
            Color(0xFF0E4429),
            Color(0xFF006D32),
            Color(0xFF26A641),
            Color(0xFF39D353),
        )
    } else {
        listOf(
            Color(0xFFEBEDF0),
            Color(0xFF9BE9A8),
            Color(0xFF40C463),
            Color(0xFF30A14E),
            Color(0xFF216E39),
        )
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "近 ${heatmap.weeks} 周阅读热力图",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "活跃 ${heatmap.activeDaysCount} 天",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp),
            ) {
                val cols = heatmap.weeks
                val rows = 7
                val gap = 4.dp.toPx()
                val cell = min(
                    (size.width - gap * (cols - 1)) / cols,
                    (size.height - gap * (rows - 1)) / rows,
                ).coerceAtLeast(4f)
                val totalW = cell * cols + gap * (cols - 1)
                val totalH = cell * rows + gap * (rows - 1)
                val sx = (size.width - totalW) / 2f
                val sy = (size.height - totalH) / 2f
                val radius = cell * 0.24f

                for (i in heatmap.cells.indices) {
                    val item = heatmap.cells[i]
                    val col = i / 7
                    val row = i % 7
                    if (col >= cols) break
                    val left = sx + col * (cell + gap)
                    val top = sy + row * (cell + gap)
                    val color = if (item.level < 0) {
                        levels[0].copy(alpha = 0.35f)
                    } else {
                        levels[item.level.coerceIn(0, 4)]
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(left, top),
                        size = Size(cell, cell),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                }
            }
        }
    }
}

@Composable
internal fun TopBooksCard(
    periodLabel: String,
    books: List<BookReadingEntry>,
) {
    val primary = MaterialTheme.colorScheme.primary
    val maxWeight = max(
        books.maxOfOrNull { it.readingSeconds.coerceAtLeast(1L) } ?: 1L,
        1L,
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${periodLabel}书单排行",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "共 ${books.size} 本",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (books.isEmpty()) {
                Text(
                    text = "这个时间段还没有阅读记录，去书架挑一本开读吧。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                books.forEachIndexed { idx, entry ->
                    val frac = (entry.readingSeconds.toFloat() / maxWeight.toFloat()).coerceIn(0.08f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (idx < 3) primary.copy(alpha = 0.14f)
                                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${idx + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (idx < 3) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = if (entry.isComic) Icons.Rounded.PhotoLibrary else Icons.AutoMirrored.Rounded.MenuBook,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = ReadingStatsStore.formatDetailedDuration(entry.readingSeconds),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = primary,
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 34.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(frac)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(primary.copy(alpha = if (idx == 0) 0.95f else 0.65f)),
                                )
                            }
                            val subMetric = if (entry.isComic) {
                                "${ReadingStatsStore.formatCount(entry.comicPages)}页"
                            } else {
                                "${ReadingStatsStore.formatCount(entry.novelWords)}字"
                            }
                            Text(
                                text = subMetric,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (idx != books.lastIndex) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                        )
                    }
                }
            }
        }
    }
}

