package com.storm.shijuan.data.source.comic

import com.storm.shijuan.data.network.Net
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder


/**
 * 拷贝漫画（Copymanga / MangaCopy）。
 *
 * 它家反爬主要看 UA 和 region 头，接口本身是公开的 v3：
 *   /api/v3/search/comic        搜索
 *   /api/v3/comic2/{path_word}  详情
 *   /api/v3/comic/{pw}/group/default/chapters  章节
 *   /api/v3/comic/{pw}/chapter2/{uuid}         图片
 *
 * 换了几个镜像，哪个通用哪个，连不上就返回空，不影响其它源。
 */
class CopymangaSource : ComicSource {
    override val id = "copymanga"
    override val name = "拷贝漫画"

    private val defaultHosts = listOf(
        "https://api.mangacopy.com",
        "https://api.copymanga.tv",
        "https://api.copymanga.site",
        "https://api.copy-manga.com",
        "https://api.copymanga.org",
    )

    @Volatile private var dynamicHosts: List<String> = emptyList()
    @Volatile private var activeHost: String? = null
    @Volatile private var lastDiscoveryMs: Long = 0L

    private fun candidateHosts(): List<String> {
        val list = ArrayList<String>()
        activeHost?.let { list.add(it) }
        list.addAll(dynamicHosts)
        list.addAll(defaultHosts)
        return list.distinct()
    }

    private fun discoverDynamicRoutes() {
        val now = System.currentTimeMillis()
        if (now - lastDiscoveryMs < 10 * 60 * 1000L && dynamicHosts.isNotEmpty()) return
        lastDiscoveryMs = now
        val probeList = (listOfNotNull(activeHost) + defaultHosts).distinct()
        for (h in probeList) {
            val r = Net.get(
                "$h/api/v3/system/network2",
                referer = "$h/",
                headers = mapOf(
                    "region" to "1",
                    "platform" to "3",
                    "version" to "3.0.0",
                    "Accept" to "application/json",
                ),
                fast = true,
            )
            if (r.ok) {
                val o = runCatching { JSONObject(r.body) }.getOrNull() ?: continue
                if (o.optInt("code") == 200) {
                    val res = o.optJSONObject("results") ?: continue
                    val lines = res.optJSONArray("lines") ?: continue
                    val found = ArrayList<String>()
                    for (i in 0 until lines.length()) {
                        val item = lines.optJSONObject(i) ?: continue
                        val u = item.optString("url")
                        if (u.isNotBlank() && u.startsWith("http")) {
                            found.add(u.trimEnd('/'))
                        }
                    }
                    if (found.isNotEmpty()) {
                        dynamicHosts = found
                        break
                    }
                }
            }
        }
    }

    private fun api(path: String, cache: Boolean = false): JSONObject? {
        val hosts = candidateHosts()
        for (h in hosts) {
            val r = Net.get(
                h + path,
                referer = "https://www.copymanga.site/",
                headers = mapOf(
                    "region" to "1",
                    "platform" to "3",
                    "version" to "3.0.0",
                    "webp" to "1",
                    "Accept" to "application/json",
                ),
                useCache = cache,
                fast = true,
            )
            if (r.ok) {
                val o = runCatching { JSONObject(r.body) }.getOrNull() ?: continue
                if (o.optInt("code") == 200) {
                    activeHost = h
                    return o.optJSONObject("results") ?: o
                }
            }
        }
        // 如果候选线路全灭，尝试拉取动态路由
        discoverDynamicRoutes()
        for (h in dynamicHosts) {
            if (h in hosts) continue
            val r = Net.get(
                h + path,
                referer = "https://www.copymanga.site/",
                headers = mapOf(
                    "region" to "1",
                    "platform" to "3",
                    "version" to "3.0.0",
                    "webp" to "1",
                    "Accept" to "application/json",
                ),
                useCache = cache,
                fast = true,
            )
            if (r.ok) {
                val o = runCatching { JSONObject(r.body) }.getOrNull() ?: continue
                if (o.optInt("code") == 200) {
                    activeHost = h
                    return o.optJSONObject("results") ?: o
                }
            }
        }
        return null
    }

