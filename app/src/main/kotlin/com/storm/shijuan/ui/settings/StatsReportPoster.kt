package com.storm.shijuan.ui.settings

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.storm.shijuan.data.storage.PeriodReadingReport
import com.storm.shijuan.data.storage.ReadingStatsStore
import java.io.File
import java.io.FileOutputStream
import java.util.*
import kotlin.math.max
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor


internal fun buildFunEquivalence(words: Long, comicPages: Long): String? {
    val parts = ArrayList<String>(2)
    if (words >= 800L) {
        val booksEq = words / 300_000.0
        parts += if (booksEq >= 0.1) {
            String.format(Locale.US, "约等于 %.1f 本《三体》", booksEq)
        } else {
            val essays = max(1, (words / 800L).toInt())
            "约等于 $essays 篇标准作文"
        }
    }
    if (comicPages >= 20L) {
        val vols = comicPages / 180.0
        parts += if (vols >= 0.2) {
            String.format(Locale.US, "%.1f 卷漫画单行本", vols)
        } else {
            "翻过 $comicPages 页精彩分镜"
        }
    }
    return if (parts.isEmpty()) null else "趣味换算：${parts.joinToString(" · ")}"
}

/** 渲染 1080px 宽的精装阅读周报/月报/年报长图（用于保存到相册或分享）。 */
internal fun renderReportPosterBitmap(report: PeriodReadingReport, isDark: Boolean): Bitmap {
    val w = 1080
    val topBooks = report.topBooks.take(5)
    val h = 1280 + topBooks.size * 84
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)

    val bgColor = if (isDark) AndroidColor.parseColor("#11141C") else AndroidColor.parseColor("#F5F7FB")
    val cardColor = if (isDark) AndroidColor.parseColor("#1B202C") else AndroidColor.parseColor("#FFFFFF")
    val primaryText = if (isDark) AndroidColor.parseColor("#F3F6FC") else AndroidColor.parseColor("#181C24")
    val secondaryText = if (isDark) AndroidColor.parseColor("#9AA3B5") else AndroidColor.parseColor("#6B7280")
    val accent = if (isDark) AndroidColor.parseColor("#6C8BFF") else AndroidColor.parseColor("#4F6EF7")
    val accentSoft = if (isDark) AndroidColor.parseColor("#243154") else AndroidColor.parseColor("#EEF2FF")

    canvas.drawColor(bgColor)

    val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardColor }
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryText
        textSize = 52f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = secondaryText
        textSize = 30f
    }
    val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        textSize = 28f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    // 顶部品牌 + 标题
    val pad = 56f
    canvas.drawText("拾卷 · ${report.subtitle}", pad, 108f, accentPaint)
    canvas.drawText(report.title, pad, 178f, titlePaint)

    // 核心统计大卡
    val heroTop = 224f
    val heroBottom = 560f
    canvas.drawRoundRect(RectF(pad, heroTop, w - pad, heroBottom), 36f, 36f, cardPaint)

    val dur = ReadingStatsStore.formatDuration(report.totalSeconds)
    val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryText
        textSize = 112f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = secondaryText
        textSize = 38f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText("累计阅读时长", pad + 44f, heroTop + 68f, subPaint)
    canvas.drawText(dur.value, pad + 44f, heroTop + 188f, bigPaint)
    canvas.drawText(dur.unit, pad + 56f + bigPaint.measureText(dur.value), heroTop + 182f, unitPaint)

    val metricValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryText
        textSize = 36f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val colW = (w - pad * 2f - 88f) / 3f
    val mY = heroTop + 264f
    val cols = listOf(
        "小说字数" to ReadingStatsStore.formatCount(report.totalNovelWords),
        "漫画页数" to "${ReadingStatsStore.formatCount(report.totalComicPages)}页",
        "活跃天数" to "${report.activeDays}天",
    )
    cols.forEachIndexed { i, (k, v) ->
        val x = pad + 44f + colW * i
        canvas.drawText(k, x, mY, subPaint)
        canvas.drawText(v, x, mY + 46f, metricValPaint)
    }

    // 24 小时高峰期卡片
    val peakTop = heroBottom + 36f
    val peakBottom = peakTop + 340f
    canvas.drawRoundRect(RectF(pad, peakTop, w - pad, peakBottom), 36f, 36f, cardPaint)

    val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryText
        textSize = 36f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText("阅读高峰期 · ${report.peakInsight.personaTitle}", pad + 44f, peakTop + 66f, sectionPaint)
    canvas.drawText(
        if (report.peakInsight.peakHour >= 0) "${report.peakInsight.windowLabel}  ${report.peakInsight.personaSubtitle}" else report.peakInsight.personaSubtitle,
        pad + 44f,
        peakTop + 114f,
        subPaint,
    )

    val maxH = max(report.hourlySeconds.maxOrNull() ?: 0L, 60L)
    val chartLeft = pad + 44f
    val chartW = w - pad * 2f - 88f
    val chartBottom = peakBottom - 44f
    val chartMaxH = 140f
    val slotW = chartW / 24f
    val barW = slotW * 0.56f
    val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    for (hr in 0 until 24) {
        val sec = report.hourlySeconds.getOrElse(hr) { 0L }
        val r = if (sec <= 0L) 0f else (sec.toFloat() / maxH.toFloat()).coerceIn(0.08f, 1f)
        val bh = if (r <= 0f) 8f else max(12f, chartMaxH * r)
        barPaint.color = when {
            sec <= 0L -> accentSoft
            hr == report.peakInsight.peakHour -> accent
            else -> AndroidColor.argb(140, AndroidColor.red(accent), AndroidColor.green(accent), AndroidColor.blue(accent))
        }
        val bx = chartLeft + slotW * hr + (slotW - barW) / 2f
        canvas.drawRoundRect(RectF(bx, chartBottom - bh, bx + barW, chartBottom), barW / 2f, barW / 2f, barPaint)
    }

    // 书单排行卡片
    val listTop = peakBottom + 36f
    val listBottom = h - 110f
    canvas.drawRoundRect(RectF(pad, listTop, w - pad, listBottom), 36f, 36f, cardPaint)
    canvas.drawText("${report.kind.label}书单排行", pad + 44f, listTop + 66f, sectionPaint)

    if (topBooks.isEmpty()) {
        canvas.drawText("本周期暂无阅读书目记录", pad + 44f, listTop + 136f, subPaint)
    } else {
        var rowY = listTop + 136f
        topBooks.forEachIndexed { idx, book ->
            val tag = if (book.isComic) "[漫画]" else "[小说]"
            val line = "${idx + 1}. $tag ${book.title.take(16)}"
            canvas.drawText(line, pad + 44f, rowY, metricValPaint)
            val rightText = ReadingStatsStore.formatDetailedDuration(book.readingSeconds)
            val rw = accentPaint.measureText(rightText)
            canvas.drawText(rightText, w - pad - 44f - rw, rowY, accentPaint)
            rowY += 80f
        }
    }

    // 底部水印
    val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = secondaryText
        textSize = 26f
        textAlign = Paint.Align.CENTER
    }
    canvas.drawText("由 拾卷 · Shijuan 本地统计生成", w / 2f, h - 46f, footerPaint)

    return bitmap
}

internal fun saveReportPosterToGallery(context: Context, report: PeriodReadingReport, isDark: Boolean): Boolean =
    runCatching {
        val bmp = renderReportPosterBitmap(report, isDark)
        val fileName = "Shijuan_Report_${System.currentTimeMillis()}.png"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Shijuan")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        resolver.openOutputStream(uri)?.use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 96, out)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        true
    }.getOrDefault(false)

internal fun shareReportPoster(context: Context, report: PeriodReadingReport, isDark: Boolean): String? =
    runCatching {
        val bmp = renderReportPosterBitmap(report, isDark)
        val dir = File(context.cacheDir, "share_reports").apply { mkdirs() }
        val file = File(dir, "shijuan_report_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 96, out) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "分享拾卷${report.kind.label}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        null
    }.getOrElse { "分享失败：${it.message}" }
