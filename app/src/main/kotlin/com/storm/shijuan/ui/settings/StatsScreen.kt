package com.storm.shijuan.ui.settings

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storm.shijuan.data.storage.ReadingStatsStore
import com.storm.shijuan.data.storage.StatsPeriodKind
import com.storm.shijuan.ui.components.BookCover
import com.storm.shijuan.ui.components.FinishedDateDialog
import com.storm.shijuan.ui.components.MiuixSegmentedPicker
import com.storm.shijuan.ui.components.PrismLiquidSegmentedBar
import com.storm.shijuan.ui.theme.AppThemeStyle
import com.storm.shijuan.ui.theme.LocalAppThemeStyle
import com.storm.shijuan.ui.theme.LocalEinkMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


private enum class StatsTab(val label: String, val periodKind: StatsPeriodKind?) {
    Week("周报", StatsPeriodKind.Week),
    Month("月报", StatsPeriodKind.Month),
    Year("年报", StatsPeriodKind.Year),
    All("总览", StatsPeriodKind.All),
    Timeline("时间线", null),
}

/**
 * 应用内阅读统计中心：
 * - 支持周报 / 月报 / 年报 / 总览 / 读完时间线 5 项自由切换
 * - 展示阅读时长、小说字数、漫画页数、活跃天数、连续打卡、趣味换算
 * - 趋势柱状图（可点选查看明细）、近 13 周热力图、24 小时高峰时段与阅读画像、周期书单排行
 * - 读完时间线：按年月归档已读完小说/漫画，带香槟金边框封面、支持随时修改读完日期与点击直达
 * - 支持一键导出/分享当前周期的精装阅读报告长图
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    store: com.storm.shijuan.data.storage.Store,
    onBack: () -> Unit,
    onOpenBook: (com.storm.shijuan.data.model.Book) -> Unit = {},
    onOpenComic: (com.storm.shijuan.data.source.comic.Comic) -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPrism = LocalAppThemeStyle.current == AppThemeStyle.Prism && !LocalEinkMode.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    var selectedTab by remember { mutableStateOf(StatsTab.Week) }
    val periodKind = selectedTab.periodKind ?: StatsPeriodKind.All
    var periodOffset by remember { mutableIntStateOf(0) }
    var selectedBarIndex by remember { mutableIntStateOf(-1) }
    var exporting by remember { mutableStateOf(false) }
    var editingFinishedRecord by remember { mutableStateOf<com.storm.shijuan.data.model.FinishedBookRecord?>(null) }

    val allStats = remember { ReadingStatsStore.loadAll(ctx) }
    val report = remember(allStats, periodKind, periodOffset) {
        ReadingStatsStore.buildPeriodReport(allStats, periodKind, periodOffset)
    }
    val heatmap = remember(allStats) {
        ReadingStatsStore.buildHeatmapSummary(allStats, weeks = 13)
    }
    val finishedBooks = remember(store.finishedTick) {
        store.finishedBooks()
    }

    LaunchedEffect(selectedTab, periodOffset) {
        selectedBarIndex = -1
    }

    editingFinishedRecord?.let { rec ->
        FinishedDateDialog(
            title = rec.name,
            initialDate = rec.finishedDate,
            alreadyFinished = true,
            onDismiss = { editingFinishedRecord = null },
            onConfirm = { pickedDate ->
                store.updateFinishedDate(rec.key, pickedDate)
                Toast.makeText(ctx, "已更新读完日期：$pickedDate", Toast.LENGTH_SHORT).show()
            },
            onUnmark = {
                store.unmarkFinishedByKey(rec.key)
                Toast.makeText(ctx, "已取消已读完标记", Toast.LENGTH_SHORT).show()
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (selectedTab == StatsTab.Timeline) "读完时间线" else "阅读统计",
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (selectedTab != StatsTab.Timeline) {
                        IconButton(
                            enabled = !exporting,
                            onClick = {
                                if (exporting) return@IconButton
                                exporting = true
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        saveReportPosterToGallery(ctx, report, isDark)
                                    }
                                    exporting = false
                                    Toast.makeText(
                                        ctx,
                                        if (ok) "已保存${report.kind.label}长图到相册" else "保存失败，请重试",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = "保存报告长图")
                        }
                        IconButton(
                            enabled = !exporting,
                            onClick = {
                                if (exporting) return@IconButton
                                exporting = true
                                scope.launch {
                                    val err = withContext(Dispatchers.IO) {
                                        shareReportPoster(ctx, report, isDark)
                                    }
                                    exporting = false
                                    if (err != null) {
                                        Toast.makeText(ctx, err, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = "分享阅读报告")
                        }
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. 顶部切换条（周报 / 月报 / 年报 / 总览 / 时间线）
            item(key = "period_selector") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val items = remember { StatsTab.entries.map { it to it.label } }
                    if (isPrism) {
                        PrismLiquidSegmentedBar(
                            items = items,
                            selectedItem = selectedTab,
                            onSelect = {
                                if (it != selectedTab) {
                                    selectedTab = it
                                    periodOffset = 0
                                }
                            },
                            height = 40.dp,
                            fontSize = 11.5.sp,
                            useLiquidGlassPill = true,
                        )
                    } else {
                        MiuixSegmentedPicker(
                            items = items,
                            selectedItem = selectedTab,
                            onSelect = {
                                if (it != selectedTab) {
                                    selectedTab = it
                                    periodOffset = 0
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    // 时间段翻页导航条
                    if (selectedTab != StatsTab.All && selectedTab != StatsTab.Timeline) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { periodOffset-- },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Rounded.ChevronLeft, contentDescription = "上一周期")
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = report.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = report.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { if (report.canStepForward) periodOffset++ },
                                enabled = report.canStepForward,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Rounded.ChevronRight, contentDescription = "下一周期")
                            }
                        }
                    }
                }
            }

            if (selectedTab == StatsTab.Timeline) {
                item(key = "timeline_view") {
                    FinishedTimelineSection(
                        records = finishedBooks,
                        onOpen = { rec ->
                            if (rec.isComic) onOpenComic(rec.toComic()) else onOpenBook(rec.toBook())
                        },
                        onEditDate = { rec -> editingFinishedRecord = rec },
                    )
                }
            } else {
                // 2. 核心统计大卡片
                item(key = "hero_summary") {
                    AnimatedContent(
                        targetState = report,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "statsHero",
                    ) { r ->
                        StatsHeroCard(report = r, isDark = isDark)
                    }
                }

                // 3. 阅读趋势柱状图（可点击某天/某月查看明细）
                item(key = "trend_chart") {
                    StatsTrendCard(
                        report = report,
                        selectedIndex = selectedBarIndex,
                        onSelectBar = { idx ->
                            selectedBarIndex = if (selectedBarIndex == idx) -1 else idx
                        },
                    )
                }

                // 4. 24 小时阅读高峰期与画像
                item(key = "peak_hours") {
                    PeakHoursCard(
                        hourlySeconds = report.hourlySeconds,
                        insight = report.peakInsight,
                    )
                }

                // 5. 总览或月报下的近 13 周热力图
                if (periodKind == StatsPeriodKind.All || periodKind == StatsPeriodKind.Month) {
                    item(key = "heatmap_card") {
                        StatsHeatmapCard(heatmap = heatmap, isDark = isDark)
                    }
                }

                // 6. 本周期书单排行
                item(key = "top_books") {
                    TopBooksCard(
                        periodLabel = report.kind.label,
                        books = report.topBooks,
                    )
                }
            }

            item(key = "bottom_spacer") {
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun FinishedTimelineSection(
    records: List<com.storm.shijuan.data.model.FinishedBookRecord>,
    onOpen: (com.storm.shijuan.data.model.FinishedBookRecord) -> Unit,
    onEditDate: (com.storm.shijuan.data.model.FinishedBookRecord) -> Unit,
) {
    val goldAccent = Color(0xFFD49B35)
    val novelCount = remember(records) { records.count { !it.isComic } }
    val comicCount = remember(records) { records.count { it.isComic } }
    val grouped = remember(records) {
        records.groupBy { rec ->
            val parts = rec.finishedDate.split("-")
            if (parts.size >= 2) "${parts[0]}年${parts[1].toIntOrNull() ?: parts[1]}月" else "其他时间"
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 顶部读完汇总卡
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = goldAccent.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(22.dp),
                ),
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "累计读完",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "${records.size}",
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            color = goldAccent,
                            lineHeight = 40.sp,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "本作品",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 5.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "小说 $novelCount 本 · 漫画 $comicCount 本",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = goldAccent.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = "点日期可修改",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = goldAccent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }

        if (records.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "时间线还是空的",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "在任意小说或漫画详情页点击「标记已读完」，即可设定读完日期并点亮香槟金边框。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            grouped.forEach { (monthHeader, monthItems) ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(goldAccent),
                        )
                        Text(
                            text = monthHeader,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${monthItems.size} 本",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    monthItems.forEach { rec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // 左侧时间线竖轨 + 节点
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .width(18.dp)
                                    .fillMaxHeight(),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(2.dp)
                                        .height(14.dp)
                                        .background(goldAccent.copy(alpha = 0.30f)),
                                )
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(goldAccent),
                                )
                                Box(
                                    modifier = Modifier
                                        .width(2.dp)
                                        .weight(1f)
                                        .background(goldAccent.copy(alpha = 0.30f)),
                                )
                            }

                            // 右侧读完作品卡片
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { onOpen(rec) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    BookCover(
                                        cover = rec.cover,
                                        name = rec.name,
                                        modifier = Modifier.size(width = 54.dp, height = 74.dp),
                                        corner = 8.dp,
                                        finished = true,
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = rec.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (rec.author.isNotBlank()) {
                                            Text(
                                                text = rec.author,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            ) {
                                                Text(
                                                    text = if (rec.isComic) "漫画" else "小说",
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = goldAccent.copy(alpha = 0.14f),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .clickable { onEditDate(rec) },
                                            ) {
                                                Text(
                                                    text = "${rec.finishedDate} ✎",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = goldAccent,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

