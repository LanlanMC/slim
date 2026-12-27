package com.storm.shijuan.data.source.novel

import com.storm.shijuan.data.model.Chapter


internal object BookRepoTocUtils {
    private val DIGITS_RUN_REGEX = Regex("\\d+")
    private val WHITESPACE_SINGLE_REGEX = Regex("\\s")
    private val WHITESPACE_MULTI_REGEX = Regex("\\s+")
    private val NEXT_PAGE_URL_REGEX = Regex("[_\\-/]\\d+(_\\d+)?\\.html?$")

    /** 识别盗版转码失败、广告推销、防盗占位等伪正文 */
    fun isTranscodeOrPiracyError(text: String): Boolean {
        if (text.isBlank()) return false
        val lower = text.lowercase()
        return text.contains("转码失败") ||
            text.contains("换源切换源站阅读") ||
            text.contains("前往源网站进行阅读") ||
            text.contains("防盗采集") ||
            text.contains("内容正在手打中") ||
            text.contains("防采集系统") ||
            lower.contains("<h1>welcome</h1>") ||
            lower.contains("welcome to nginx")
    }

    /** 软错误页识别（源站 HTTP 200 但内容是报错/空壳/下架/转码失败） */
    fun isSoftError(body: String): Boolean {
        if (body.isBlank()) return false
        val lower = body.lowercase()
        return body.contains("您访问的页面暂时无法访问") || body.contains("页面找不到了") ||
            body.contains("页面不存在") || body.contains("系统繁忙") || body.contains("访问过于频繁") ||
            body.contains("暂时无法访问哦") || body.contains("本书已下架") || body.contains("因版权问题") ||
            body.contains("文章不存在") || isTranscodeOrPiracyError(body) ||
            lower.contains("just a moment") || lower.contains("cf-browser-verification")
    }

    /** 正文 */

    /** 是否是源站版权下架提示页 */
    fun isTakenDownPage(doc: org.jsoup.nodes.Document, text: String = ""): Boolean {
        val full = (doc.title() + " " + (doc.body()?.text().orEmpty()) + " " + doc.html() + " " + text).lowercase()
        return listOf("已下架", "已被下架", "已被删除", "已被刪除", "已被屏蔽", "已被封禁", "下架处理", "停止提供", "版权原因", "因版权", "版权问题", "不再提供", "不再提供该小说", "暂时下架", "内容已被删除", "作品已被下架", "停止在线阅读").any { full.contains(it) }
    }

    /** 源站自己吐的出错页（不是我们解析失败），提示要说准，别让人以为软件坏了 */
    internal fun isErrorPage(doc: org.jsoup.nodes.Document): Boolean {
        val t = runCatching { doc.title() }.getOrDefault("")
        if (t.contains("出错") || t.contains("无法访问") || t.contains("页面找不到") || t.contains("404")) return true
        val body = runCatching { doc.body()?.text().orEmpty() }.getOrDefault("")
        return isSoftError(body) || body.contains("出错啦")
    }

    /** 地址形态：数字统一抹成 N。/b/785881/ 和 /b/142354/ 是同形，/c/9958959/ 不是 */
    internal fun shapeOf(url: String): String = runCatching {
        java.net.URI(url).path.orEmpty().replace(DIGITS_RUN_REGEX, "N").lowercase()
    }.getOrDefault("")

    private val POISON_TOC_URL_TOKENS = listOf(
        "uservote.php",
        "addbookcase.php",
        "bookcase.php",
        "login.php",
        "register.php",
        "reviews.php",
        "search.php",
        "modules/article/",
        "javascript:",
    )

    private val POISON_TOC_LABEL_TOKENS = listOf(
        "推一下",
        "加入书架",
        "投票",
        "收藏",
        "书评",
        "报错",
        "登录",
        "注册",
    )

    private val POISON_LABEL_STRIP_REGEX = Regex("[\\s!！?？\\[\\]【】()（）·:：]+")

    internal fun isPoisonedTocChapter(chapter: Chapter): Boolean {
        val u = chapter.url.trim().lowercase()
        if (u.isEmpty() || POISON_TOC_URL_TOKENS.any { u.contains(it) }) return true
        val cleanedName = chapter.name.replace(POISON_LABEL_STRIP_REGEX, "")
        if (cleanedName.isNotEmpty() && cleanedName.length <= 10 && !cleanedName.startsWith("第")) {
            if (POISON_TOC_LABEL_TOKENS.any { cleanedName.contains(it) }) return true
        }
        return false
    }

