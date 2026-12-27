package com.storm.shijuan.data.source.novel

import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import com.storm.shijuan.data.core.DevLog
import com.storm.shijuan.data.model.Book
import com.storm.shijuan.data.model.Chapter
import com.storm.shijuan.data.model.Content
import com.storm.shijuan.data.model.Toc
import com.storm.shijuan.data.network.Net
import com.storm.shijuan.data.storage.Store

/**
 * 轻小说文库（Wenku8）轻量级中继客户端（wenku8-proxy v2.0）：
 *  - `/v1/toc?aid=`：约 15KB JSON，~140ms 秒开目录（附带 5 分钟内存 TTL 缓存）
 *  - `/v1/chapter?aid=&cid=`：约 10KB JSON，~130ms 秒开单章正文（含插图）
 *  - `/v1/book?aid=`：~127ms 补齐书名/作者/封面/简介
 *  - 自动在自定义代理 -> `wenku8-proxy.us.ci` -> `wenku8-proxy.pages.dev` 间容灾回退
 */
object Wenku8Relay {

    private const val TAG = "Wenku8Relay"
    internal const val TOC_CACHE_TTL_MS = 5 * 60 * 1000L

    internal val DEFAULT_BASES = listOf(
        "https://wenku8-proxy.us.ci",
        "https://wenku8-proxy.pages.dev",
    )

    private val NOVEL_CHAPTER_REGEX = Regex(
        "/novel/\\d+/(\\d+)/([A-Za-z0-9_]+)\\.html?(?:[?#].*)?$",
        RegexOption.IGNORE_CASE,
    )

    private val RELAY_CHAPTER_AID_FIRST = Regex(
        "[?&]aid=(\\d+).*?[?&]cid=([A-Za-z0-9_]+)",
        RegexOption.IGNORE_CASE,
    )

    private val RELAY_CHAPTER_CID_FIRST = Regex(
        "[?&]cid=([A-Za-z0-9_]+).*?[?&]aid=(\\d+)",
        RegexOption.IGNORE_CASE,
    )

    internal data class CachedToc(
        val toc: Toc,
        val fetchedAtMs: Long,
    )

    private val tocCache = ConcurrentHashMap<Int, CachedToc>()

    internal var clockMs: () -> Long = { System.currentTimeMillis() }

    internal fun clearTocCache() {
        tocCache.clear()
    }

    internal fun putTocCache(aid: Int, toc: Toc, nowMs: Long = clockMs()) {
        tocCache[aid] = CachedToc(toc = toc, fetchedAtMs = nowMs)
    }

    internal fun getCachedToc(aid: Int, nowMs: Long = clockMs()): Toc? {
        val entry = tocCache[aid] ?: return null
        if (nowMs - entry.fetchedAtMs < TOC_CACHE_TTL_MS) {
            return entry.toc
        }
        tocCache.remove(aid, entry)
        return null
    }

    fun resolveBases(store: Store? = null): List<String> =
        resolveBases(store?.wenku8ProxyUrl())

    internal fun resolveBases(customProxy: String?): List<String> {
        val bases = mutableListOf<String>()
        val raw = customProxy?.trim().orEmpty()
        if (raw.isNotBlank() && !raw.contains("{id}")) {
            val normalized = raw
                .substringBefore("/down.php")
                .trimEnd('/')
            if (normalized.startsWith("http://", ignoreCase = true) ||
                normalized.startsWith("https://", ignoreCase = true)
            ) {
                bases.add(normalized)
            }
        }
        bases.addAll(DEFAULT_BASES)
        return bases.distinct()
    }

