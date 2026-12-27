package com.storm.shijuan.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.storm.shijuan.data.model.Chapter
import com.storm.shijuan.data.model.Toc
import com.storm.shijuan.data.source.novel.BuiltinSourceVault
import com.storm.shijuan.data.source.novel.Rules
import com.storm.shijuan.data.source.novel.Wenku8Direct
import com.storm.shijuan.data.source.novel.Wenku8Relay

class Wenku8RelayAndSuduguTest {

    @After
    fun tearDown() {
        Wenku8Relay.clearTocCache()
        Wenku8Relay.clockMs = { System.currentTimeMillis() }
    }

    @Test
    fun extractAidAndCid_supportsTxtAndNumericChapterIds() {
        assertEquals(
            2883 to "txt_0",
            Wenku8Relay.extractAidAndCid("https://www.wenku8.cc/novel/2/2883/txt_0.htm"),
        )
        assertEquals(
            2883 to "115098",
            Wenku8Relay.extractAidAndCid("https://www.wenku8.cc/novel/2/2883/115098.htm"),
        )
        assertEquals(
            2883 to "txt_12",
            Wenku8Relay.extractAidAndCid("https://wenku8-proxy.us.ci/v1/chapter?aid=2883&cid=txt_12"),
        )
        assertNull(Wenku8Relay.extractAidAndCid("https://www.wenku8.cc/novel/2/2883/index.htm"))
        assertNull(Wenku8Relay.extractAidAndCid("wenku8://2883/chapter_0"))
    }

    @Test
    fun chapterUrl_isCompatibleWithWenku8DirectAndRelay() {
        val url = Wenku8Relay.chapterUrl(2883, "txt_5")
        assertEquals("https://www.wenku8.cc/novel/2/2883/txt_5.htm", url)
        assertEquals(2883, Wenku8Direct.extractAid(url))
        assertEquals(2883 to "txt_5", Wenku8Relay.extractAidAndCid(url))
    }

    @Test
    fun resolveBases_normalizesAndDeduplicates() {
        assertEquals(
            listOf("https://wenku8-proxy.us.ci", "https://wenku8-proxy.pages.dev"),
            Wenku8Relay.resolveBases(null as String?),
        )
        assertEquals(
            listOf("https://my-relay.example.com", "https://wenku8-proxy.us.ci", "https://wenku8-proxy.pages.dev"),
            Wenku8Relay.resolveBases("https://my-relay.example.com/down.php/"),
        )
        assertEquals(
            listOf("https://wenku8-proxy.us.ci", "https://wenku8-proxy.pages.dev"),
            Wenku8Relay.resolveBases("https://wenku8-proxy.us.ci/"),
        )
        assertEquals(
            listOf("https://wenku8-proxy.us.ci", "https://wenku8-proxy.pages.dev"),
            Wenku8Relay.resolveBases("https://custom.example.com/down?id={id}"),
        )
    }

    @Test
    fun parseTocJson_buildsChaptersWithValidUrls() {
        val json = """
            {
              "ok": true,
              "aid": 2883,
              "title": "义妹生活",
              "author": "三河ごーすと",
              "chapters": [
                {"cid": "txt_0", "name": "第一卷 序幕", "volume": "第一卷", "url": "/v1/chapter?aid=2883&cid=txt_0"},
                {"cid": "115098", "name": "第一卷 6月7日", "volume": "第一卷", "url": "/v1/chapter?aid=2883&cid=115098"}
              ]
            }
        """.trimIndent()

        val res = Wenku8Relay.parseTocJson(2883, json)
        assertTrue(res.isSuccess)
        val toc = res.getOrThrow()
        assertEquals("三河ごーすと", toc.author)
        assertEquals(2, toc.chapters.size)
        assertEquals("https://www.wenku8.cc/novel/2/2883/txt_0.htm", toc.chapters[0].url)
        assertEquals("第一卷", toc.chapters[0].volume)
        assertEquals("https://www.wenku8.cc/novel/2/2883/115098.htm", toc.chapters[1].url)
        assertEquals(1, toc.chapters[1].index)

        val failRes = Wenku8Relay.parseTocJson(2883, """{"ok":false,"error":"not found"}""")
        assertTrue(failRes.isFailure)
    }

    @Test
    fun parseChapterJson_handlesTextFallbackTitleAndImages() {
        val textJson = """
            {
              "ok": true,
              "title": "",
              "text": "正文第一段\n\n正文第二段",
              "images": ["https://pic.wenku8.com/pictures/2/2883/1.jpg"]
            }
        """.trimIndent()
        val res = Wenku8Relay.parseChapterJson(textJson, fallbackTitle = "第一卷 序幕")
        assertTrue(res.isSuccess)
        val content = res.getOrThrow()
        assertEquals("第一卷 序幕", content.title)
        assertTrue(content.text.contains("正文第一段"))
        assertTrue(content.text.contains("<!--image-->https://pic.wenku8.com/pictures/2/2883/1.jpg<!--image-->"))
        assertEquals(content.text, content.html)
    }

    @Test
    fun parseBookInfoJson_extractsMetadata() {
        val json = """
            {
              "ok": true,
              "aid": 2883,
              "title": "义妹生活",
              "author": "三河ごーすと",
              "cover": "https://img.wenku8.com/image/2/2883/2883s.jpg",
              "intro": "这是到昨天为止都还未相识的我和她"
            }
        """.trimIndent()
        val book = Wenku8Relay.parseBookInfoJson(2883, json)
        assertNotNull(book)
        assertEquals("义妹生活", book!!.name)
        assertEquals("三河ごーすと", book.author)
        assertEquals("https://img.wenku8.com/image/2/2883/2883s.jpg", book.cover)
        assertEquals("这是到昨天为止都还未相识的我和她", book.intro)
        assertNull(Wenku8Relay.parseBookInfoJson(2883, """{"ok":false}"""))
    }