    override fun home(): List<Comic> = runCatching {
        var o = api("/api/v3/comics?ordering=-popular&limit=36&offset=0&platform=1", cache = true)
        var arr = o?.optJSONArray("list")
        if (arr == null || arr.length() == 0) {
            o = api("/api/v3/comics?ordering=-datetime_updated&limit=30&offset=0&platform=1", cache = true)
            arr = o?.optJSONArray("list")
        }
        if (arr == null) return emptyList()
        (0 until arr.length()).mapNotNull { parseComic(arr.optJSONObject(it)) }
    }.getOrDefault(emptyList())

    override fun search(keyword: String): List<Comic> {
        val kw = URLEncoder.encode(keyword, "UTF-8")
        val o = api("/api/v3/search/comic?q=$kw&limit=30&offset=0&platform=1", cache = true)
            ?: throw IllegalStateException("拷贝漫画连不上，换个源试试")
        val arr = o.optJSONArray("list") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { parseComic(arr.optJSONObject(it)) }
    }

    private fun parseComic(o: JSONObject?): Comic? {
        if (o == null) return null
        val pw = o.optString("path_word")
        if (pw.isBlank()) return null
        val authors = o.optJSONArray("author")
        val authorText = buildList {
            if (authors != null) for (i in 0 until authors.length()) {
                authors.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }.joinToString("/")
        return Comic(
            name = o.optString("name"),
            cover = o.optString("cover"),
            author = authorText,
            intro = o.optString("brief"),
            latest = "",
            url = "https://www.copymanga.site/comic/$pw",
            sourceId = id,
            sourceName = name,
            status = o.optJSONObject("status")?.optString("display_value").orEmpty(),
            pathWord = pw,
        )
    }

    override fun detail(comic: Comic): Comic {
        val pw = comic.pathWord.ifBlank { comic.url.substringAfterLast('/') }
        val o = api("/api/v3/comic2/$pw?platform=1", cache = true) ?: return comic
        val c = o.optJSONObject("comic") ?: return comic
        val authors = c.optJSONArray("author")
        val authorText = buildList {
            if (authors != null) for (i in 0 until authors.length()) {
                authors.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }.joinToString("/")
        return comic.copy(
            name = c.optString("name").ifBlank { comic.name },
            cover = c.optString("cover").ifBlank { comic.cover },
            author = authorText.ifBlank { comic.author },
            intro = c.optString("brief").ifBlank { comic.intro },
            status = c.optJSONObject("status")?.optString("display_value") ?: comic.status,
            detailed = true,
        )
    }

    override fun chapters(comic: Comic): List<ComicChapter> {
        val pw = comic.pathWord.ifBlank { comic.url.substringAfterLast('/') }
        val o = api("/api/v3/comic/$pw/group/default/chapters?limit=1000&offset=0&platform=1", cache = true)
            ?: throw IllegalStateException("拷贝漫画章节拉不到")
        val arr = o.optJSONArray("list") ?: JSONArray()
        val out = (0 until arr.length()).mapNotNull { i ->
            val c = arr.optJSONObject(i) ?: return@mapNotNull null
            val uuid = c.optString("uuid")
            if (uuid.isBlank()) return@mapNotNull null
            ComicChapter(
                name = c.optString("name").ifBlank { "第 ${i + 1} 话" },
                url = uuid,
                index = i,
                sourceId = id,
            )
        }
        return out
    }

    override fun pages(comic: Comic, chapter: ComicChapter): ComicPages {
        val pw = comic.pathWord.ifBlank { comic.url.substringAfterLast('/') }
        val o = api("/api/v3/comic/$pw/chapter2/${chapter.url}?platform=1")
            ?: throw IllegalStateException("这一话的图拉不到")
        val words = o.optJSONArray("words") ?: JSONArray()
        val imgs = (0 until words.length()).mapNotNull { i ->
            words.optJSONObject(i)?.optString("url")?.takeIf { it.isNotBlank() }
        }
        if (imgs.isEmpty()) throw IllegalStateException("这一话没解出图片")
        return ComicPages(chapter.name, imgs, "https://www.copymanga.site/", headers())
    }

    override fun headers(): Map<String, String> = mapOf(
        "Referer" to "https://www.mangacopy.com/",
        "User-Agent" to "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36",
    )
}

/* ─────────────────────── 栗子漫画 ─────────────────────── */