    /**
     * 从文库章节 URL 提取 `(aid, cid)`：
     *  - `https://www.wenku8.cc/novel/2/2883/txt_0.htm` -> `(2883, "txt_0")`
     *  - `https://www.wenku8.cc/novel/2/2883/115098.htm` -> `(2883, "115098")`
     *  - `/v1/chapter?aid=2883&cid=txt_0` -> `(2883, "txt_0")`
     */
    fun extractAidAndCid(url: String): Pair<Int, String>? {
        val m = NOVEL_CHAPTER_REGEX.find(url)
        if (m != null) {
            val aid = m.groupValues[1].toIntOrNull() ?: return null
            val cid = m.groupValues[2]
            if (cid.equals("index", ignoreCase = true)) return null
            return aid to cid
        }
        val r1 = RELAY_CHAPTER_AID_FIRST.find(url)
        if (r1 != null) {
            val aid = r1.groupValues[1].toIntOrNull() ?: return null
            val cid = r1.groupValues[2]
            if (cid.isNotBlank()) return aid to cid
        }
        val r2 = RELAY_CHAPTER_CID_FIRST.find(url)
        if (r2 != null) {
            val cid = r2.groupValues[1]
            val aid = r2.groupValues[2].toIntOrNull() ?: return null
            if (cid.isNotBlank()) return aid to cid
        }
        return null
    }

    fun chapterUrl(aid: Int, cid: String): String =
        "https://www.wenku8.cc/novel/${aid / 1000}/$aid/$cid.htm"

    internal fun parseTocJson(aid: Int, jsonStr: String): Result<Toc> {
        return runCatching {
            val obj = JSONObject(jsonStr)
            if (!obj.optBoolean("ok", false)) {
                val err = obj.optString("error").ifBlank { "relay toc ok=false" }
                return Result.failure(Exception(err))
            }
            val author = obj.optString("author", "").trim()
            val cover = obj.optString("cover", "").trim()
            val intro = obj.optString("intro", "").trim()
            val arr = obj.optJSONArray("chapters")
                ?: return Result.failure(Exception("relay toc missing chapters"))
            val chapters = ArrayList<Chapter>(arr.length())
            for (i in 0 until arr.length()) {
                val chObj = arr.optJSONObject(i) ?: continue
                val cid = chObj.optString("cid", "").trim()
                val name = chObj.optString("name", "").trim()
                val volume = chObj.optString("volume", "").trim()
                if (cid.isBlank() || name.isBlank()) continue
                chapters.add(
                    Chapter(
                        name = name,
                        url = chapterUrl(aid, cid),
                        index = chapters.size,
                        volume = volume,
                    )
                )
            }
            if (chapters.isEmpty()) {
                return Result.failure(Exception("relay toc returned 0 chapters"))
            }
            Toc(chapters = chapters, cover = cover, intro = intro, author = author)
        }
    }

    internal fun parseChapterJson(jsonStr: String, fallbackTitle: String): Result<Content> {
        return runCatching {
            val obj = JSONObject(jsonStr)
            if (!obj.optBoolean("ok", false)) {
                val err = obj.optString("error").ifBlank { "relay chapter ok=false" }
                return Result.failure(Exception(err))
            }
            val title = obj.optString("title", "").trim().ifBlank { fallbackTitle }
            val rawText = obj.optString("text", "").trim()
            val imgUrls = mutableListOf<String>()
            val imagesArr = obj.optJSONArray("images")
            if (imagesArr != null) {
                for (i in 0 until imagesArr.length()) {
                    val u = imagesArr.optString(i, "").trim()
                    if (u.isNotBlank()) imgUrls.add(u)
                }
            }
            val sb = StringBuilder()
            if (rawText.isNotBlank()) {
                sb.append(rawText)
            }
            for (img in imgUrls.distinct()) {
                if (!rawText.contains(img)) {
                    if (sb.isNotEmpty()) sb.append("\n")
                    sb.append("<!--image-->").append(img).append("<!--image-->")
                }
            }
            val finalText = sb.toString().trim()
            if (finalText.isBlank()) {
                return Result.failure(Exception("relay chapter returned blank text"))
            }
            Content(title = title, text = finalText, html = finalText)
        }
    }

    internal fun parseBookInfoJson(aid: Int, jsonStr: String): Book? {
        return runCatching {
            val obj = JSONObject(jsonStr)
            if (!obj.optBoolean("ok", false)) return null
            val title = obj.optString("title", "").trim()
            val author = obj.optString("author", "").trim()
            val cover = obj.optString("cover", "").trim()
            val intro = obj.optString("intro", "").trim()
            if (title.isBlank() && author.isBlank() && cover.isBlank() && intro.isBlank()) {
                return null
            }
            Book(
                name = title,
                author = author,
                cover = cover,
                intro = intro,
                url = "https://www.wenku8.cc/book/$aid.htm",
                sourceId = "wenku8",
                sourceName = "轻小说文库",
            )
        }.getOrNull()
    }