    internal fun hasPoisonedTocEntries(chapters: List<Chapter>): Boolean {
        if (chapters.isEmpty()) return true
        val poisoned = chapters.count { isPoisonedTocChapter(it) }
        if (poisoned == 0) return false
        return chapters.size < 15 || poisoned * 4 >= chapters.size
    }

    /**
     * 目录真不真：章节地址不能和书籍页同形，也不能包含站内投票/书架/登录等非章节操作链接。
     * 兜底识别在书页上跑时，最容易把「猜你喜欢」或「推一下! / 加入书架」按钮当章节，
     * 结果目录只有几条，点进去看到的是别人的简介或报错页。
     */
    fun tocLooksReal(bookUrl: String, chapters: List<Chapter>): Boolean {
        if (chapters.isEmpty()) return false
        if (hasPoisonedTocEntries(chapters)) return false
        // 章节名大量重复 = 抓到的是站点导航/栏目菜单（「手机小说」「全部小说」这类），不是章节
        val distinct = chapters.map { it.name }.distinct().size
        if (chapters.size >= 8 && distinct * 3 < chapters.size) return false
        if (chapters.size >= 15) return true
        val bookShape = shapeOf(bookUrl)
        if (bookShape.isBlank()) return true
        val same = chapters.count { shapeOf(it.url) == bookShape }
        return same * 2 < chapters.size
    }

    private val TOC_SELECTORS = listOf(
        "#list dl dd a", "#list dd a", "dl dd a", "#chapterlist a", "#chapter-list a",
        "#list-chapterAll a", ".listmain a", "#catalog a", ".catalog a", "ul.catalogul a",
        "#vol_1 a", ".volume a", ".dirlist a", ".chapter a", ".section-list a",
        ".book_list a", "#booklist a", "#newlist a", "#content table td a",
        ".module-row-text", ".chapter-list a", ".mulu_list a", "a[href*=chapter]",
        "a[href*=/read/]", "dd a[href$='.html']", ".list-chapter a",
    )

    internal fun guessToc(doc: org.jsoup.nodes.Document, pageUrl: String): List<Chapter> {
        var best: List<Pair<String, String>> = emptyList()
        var bestScore = 0
        for (sel in TOC_SELECTORS) {
            val anchors = runCatching { doc.select(sel) }.getOrDefault(emptyList())
            if (anchors.size < 2) continue
            val items = anchors.mapNotNull { el ->
                val target = if (el.tagName().equals("a", true)) el else el.selectFirst("a") ?: el
                val name = target.text().replace(WHITESPACE_MULTI_REGEX, " ").trim()
                val href = target.attr("href").ifBlank { target.attr("data-href") }.trim()
                if (name.isEmpty() || href.isEmpty()) return@mapNotNull null
                if (href.startsWith("#") || href.startsWith("javascript")) return@mapNotNull null
                val abs = Rules.absUrl(pageUrl, href)
                if (!abs.startsWith("http") || abs == pageUrl) return@mapNotNull null
                name to abs
            }.distinctBy { it.second }
            if (items.size < 2) continue
            var score = items.size
            if (sel.contains("chapter") || sel.contains("catalog") || sel.contains("volume") ||
                sel.contains("list") || sel.contains("read") || sel.contains("mulu")
            ) score += 8
            if (items.size > 400) score -= 60      // 整站链接堆，不是目录
            if (score > bestScore) { bestScore = score; best = items }
        }
        return best.mapIndexed { i, (n, u) -> Chapter(n, u, i) }
    }

    private val CONTENT_SELECTORS = listOf(
        "div.yuedu.Content_Frame > div", ".Content_Frame > div", ".yuedu [style*=\"text-indent\"]",
        "[style*=\"text-indent\"]", ".yuedu",
        "#content", "#chaptercontent", "#acontent", "#booktext", "#txtContent",
        "#nr1", "#nr", "#mlfy_main_text", "#zjny", "#contentbox", "#booktxt",
        "#htmlContent", "#chapter-content", "#article-content", "#BookText",
        ".read-content", ".article-content", ".readbox .content", ".showtxt",
        ".yd_text2", ".content", ".text", "article",
    )

    internal fun guessContent(doc: org.jsoup.nodes.Document): String {
        var bestHtml = ""
        var bestLen = 0
        for (sel in CONTENT_SELECTORS) {
            val el = runCatching { doc.selectFirst(sel) }.getOrNull() ?: continue
            val len = el.text().replace(WHITESPACE_SINGLE_REGEX, "").length
            if (len >= 180 && len > bestLen) { bestLen = len; bestHtml = el.html() }
        }
        if (bestHtml.isNotBlank()) return bestHtml
        return Rules.autoContent(doc)
    }

    /** 书源体检：支持 probeKeyword、probeUrl 与 probeMode */
}