    @Test
    fun tocCache_respectsFiveMinuteTtl() {
        var now = 1_000_000L
        Wenku8Relay.clockMs = { now }
        val toc = Toc(
            chapters = listOf(
                Chapter(name = "序幕", url = Wenku8Relay.chapterUrl(2883, "txt_0"), index = 0)
            )
        )
        Wenku8Relay.putTocCache(2883, toc)

        now += Wenku8Relay.TOC_CACHE_TTL_MS - 1L
        assertEquals(toc, Wenku8Relay.getCachedToc(2883))

        now += 1L
        assertNull(Wenku8Relay.getCachedToc(2883))
    }

    @Test
    fun builtinSourceVault_suduguRulesAreCompleteAndOtherSourcesIntact() {
        val sources = BuiltinSourceVault.load()
        val ids = sources.map { it.id }.toSet()
        val expectedIds = setOf("biqugese", "deqixs", "sudugu", "wenku8", "sfacg", "esjzone", "lnovel")
        assertEquals(expectedIds, ids)

        val sudugu = sources.first { it.id == "sudugu" }
        assertNotNull(sudugu.detail)
        assertNotNull(sudugu.toc)
        assertNotNull(sudugu.content)
        assertTrue("sudugu detail.cover must be non-blank", sudugu.detail!!.cover.isNotBlank())
        assertTrue("sudugu detail.author must be non-blank", sudugu.detail!!.author.isNotBlank())
        assertTrue("sudugu detail.intro must be non-blank", sudugu.detail!!.intro.isNotBlank())
        assertTrue("sudugu toc.list must be non-blank", sudugu.toc!!.list.isNotBlank())
        assertTrue("sudugu toc.nextPage must be non-blank", sudugu.toc!!.nextPage.isNotBlank())
        assertTrue("sudugu content.body must be non-blank", sudugu.content!!.body.isNotBlank())
        assertTrue("sudugu content.next must be non-blank", sudugu.content!!.next.isNotBlank())

        // Verify sudugu detail + TOC selectors against live HTML structure
        val detailHtml = """
            <html><body>
            <div class="item">
              <a href="/5384/#dir"><img alt="十日终焉" src="https://www.sudugu.cc/files/article/image/5/5384/5384s.jpg" /></a>
              <div class="itemtxt">
                <h1><i>780万字</i><a href="/5384/#dir">十日终焉</a></h1>
                <p><a href="https://www.sudugu.cc/modules/article/authorarticle.php?author=x">作者：杀虫队队员</a></p>
              </div>
            </div>
            <div class="des bb">当我以为这只是寻常的一天时</div>
            <div id="list"><ul><li><a href="https://www.sudugu.cc/5384/3771686.html">第1章 空屋</a></li></ul></div>
            <div id="pages" class="pages bb"><ul>
              <a class="gl" href="#">上一页</a> 1/2
              <a class="gr" href="https://www.sudugu.cc/5384/2">下一页</a>
            </ul></div>
            </body></html>
        """.trimIndent()
        val detailDoc = Rules.parse(detailHtml)
        assertEquals("十日终焉", Rules.extract(detailDoc, sudugu.detail!!.name, "https://www.sudugu.cc/5384/"))
        assertEquals("杀虫队队员", Rules.extract(detailDoc, sudugu.detail!!.author, "https://www.sudugu.cc/5384/"))
        assertEquals(
            "https://www.sudugu.cc/files/article/image/5/5384/5384s.jpg",
            Rules.extract(detailDoc, sudugu.detail!!.cover, "https://www.sudugu.cc/5384/"),
        )
        assertEquals("当我以为这只是寻常的一天时", Rules.extract(detailDoc, sudugu.detail!!.intro, "https://www.sudugu.cc/5384/"))
        assertEquals(
            "https://www.sudugu.cc/5384/2",
            Rules.extract(detailDoc, sudugu.toc!!.nextPage, "https://www.sudugu.cc/5384/"),
        )

        // Verify TOC pagination terminates on last page (href="#")
        val lastTocHtml = """
            <html><body>
            <div id="pages" class="pages bb"><ul>
              <a class="gl" href="https://www.sudugu.cc/5384/1">上一页</a> 2/2
              <a class="gr" href="#">下一页</a>
            </ul></div>
            </body></html>
        """.trimIndent()
        assertEquals("", Rules.extract(Rules.parse(lastTocHtml), sudugu.toc!!.nextPage, "https://www.sudugu.cc/5384/2"))

        // Verify chapter content.next matches 下一页 on page 1 and stops on 下一章 on page 3
        val chPage1 = Rules.parse(
            """<div class="con">第一页正文</div><div class="prenext"><span><a href="/5384/3771686_2.html">下一页</a></span></div>"""
        )
        assertEquals("/5384/3771686_2.html", chPage1.selectFirst(sudugu.content!!.next)?.attr("href"))

        val chPage3 = Rules.parse(
            """<div class="con">第三页正文</div><div class="prenext"><span><a href="https://www.sudugu.cc/5384/3771687.html">下一章</a></span></div>"""
        )
        assertNull(chPage3.selectFirst(sudugu.content!!.next))
    }
}
