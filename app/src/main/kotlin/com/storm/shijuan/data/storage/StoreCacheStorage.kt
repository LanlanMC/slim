package com.storm.shijuan.data.storage

import android.content.SharedPreferences
import com.storm.shijuan.data.model.Book
import com.storm.shijuan.data.model.Chapter
import com.storm.shijuan.data.model.ReadingRecord
import com.storm.shijuan.data.model.ShelfItem
import com.storm.shijuan.data.source.novel.BookRepo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap


internal class StoreCacheStorage(
    private val sp: SharedPreferences,
    private val progressCache: ConcurrentHashMap<String, Store.BookProgress>,
    private val shelfProvider: () -> List<ShelfItem>,
    private val recordsProvider: () -> List<ReadingRecord>,
    private val bookProgressKey: (String) -> String,
) {
    private fun tocKey(bookUrl: String) = "toc_v2_${bookUrl.hashCode()}"

    fun saveToc(bookUrl: String, chapters: List<Chapter>) {
        if (!tocSane(bookUrl, chapters)) return
        val arr = JSONArray()
        chapters.forEach {
            arr.put(JSONArray().apply {
                put(it.name)
                put(it.url)
                if (it.volume.isNotBlank() || it.isVip) {
                    put(it.volume)
                    if (it.isVip) put(1)
                }
            })
        }
        sp.edit().putString(tocKey(bookUrl), arr.toString()).apply()
        // 章节 URL 单独留一份，删缓存时才知道该删哪些正文（目录丢了也能删干净）
        sp.edit().putString(
            "tocu_${bookUrl.hashCode()}",
            JSONArray(chapters.map { it.url }).toString(),
        ).apply()
    }

    // ── 书籍元数据（缓存管理要显示书名） ──
    fun rememberBook(book: Book) {
        if (book.url.isBlank()) return
        runCatching {
            sp.edit().putString("bm_${book.url.hashCode()}", book.toJson().toString()).apply()
        }
    }

    /** 关联外部书籍与已导入副本，避免再次打开时重复下载。 */
    fun linkExternalImport(externalUrl: String, imported: Book) {
        if (externalUrl.isBlank() || imported.url.isBlank()) return
        runCatching {
            sp.edit().putString("external_import_${externalUrl.hashCode()}", imported.toJson().toString()).apply()
        }
    }

    fun importedForExternal(externalUrl: String): Book? {
        if (externalUrl.isBlank()) return null
        return runCatching {
            sp.getString("external_import_${externalUrl.hashCode()}", null)
                ?.let { Book.from(JSONObject(it)) }
        }.getOrNull()
    }

    /** 本地存过东西的书：元数据 + 书架 + 阅读记录，三处合起来 */
    fun cachedNovelBooks(): List<Book> {
        val out = LinkedHashMap<String, Book>()
        sp.all.keys.filter { it.startsWith("bm_") }.forEach { k ->
            val raw = sp.getString(k, null) ?: return@forEach
            runCatching { Book.from(org.json.JSONObject(raw)) }.getOrNull()
                ?.let { if (it.url.isNotBlank()) out[it.url] = it }
        }
        (shelfProvider().map { it.book } + recordsProvider().map { it.book }).forEach {
            if (it.url.isNotBlank()) out.putIfAbsent(it.url, it)
        }
        return out.values.toList()
    }

    /** 一本书的正文缓存体检：存了几章、缺几章、有几章是空的、大约占多少（轻量元数据探测，不加载大文件正文入内存） */
    fun novelCacheEntry(book: Book): NovelCacheEntry {
        val chs = loadToc(book.url)
        val missing = ArrayList<Int>()
        val broken = ArrayList<Int>()
        var cached = 0
        var bytes = 0L
        chs.forEachIndexed { i, ch ->
            val v2Len = NovelContentCache.getLengthOrNull(book.sourceId, ch.url)
            val len = v2Len ?: sp.getString("c_${ch.url.hashCode()}", null)?.length?.toLong()
            when {
                len == null -> missing += i
                len < 120 -> broken += i
                else -> {
                    cached++
                    bytes += len
                }
            }
        }
        return NovelCacheEntry(book, chs.size, cached, missing, broken, bytes)
    }

    /** 删掉一本书的全部本地内容：目录、正文、元数据 */
    fun deleteNovelCache(book: Book) {
        val e = sp.edit()
        val urls = LinkedHashSet<String>()
        urls += loadToc(book.url).map { it.url }
        runCatching {
            val raw = sp.getString("tocu_${book.url.hashCode()}", null)
            if (!raw.isNullOrBlank()) {
                val arr = JSONArray(raw)
                (0 until arr.length()).forEach { urls += arr.getString(it) }
            }
        }
        urls.filter { it.isNotBlank() }.forEach { u ->
            NovelContentCache.remove(book.sourceId, u)
            e.remove("c_${u.hashCode()}")
        }
        e.remove(tocKey(book.url))
        e.remove("toc_${book.url.hashCode()}")
        e.remove("tocu_${book.url.hashCode()}")
        e.remove("bm_${book.url.hashCode()}")
        e.remove(bookProgressKey(book.url))
        progressCache.remove(book.url)
        e.apply()
    }

    /** 清空所有小说正文缓存（连目录和元数据一起） */
    fun clearNovelCaches() {
        NovelContentCache.clearAll()
        progressCache.clear()
        val e = sp.edit()
        sp.all.keys.filter {
            it.startsWith("c_") || it.startsWith("bm_") || it.startsWith("toc_") ||
                it.startsWith("tocu_") || it.startsWith("toc_v2_") || it.startsWith("bp_")
        }.forEach { e.remove(it) }
        e.apply()
    }

    fun loadToc(bookUrl: String): List<Chapter> {
        val v2Key = tocKey(bookUrl)
        decodeToc(sp.getString(v2Key, null))?.let {
            if (tocSane(bookUrl, it)) return it
            sp.edit().remove(v2Key).apply()
        }
        // 老版本的缓存：内容靠谱就顺手迁移过来，省得升级后离线书架被清空；
        // 不靠谱（推荐书单当章节那种）就丢掉，让它重新抓。
        val legacyKey = "toc_${bookUrl.hashCode()}"
        val legacy = decodeToc(sp.getString(legacyKey, null)) ?: return emptyList()
        return if (tocSane(bookUrl, legacy)) {
            saveToc(bookUrl, legacy)
            legacy
        } else {
            sp.edit().remove(legacyKey).apply()
            emptyList()
        }
    }

    private fun decodeToc(s: String?): List<Chapter>? {
        if (s.isNullOrBlank()) return null
        return runCatching {
            val arr = JSONArray(s)
            (0 until arr.length()).map {
                val a = arr.getJSONArray(it)
                Chapter(
                    name = a.getString(0),
                    url = a.getString(1),
                    index = it,
                    volume = if (a.length() > 2) a.optString(2) else "",
                    isVip = a.length() > 3 && a.optInt(3, 0) != 0,
                )
            }
        }.getOrNull()
    }

    /**
     * 目录是否像话：章节地址不能跟书籍页长一个样，也不能是站内投票/书架/登录等动作链接。
     * 「书页 -> /b/123/，章节 -> /b/456/」这种就是把推荐书单当章节了，
     * 打开当然看到的是别的书的简介。数字统一抹成 N 再比形态。
     */
    internal fun tocSane(bookUrl: String, chapters: List<Chapter>): Boolean {
        if (chapters.isEmpty()) return false
        if (BookRepo.hasPoisonedTocEntries(chapters)) return false
        val bookShape = shapeOf(bookUrl)
        if (bookShape.isBlank()) return true
        val same = chapters.count { shapeOf(it.url) == bookShape }
        return same * 2 < chapters.size
    }

    private fun shapeOf(url: String): String = runCatching {
        java.net.URI(url).path.orEmpty().replace(Regex("\\d+"), "N").lowercase()
    }.getOrDefault("")

    // ── 正文两级缓存（L1 内存 LRU 50章 + L2 磁盘 TTL 24h + 容量上限） ──
    fun saveContent(url: String, text: String, sourceId: String = "") {
        if (text.isBlank() || BookRepo.isTranscodeOrPiracyError(text)) return
        NovelContentCache.put(sourceId, url, text)
        sp.edit().remove("c_${url.hashCode()}").apply()
    }

    fun loadContent(url: String, sourceId: String = ""): String? {
        val cached = NovelContentCache.get(sourceId, url)
        if (cached != null) return cached
        val legacy = sp.getString("c_${url.hashCode()}", null)
        if (!legacy.isNullOrBlank()) {
            NovelContentCache.put(sourceId, url, legacy)
            return legacy
        }
        return null
    }

    /**
     * 这本书本地存了多少章正文（离线能直接读的章数）。
     * 目录都没存过 = 从来没打开过这本书，正文自然也没有。
     */
    fun cachedChaptersOf(book: Book): Int {
        val chs = loadToc(book.url)
        if (chs.isEmpty()) return 0
        return chs.count { loadContent(it.url, book.sourceId) != null }
    }
}
