package com.storm.shijuan.data.source.comic

import com.storm.shijuan.data.network.Net
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit


/**
 * 动漫屋 / 漫画人 是同一套模板，页面结构完全一致：
 * 搜索页、详情页（detail-main-*）、章节列表（chapteritem）、
 * 章节页把图片地址塞在 eval(function(p,a,c,k,e,d)) 打包壳里，靠 JsPacker 本地解。
 *
 * 所以这里用一个类、两个实例，加第三个同类站点只要再配一行。
 */
class Dm5FamilySource(
    override val id: String,
    override val name: String,
    private val base: String,
    /** HTML 搜索页模板（JSON 接口挂了才用） */
    private val searchPath: String,
    /** 首页 / 榜单页 */
    private val homePath: String = "",
    /** 列表页模板：dm5（动漫屋 / 漫画人）用 <li>，漫画 BZ 用 manga-i-list-item */
    private val listStyle: String = "dm5",
    /** JSON 搜索接口，这一类站点共用；留空就只走 HTML */
    private val jsonSearchPath: String = "/search.ashx",
    /** 备用域名：主域名在部分地区解析不到 / 被拦，就挨个换 */
    private val altBases: List<String> = emptyList(),
) : ComicSource {

    /** 所有可用域名，主域名排第一 */
    private val bases: List<String> = (listOf(base) + altBases).distinct()

    /** 当前用得通的那个域名，成功后记住，后面直接走它 */
    @Volatile
    private var liveBase: String = base

    private val origin: String get() = liveBase

    /** 依次试域名，谁通用谁 */
    private fun fetch(path: String, referer: String = "", fast: Boolean = false): Net.Resp {
        val order = listOf(liveBase) + bases.filter { it != liveBase }
        var last = Net.Resp(false, 0, "", "网络不通")
        for (b in order) {
            val r = Net.get(b + path, referer = referer.ifBlank { "$b/" }, useCache = true, fast = fast)
            if (r.ok) { liveBase = b; return r }
            last = r
        }
        return last
    }

    /** 详情 / 章节这类页面地址，只取路径部分，域名用当前能用的那个 */
    private fun pathOf(url: String): String =
        Regex("""^https?://[^/]+(/.*)$""").find(url)?.groupValues?.get(1) ?: url

    /** 搜索结果里补封面的上限：限制并发，避免霸占网络带宽 */
    private val coverFillLimit = 10

    override fun home(): List<Comic> {
        val paths = buildList {
            if (homePath.isNotBlank()) add(homePath)
            add(if (listStyle == "bz") "/manga-list/" else "/manhua-list/")
        }
        for (p in paths) {
            val r = fetch(p, fast = true)
            if (!r.ok) continue
            val out = parseListPage(r.body)
            if (out.isNotEmpty()) return out
        }
        return emptyList()
    }

    /**
     * 搜索走 JSON 接口 search.ashx。
     *
     * 以前是抓搜索页 HTML，那几个站点的页面里塞满了前端框架的英文单词
     * （list / original / jpkr 之类），正则一松就把它们当书名抓出来了，
     * 出来一堆垃圾条目。接口返回的是干净 JSON，字段就四个：
     * Title / Url / LastPartName / LastPartUrl。
     */
    override fun search(keyword: String): List<Comic> {
        val kw = URLEncoder.encode(keyword, "UTF-8")
        if (jsonSearchPath.isNotBlank()) {
            val r = fetch("$jsonSearchPath?t=$kw&language=1&isremovehtml=1", fast = true)
            // 接口本身都打不开：直接报错，别再去抓搜索页重复等一轮超时
            if (!r.ok) {
                throw IllegalStateException(
                    Net.friendlyError(IllegalStateException(r.error.ifBlank { "HTTP ${r.code}" })),
                )
            }
            val arr = runCatching { JSONArray(r.body.trim()) }.getOrNull()
            if (arr != null && arr.length() > 0) {
                val out = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val title = o.optString("Title").trim()
                    val url = o.optString("Url").trim()
                    if (title.isBlank() || url.isBlank()) return@mapNotNull null
                    val latest = o.optString("LastPartName").trim()
                    Comic(
                        name = title,
                        url = abs(url.trimEnd('/')),
                        latest = if (latest == "暂无章节") "" else latest,
                        sourceId = id,
                        sourceName = name,
                    )
                }.distinctBy { it.url }
                if (out.isNotEmpty()) return out
            }
        }
        // 接口没这个关键词（或这个站没接口），退回抓搜索页
        val r = fetch(searchPath.replace("{kw}", kw), fast = true)
        if (!r.ok) {
            throw IllegalStateException(
                Net.friendlyError(IllegalStateException(r.error.ifBlank { "HTTP ${r.code}" })),
            )
        }
        return parseListPage(r.body)
    }

    override fun detail(comic: Comic): Comic {
        val r = fetch(pathOf(comic.url))
        if (!r.ok) return comic
        val s = r.body
        val name = TITLE.find(s)?.groupValues?.get(1)?.trim().orEmpty()
            .ifBlank {
                TITLE_TAG.find(s)?.groupValues?.get(1)?.trim()
                    ?.removeSuffix("漫畫")?.removeSuffix("漫画")?.trim().orEmpty()
            }
            .ifBlank { comic.name }
        val cover = COVER.find(s)?.groupValues?.get(1)?.trim().orEmpty()
            .ifBlank { COVER_BZ.find(s)?.groupValues?.get(1)?.trim().orEmpty() }
            .ifBlank { srcNear(s, "detail-main-cover") }
            .ifBlank { comic.cover }
        val author = AUTHOR.find(s)?.groupValues?.get(1)?.trim().orEmpty()
        val intro = INTRO.find(s)?.groupValues?.get(1)?.trim().orEmpty()
            .ifBlank { DESC.find(s)?.groupValues?.get(1)?.trim().orEmpty() }
        val latest = LATEST.find(s)?.groupValues?.get(1)?.trim().orEmpty()
        val status = STATUS.findAll(s).mapNotNull { m ->
            (m.groupValues.getOrNull(1) ?: "").ifBlank { m.groupValues.getOrNull(2) ?: "" }.trim()
        }.firstOrNull { it.isNotBlank() }.orEmpty()
        return comic.copy(
            name = name,
            cover = abs(cover),
            author = author.ifBlank { comic.author },
            intro = intro.ifBlank { comic.intro },
            latest = latest.ifBlank { comic.latest },
            status = status.ifBlank { comic.status },
            detailed = true,
        )
    }

    override fun chapters(comic: Comic): List<ComicChapter> {
        val r = fetch(pathOf(comic.url), referer = "$origin/")
        if (!r.ok) {
            throw IllegalStateException(
                Net.friendlyError(IllegalStateException(r.error.ifBlank { "HTTP ${r.code}" })),
            )
        }
        val body = r.body
        // 关键防护：限定在真正的章节目录容器内解析，坚决不扫页面底部的「相关推荐/热门排行/猜你喜欢」
        // 避免其它推荐漫画的「最新第X话」被误当成当前漫画的话数混入
        val container = Regex(
            """<(?:div|ul)[^>]+(?:class|id)="[^"]*detail-list-select[^"]*"[^>]*>([\s\S]*?)(?:<div class="detail-list-comment"|<div class="detail-fix-bottom"|<div id="comment|<footer)""",
            RegexOption.IGNORE_CASE,
        ).find(body)?.groupValues?.get(1)
            ?: Regex(
                """<div[^>]*class="[^"]*detail-list-2[^"]*"[^>]*>([\s\S]*?)</div>\s*(?:<div class="detail-list-comment"|<div id="comment|<footer)""",
                RegexOption.IGNORE_CASE,
            ).find(body)?.groupValues?.get(1)
            ?: Regex("""<(?:div|ul)[^>]+(?:id|class)="[^"]*detail-list-select[^"]*"[^>]*>([\s\S]*?)</(?:div|ul)>""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)
            ?: Regex("""<div[^>]*id="chapterlistload"[^>]*>([\s\S]*?)</div>\s*<div""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)
            ?: Regex("""<div[^>]*class="[^"]*(?:detail-list-1|detail-list-item)[^"]*"[^>]*>([\s\S]*?)</div>\s*<footer""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)

        val targetHtml = container ?: body

        val list = CHAP.findAll(targetHtml).mapNotNull { m ->
            val attrs = m.groupValues[1]
            val href = m.groupValues[2]
            val inner = m.groupValues[3]
            var title = stripTags(inner).trim()
            val digitOnly = title.matches(Regex("""\d{1,5}"""))
            // 严格的章节判定：必须明确带 chapteritem、detail-list-2-info、detail-list-item、detail-list-title
            // 若在章节容器内或链接为明确的 /m123/ /t123/ 章节路径且标题含话/章/回/卷/纯数字也放行
            val isExplicitItem = attrs.contains("chapteritem") ||
                inner.contains("detail-list-2-info") ||
                inner.contains("detail-list-item") ||
                attrs.contains("detail-list-title")
            val hasChapterTitle = digitOnly || title.contains("话") || title.contains("章") || title.contains("回") || title.contains("卷") || title.contains("番外")
            val isRecommendBadge = title.startsWith("最新 ") || title.startsWith("完结 ")
            val isItem = if (container != null) {
                (isExplicitItem || hasChapterTitle) && (!isRecommendBadge || isExplicitItem)
            } else {
                // 如果页面没有章节目录容器（如版权屏蔽页），绝不扫描底部相关推荐链接，以便触发跨源自动切换
                isExplicitItem
            }
            if (!isItem) return@mapNotNull null
            if (digitOnly) title = "第${title}话"
            if (title.isBlank()) title = TITLE_ATTR.find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
            ComicChapter(
                name = title.ifBlank { href.trim('/') },
                url = abs(href),
                index = 0,
                sourceId = id,
            )
        }.distinctBy { it.url }.toList()

        if (list.isEmpty()) {
            throw IllegalStateException("该漫画在源站已下架或暂无章节，请切换其他漫画源")
        }
        return ComicRepo.normalizeChapters(list).mapIndexed { i, c -> c.copy(index = i) }
    }

    override fun pages(comic: Comic, chapter: ComicChapter): ComicPages {
        val chapterUrl = abs(chapter.url)
        var r = fetch(pathOf(chapter.url))
        if (!r.ok) {
            // 自动重试一次：移动端网络抖动或 DNS 偶发抖动直接重连
            Thread.sleep(350)
            r = fetch(pathOf(chapter.url))
        }
        if (!r.ok) {
            throw IllegalStateException(
                Net.friendlyError(IllegalStateException(r.error.ifBlank { "HTTP ${r.code}" })),
            )
        }
        var imgs = JsPacker.imagesFromHtml(r.body)
        if (imgs.isEmpty()) {
            Thread.sleep(350)
            r = fetch(pathOf(chapter.url))
            if (r.ok) imgs = JsPacker.imagesFromHtml(r.body)
        }
        if (imgs.isEmpty()) {
            val bodyText = r.body
            val isPaid = bodyText.contains("付费后阅读") || bodyText.contains("购买章节") || bodyText.contains("购买后") || bodyText.contains("需购买")
            val isTakenDown = bodyText.contains("已下架") || bodyText.contains("版权")
            val msg = when {
                isPaid -> "该话在「$name」需付费购买，请切换其他漫画源（如包子漫画/漫画柜）"
                isTakenDown -> "该话在「$name」已下架或版权受限，请切换其他漫画源"
                else -> "这一话没解出图片，可能要先在浏览器里看"
            }
            throw IllegalStateException(msg)
        }
        return ComicPages(chapter.name, imgs, chapterUrl, headers(chapterUrl))
    }

    /**
     * 搜索结果本身不带封面，这里并行去详情页把封面捞回来。
     * 只补前 12 个，剩下的保持占位图，靠用户点进去看详情。
     */
    override fun fillCovers(list: List<Comic>): List<Comic> {
        val need = list.withIndex().filter { it.value.cover.isBlank() }.take(coverFillLimit)
        if (need.isEmpty()) return list
        val out = list.toMutableList()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = need.map { (idx, c) -> idx to pool.submit(Callable { c to detail(c) }) }
            for ((idx, f) in jobs) {
                val got = runCatching { f.get(15, TimeUnit.SECONDS) }.getOrNull() ?: continue
                if (got.second.cover.isNotBlank()) out[idx] = got.second
            }
        } finally {
            pool.shutdownNow()
        }
        return out
    }

    fun headers(referer: String = "$origin/"): Map<String, String> = mapOf(
        "Referer" to referer.ifBlank { "$origin/" },
        "User-Agent" to "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36",
    )

    override fun headers(): Map<String, String> = headers("$origin/")

    // ── 解析 ──

    private fun parseListPage(html: String): List<Comic> =
        if (listStyle == "bz") parseBzList(html) else parseDm5List(html)

    private fun parseDm5List(html: String): List<Comic> {
        val out = ArrayList<Comic>(40)
        val seen = HashSet<String>()
        for (part in html.split("<li")) {
            val block = part.take(1400)
            val href = HREF_COMIC.find(block)?.groupValues?.get(1) ?: continue
            if (!seen.add(href)) continue
            val cover = IMG_SRC.find(block)?.groupValues?.get(1).orEmpty()
            val title = (DM5_TITLE.find(block) ?: BZ_TITLE.find(block) ?: ANY_TITLE.find(block))
                ?.groupValues?.get(1)?.trim().orEmpty()
            if (title.isBlank()) continue
            val latest = LATEST_TIP.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            out.add(
                Comic(
                    name = title,
                    cover = abs(cover),
                    url = abs(href.trimEnd('/')),
                    latest = latest,
                    sourceId = id,
                    sourceName = name,
                ),
            )
        }
        return out
    }

    private fun parseBzList(html: String): List<Comic> {
        val out = ArrayList<Comic>(40)
        val seen = HashSet<String>()
        for (part in html.split("class=\"manga-i-list-item\"").drop(1)) {
            val block = part.take(1600)
            val href = BZ_HREF.find(block)?.groupValues?.get(1) ?: continue
            if (!seen.add(href)) continue
            val cover = IMG_SRC.find(block)?.groupValues?.get(1).orEmpty()
            val title = BZ_TITLE.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            val sub = BZ_SUB.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            if (title.isBlank()) continue
            out.add(
                Comic(
                    name = title,
                    cover = abs(cover),
                    url = abs(href.trimEnd('/')),
                    intro = sub,
                    sourceId = id,
                    sourceName = name,
                ),
            )
        }
        return out
    }

    private fun srcNear(html: String, marker: String, window: Int = 220): String {
        val i = html.indexOf(marker)
        if (i < 0) return ""
        val seg = html.substring(maxOf(0, i - window), minOf(html.length, i + marker.length + window))
        return IMG_SRC.find(seg)?.groupValues?.get(1)?.trim().orEmpty()
    }

    private fun stripTags(s: String): String =
        s.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ")

    private fun abs(path: String): String = when {
        path.isBlank() -> ""
        path.startsWith("http") -> path
        path.startsWith("//") -> "https:$path"
        path.startsWith("/") -> origin + path
        else -> "$origin/$path"
    }

    private val IMG_SRC = Regex("""<img[^>]+(?:src|data-src|data-original)="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val HREF_COMIC = Regex("""href="(/(?:manhua-?[\w\-]+|\d+bz)/)(?:\?[^"]*)?""")
    private val BZ_HREF = Regex("""href="(/[\w\-]+/)"""")
    private val DM5_TITLE = Regex("""manga-list-2-title"[^>]*>\s*<a[^>]*>([^<]+)<""")
    private val BZ_TITLE = Regex("""manga-i-list-title"[^>]*>([^<]+)<""")
    private val ANY_TITLE = Regex("""title="([^"]+)"""")
    private val LATEST_TIP = Regex("""manga-list-2-tip"[^>]*>\s*<a[^>]*>([^<]+)<""")
    private val BZ_SUB = Regex("""manga-i-list-subtitle"[^>]*>([^<]+)<""")

    private val CHAP = Regex(
        """<a\s+([^>]*?href=["']?(/(?:[mt]\d+|(?:ch|vol|sp)[\d.]+-\d+|other\d+)/?)["']?[^>]*)>([\s\S]{0,1500}?)</a>""",
        RegexOption.IGNORE_CASE,
    )
    private val TITLE_ATTR = Regex("""title="([^"]*)"""")

    private val TITLE = Regex("""detail-main-info-title">([^<]*)<""")
    private val TITLE_TAG = Regex("""<title>\s*([^<_（(]+)""")
    private val COVER = Regex("""detail-main-cover"><img[^>]*src="([^"]+)"""")
    private val COVER_BZ = Regex("""<img[^>]+src="([^"]+)"[^>]*class="detail-bar-(?:bg|img)"""")
    private val AUTHOR = Regex("""detail-main-info-author">\s*作者[：:]\s*<a[^>]*>([^<]*)<""")
    private val INTRO = Regex("""class="detail-desc"\s*>([^<]*)<""")
    private val DESC = Regex("""<meta[^>]+name="[Dd]escription"[^>]+content="([^"]{0,400})"""")
    private val LATEST = Regex("""detail-list-title-2"[^>]*>([^<]*)<""")
    private val STATUS = Regex("""detail-list-title-1">([^<]*)<|detail-list-left">([^<]*)<""")
}

/* ─────────────────────── 拷贝漫画 ─────────────────────── */

