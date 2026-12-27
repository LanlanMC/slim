package com.storm.shijuan.data.source.comic

import org.json.JSONObject


/** 漫画条目 */
data class Comic(
    val name: String = "",
    val cover: String = "",
    val author: String = "",
    val intro: String = "",
    val latest: String = "",
    val url: String = "",
    val sourceId: String = "dm5",
    val sourceName: String = "动漫屋",
    val status: String = "",
    /** 部分源的标识（拷贝漫画的 path_word） */
    val pathWord: String = "",
    /** 是否已经点过封面（详情页里补充过信息） */
    val detailed: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name); put("cover", cover); put("author", author)
        put("intro", intro); put("latest", latest); put("url", url)
        put("sourceId", sourceId); put("sourceName", sourceName)
        put("status", status); put("pathWord", pathWord); put("detailed", detailed)
    }

    companion object {
        fun from(o: JSONObject) = Comic(
            name = o.optString("name"),
            cover = o.optString("cover"),
            author = o.optString("author"),
            intro = o.optString("intro"),
            latest = o.optString("latest"),
            url = o.optString("url"),
            sourceId = o.optString("sourceId").ifBlank { "dm5" },
            sourceName = o.optString("sourceName").ifBlank { "动漫屋" },
            status = o.optString("status"),
            pathWord = o.optString("pathWord"),
            detailed = o.optBoolean("detailed"),
        )
    }
}

/** 漫画章节 */
data class ComicChapter(
    val name: String,
    val url: String,
    val index: Int = 0,
    val sourceId: String = "dm5",
    /** 这一话的封面图。栗子这种站可以直接从封面所在目录推出整话的图片 */
    val cover: String = "",
)

/** 一话的图片列表 */
data class ComicPages(
    val title: String = "",
    val images: List<String>,
    val referer: String,
    val headers: Map<String, String> = emptyMap(),
)

/** 一次搜索里，某个源的结果 */
data class ComicHit(
    val sourceId: String,
    val sourceName: String,
    val list: List<Comic> = emptyList(),
    val ok: Boolean = true,
    val ms: Long = 0,
    val error: String = "",
)

/**
 * 漫画源。要和小说源一样好加：新站只要实现这一个接口。
 */
interface ComicSource {
    val id: String
    val name: String

    /** 首页 / 排行（按热度给一屏） */
    fun home(): List<Comic>

    fun search(keyword: String): List<Comic>

    fun detail(comic: Comic): Comic = comic

    /** 搜索结果里补封面；默认什么都不做（接口自带封面的源不用管） */
    fun fillCovers(list: List<Comic>): List<Comic> = list

    fun chapters(comic: Comic): List<ComicChapter>

    fun pages(comic: Comic, chapter: ComicChapter): ComicPages

    /** 图片请求头：这些站的图床都校验 Referer，不带就是 403 */
    fun headers(): Map<String, String>
}

/* ─────────────────────── 动漫屋家族 ─────────────────────── */

