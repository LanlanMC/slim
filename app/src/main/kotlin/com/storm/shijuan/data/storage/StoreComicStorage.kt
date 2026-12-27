package com.storm.shijuan.data.storage

import android.content.SharedPreferences
import com.storm.shijuan.data.model.ComicRecord
import com.storm.shijuan.data.source.comic.Comic
import com.storm.shijuan.data.source.comic.ComicHit
import com.storm.shijuan.data.source.comic.ComicRepo
import com.storm.shijuan.data.sync.DeletedEntry
import com.storm.shijuan.data.sync.TombstoneStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap


internal class StoreComicStorage(
    private val sp: SharedPreferences,
    private val tombstoneStore: TombstoneStore,
    private val comicChapterPageCache: ConcurrentHashMap<String, LinkedHashMap<Int, Int>>,
    private val notifyShelfChanged: () -> Unit,
) {
    fun comicShelf(): List<Comic> {
        val s = sp.getString("comic_shelf_v1", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(s)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> Comic.from(o) } }
        }.getOrDefault(emptyList()).filter { it.sourceId != "jm" }
    }

    fun saveComicShelf(items: List<Comic>) {
        val arr = JSONArray()
        items.filter { it.sourceId != "jm" }.forEach { arr.put(it.toJson()) }
        sp.edit().putString("comic_shelf_v1", arr.toString()).apply()
        notifyShelfChanged()
    }

    fun inComicShelf(comic: Comic): Boolean =
        comic.sourceId != "jm" && comicShelf().any { it.url == comic.url && it.sourceId == comic.sourceId }

    fun addComicToShelf(comic: Comic): List<Comic> {
        if (comic.sourceId == "jm") return comicShelf()
        val list = comicShelf().toMutableList()
        if (list.none { it.url == comic.url && it.sourceId == comic.sourceId }) list.add(0, comic)
        tombstoneStore.markRestored(DeletedEntry.TYPE_COMIC, DeletedEntry.comicEntityId(comic.sourceId, comic.url))
        saveComicShelf(list)
        return list
    }

    fun removeComicFromShelf(comic: Comic): List<Comic> {
        val list = comicShelf().filterNot { it.url == comic.url && it.sourceId == comic.sourceId }
        tombstoneStore.recordDeletion(DeletedEntry.TYPE_COMIC, DeletedEntry.comicEntityId(comic.sourceId, comic.url))
        saveComicShelf(list)
        return list
    }

    // ── 漫画热门榜单本地缓存（秒开） ──
    fun cachedComicHits(): List<ComicHit> {
        val s = sp.getString("comic_hot_hits_v2", null) ?: sp.getString("comic_hot_hits_v1", null) ?: return emptyList()
        val validIds = ComicRepo.sources.map { it.id }.toSet()
        return runCatching {
            val arr = JSONArray(s)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val sid = o.optString("sourceId")
                if (sid !in validIds) return@mapNotNull null
                val sname = o.optString("sourceName")
                val carr = o.optJSONArray("list") ?: JSONArray()
                val clist = (0 until carr.length()).mapNotNull { j ->
                    carr.optJSONObject(j)?.let { Comic.from(it) }
                }
                if (clist.isEmpty()) null else ComicHit(sid, sname, clist, true, 0)
            }
        }.getOrDefault(emptyList())
    }

    fun saveComicHits(hits: List<ComicHit>) {
        runCatching {
            val validIds = ComicRepo.sources.map { it.id }.toSet()
            val arr = JSONArray()
            hits.filter { it.ok && it.list.isNotEmpty() && it.sourceId in validIds }.forEach { h ->
                val ho = JSONObject()
                ho.put("sourceId", h.sourceId)
                ho.put("sourceName", h.sourceName)
                val carr = JSONArray()
                h.list.take(30).forEach { carr.put(it.toJson()) }
                ho.put("list", carr)
                arr.put(ho)
            }
            sp.edit().putString("comic_hot_hits_v2", arr.toString()).apply()
        }
    }

    // ── 漫画阅读设置 ──
    /** scroll = 上下滚动；page = 左右翻页（章内） */
    fun comicMode(): String = sp.getString("comic_mode", "page") ?: "page"

    fun setComicMode(mode: String) {
        sp.edit().putString("comic_mode", mode).apply()
    }

    /** 是否允许双指缩放 / 双击放大 */
    fun comicZoom(): Boolean = sp.getBoolean("comic_zoom", true)

    fun setComicZoom(on: Boolean) {
        sp.edit().putBoolean("comic_zoom", on).apply()
    }

    // ── 漫画缓存任务（下载进度持久化，App 重开还在） ──
    fun loadDownloadTasks(): String? = sp.getString("comic_downloads_v1", null)

    fun saveDownloadTasks(json: String) {
        sp.edit().putString("comic_downloads_v1", json).apply()
    }

    fun loadNovelDownloadTasks(): String? = sp.getString("novel_download_tasks_v1", null)

    fun saveNovelDownloadTasks(json: String) {
        sp.edit().putString("novel_download_tasks_v1", json).apply()
    }

    // ── 漫画记忆 ──
    fun comicRecords(): List<ComicRecord> = ComicRecord.listFrom(sp.getString("comic_records", null))

    fun comicRecordOf(comic: Comic): ComicRecord? =
        comicRecords().firstOrNull { it.comic.url == comic.url }

    private fun comicChapterPagesKey(comicUrl: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(comicUrl.toByteArray(Charsets.UTF_8))
        return "cp_" + bytes.joinToString("") { "%02x".format(it) }
    }

    @Synchronized
    fun saveComicChapterPage(comicUrl: String, chapterIndex: Int, pageIndex: Int) {
        if (comicUrl.isBlank()) return
        val map = comicChapterPageCache.getOrPut(comicUrl) {
            val raw = sp.getString(comicChapterPagesKey(comicUrl), null).orEmpty()
            LinkedHashMap<Int, Int>().apply {
                for (entry in raw.split(';')) {
                    val kv = entry.split(':')
                    if (kv.size >= 2) {
                        val ch = kv[0].toIntOrNull() ?: continue
                        val p = kv[1].toIntOrNull() ?: 0
                        put(ch, p)
                    }
                }
            }
        }
        map.remove(chapterIndex)
        map[chapterIndex] = pageIndex.coerceAtLeast(0)
        while (map.size > 20) {
            val eldest = map.keys.firstOrNull() ?: break
            map.remove(eldest)
        }
        val encoded = map.entries.joinToString(";") { (ch, p) -> "$ch:$p" }
        sp.edit().putString(comicChapterPagesKey(comicUrl), encoded).apply()
    }

    @Synchronized
    fun loadComicChapterPage(comicUrl: String, chapterIndex: Int): Int {
        if (comicUrl.isBlank()) return 0
        val map = comicChapterPageCache.getOrPut(comicUrl) {
            val raw = sp.getString(comicChapterPagesKey(comicUrl), null).orEmpty()
            LinkedHashMap<Int, Int>().apply {
                for (entry in raw.split(';')) {
                    val kv = entry.split(':')
                    if (kv.size >= 2) {
                        val ch = kv[0].toIntOrNull() ?: continue
                        val p = kv[1].toIntOrNull() ?: 0
                        put(ch, p)
                    }
                }
            }
        }
        return map[chapterIndex] ?: 0
    }

    fun putComicRecord(comic: Comic, chapterIndex: Int, chapterName: String, pageIndex: Int = 0) {
        saveComicChapterPage(comic.url, chapterIndex, pageIndex)
        val list = comicRecords().toMutableList()
        val idx = list.indexOfFirst { it.comic.url == comic.url }
        val rec = ComicRecord(comic, chapterIndex, chapterName, pageIndex, System.currentTimeMillis())
        if (idx >= 0) list[idx] = rec else list.add(0, rec)
        val sorted = list.sortedByDescending { it.lastReadAt }.take(40)
        sp.edit().putString("comic_records", ComicRecord.listToJson(sorted)).apply()
        notifyShelfChanged()
    }

    /** 详情页拉取到最新封面/简介后，顺手刷新书架与最近在看记录里的元数据 */
    fun updateComicMetadata(updated: Comic) {
        if (updated.cover.isBlank()) return
        var changed = false
        val shelf = comicShelf().toMutableList()
        var shelfChanged = false
        for (i in shelf.indices) {
            val c = shelf[i]
            if (c.url == updated.url || (c.name == updated.name && c.sourceId == updated.sourceId)) {
                if (c.cover != updated.cover || (updated.latest.isNotBlank() && c.latest != updated.latest)) {
                    shelf[i] = c.copy(
                        cover = updated.cover,
                        author = updated.author.ifBlank { c.author },
                        intro = updated.intro.ifBlank { c.intro },
                        latest = updated.latest.ifBlank { c.latest },
                    )
                    shelfChanged = true
                    changed = true
                }
            }
        }
        if (shelfChanged) {
            val arr = JSONArray()
            shelf.filter { it.sourceId != "jm" }.forEach { arr.put(it.toJson()) }
            sp.edit().putString("comic_shelf_v1", arr.toString()).apply()
        }

        val records = comicRecords().toMutableList()
        var recChanged = false
        for (i in records.indices) {
            val r = records[i]
            if (r.comic.url == updated.url || (r.comic.name == updated.name && r.comic.sourceId == updated.sourceId)) {
                if (r.comic.cover != updated.cover) {
                    records[i] = r.copy(
                        comic = r.comic.copy(
                            cover = updated.cover,
                            author = updated.author.ifBlank { r.comic.author },
                            intro = updated.intro.ifBlank { r.comic.intro },
                            latest = updated.latest.ifBlank { r.comic.latest },
                        )
                    )
                    recChanged = true
                    changed = true
                }
            }
        }
        if (recChanged) {
            sp.edit().putString("comic_records", ComicRecord.listToJson(records)).apply()
        }
        if (changed) notifyShelfChanged()
    }
}