    fun fetchToc(aid: Int, store: Store? = null, forceRefresh: Boolean = false): Result<Toc> {
        val bypassCache = forceRefresh || Net.isForceRefreshActive()
        if (!bypassCache) {
            getCachedToc(aid)?.let { cached ->
                DevLog.d(TAG, "aid=$aid toc TTL cache hit chapters=${cached.chapters.size}")
                return Result.success(cached)
            }
        }
        val bases = resolveBases(store)
        var lastError: String? = null
        for (base in bases) {
            val url = "$base/v1/toc?aid=$aid" + if (bypassCache) "&refresh=1" else ""
            val t0 = System.currentTimeMillis()
            val resp = Net.get(url, charset = "utf-8", useCache = false)
            val elapsed = System.currentTimeMillis() - t0
            if (resp.ok && resp.body.isNotBlank()) {
                val parsed = parseTocJson(aid, resp.body)
                if (parsed.isSuccess) {
                    val toc = parsed.getOrThrow()
                    putTocCache(aid, toc)
                    DevLog.d(TAG, "aid=$aid toc ok via=$base chapters=${toc.chapters.size} (${elapsed}ms)")
                    return parsed
                }
                lastError = parsed.exceptionOrNull()?.message ?: "parseTocJson failed"
                DevLog.d(TAG, "aid=$aid toc parse failed via=$base err=$lastError (${elapsed}ms)")
            } else {
                lastError = resp.error.ifBlank { "HTTP ${resp.code}" }
                DevLog.d(TAG, "aid=$aid toc http failed via=$base err=$lastError (${elapsed}ms)")
            }
        }
        return Result.failure(Exception(lastError ?: "Wenku8 relay toc failed"))
    }

    fun fetchChapter(
        aid: Int,
        cid: String,
        fallbackTitle: String,
        store: Store? = null,
    ): Result<Content> {
        val bases = resolveBases(store)
        var lastError: String? = null
        for (base in bases) {
            val url = "$base/v1/chapter?aid=$aid&cid=$cid"
            val t0 = System.currentTimeMillis()
            val resp = Net.get(url, charset = "utf-8", useCache = false)
            val elapsed = System.currentTimeMillis() - t0
            if (resp.ok && resp.body.isNotBlank()) {
                val parsed = parseChapterJson(resp.body, fallbackTitle)
                if (parsed.isSuccess) {
                    val content = parsed.getOrThrow()
                    DevLog.d(TAG, "aid=$aid cid=$cid chapter ok via=$base len=${content.text.length} (${elapsed}ms)")
                    return parsed
                }
                lastError = parsed.exceptionOrNull()?.message ?: "parseChapterJson failed"
                DevLog.d(TAG, "aid=$aid cid=$cid chapter parse failed via=$base err=$lastError (${elapsed}ms)")
            } else {
                lastError = resp.error.ifBlank { "HTTP ${resp.code}" }
                DevLog.d(TAG, "aid=$aid cid=$cid chapter http failed via=$base err=$lastError (${elapsed}ms)")
            }
        }
        return Result.failure(Exception(lastError ?: "Wenku8 relay chapter failed"))
    }

    fun fetchBookInfo(aid: Int, store: Store? = null): Book? {
        val bases = resolveBases(store)
        for (base in bases) {
            val url = "$base/v1/book?aid=$aid"
            val t0 = System.currentTimeMillis()
            val resp = Net.get(url, charset = "utf-8", useCache = false)
            val elapsed = System.currentTimeMillis() - t0
            if (resp.ok && resp.body.isNotBlank()) {
                val book = parseBookInfoJson(aid, resp.body)
                if (book != null) {
                    DevLog.d(TAG, "aid=$aid book info ok via=$base title=${book.name} introLen=${book.intro.length} (${elapsed}ms)")
                    return book
                }
            } else {
                DevLog.d(TAG, "aid=$aid book info failed via=$base err=${resp.error.ifBlank { "HTTP ${resp.code}" }} (${elapsed}ms)")
            }
        }
        return null
    }
}
