package com.storm.shijuan

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.ui.graphics.vector.ImageVector
import com.storm.shijuan.data.model.Book
import com.storm.shijuan.data.model.Chapter
import com.storm.shijuan.data.source.comic.Comic
import com.storm.shijuan.data.source.comic.ComicChapter

/** 侧边栏导航：书架（综合默认首页） / 小说 / 漫画 */
enum class Section(val label: String, val desc: String, val icon: ImageVector) {
    Shelf("书架", "综合书架 本地导入 畅读", Icons.Rounded.CollectionsBookmark),
    Novel("小说", "多源搜索 极速聚合", Icons.Rounded.Book),
    Comic("漫画", "动漫屋 漫画人 极速聚合", Icons.Rounded.PhotoLibrary),
    JM("JM源", "JMcomic 禁漫 单源独享", Icons.Rounded.AutoAwesome),
}

sealed class Route {
    data object Main : Route()
    data object Search : Route()
    data class Sources(val fromSettings: Boolean = false) : Route()
    data object Settings : Route()
    data object Stats : Route()
    data object Theme : Route()
    data object About : Route()
    data object ExperimentalSettings : Route()
    data object LocalTtsModels : Route()
    data object CloudSync : Route()
    data class Cache(val fromSettings: Boolean = false) : Route()
    data class Network(val fromSettings: Boolean = true) : Route()
    /** 自定义书源编辑；id 为 null 表示新建 */
    data class CustomSourceEdit(val id: String? = null, val fromSettings: Boolean = false) : Route()
    data object Notes : Route()
    data class BookNotes(
        val bookUrl: String,
        val bookTitle: String = "",
        val bookAuthor: String = "",
        val sourceId: String = "",
        val bookCover: String = "",
        val fromDetail: Boolean = false,
        val detailBook: Book? = null,
        val detailFromSearch: Boolean = false,
    ) : Route()
    data class Detail(val book: Book, val fromSearch: Boolean = false) : Route()
    data class Reader(val book: Book, val chapters: List<Chapter>, val index: Int, val initialPage: Int = 0, val fromSearch: Boolean = false) : Route()
    data class ComicDetail(val comic: Comic, val fromCache: Boolean = false) : Route()
    data class ComicRead(
        val comic: Comic,
        val chapters: List<ComicChapter>,
        val index: Int,
        val initialPage: Int = 0,
        val fromCache: Boolean = false,
    ) : Route()
}

internal fun routeDepth(r: Route): Int = when (r) {
    is Route.Main -> 0
    is Route.Search -> 1
    is Route.Settings -> 1
    is Route.Stats -> 1
    is Route.Notes -> 1
    is Route.BookNotes -> 2
    is Route.Theme -> 2
    is Route.About -> 2
    is Route.ExperimentalSettings -> 2
    is Route.LocalTtsModels -> 2
    is Route.CloudSync -> 2
    is Route.Detail -> 1
    is Route.ComicDetail -> if (r.fromCache) 3 else 1
    is Route.Cache -> if (r.fromSettings) 2 else 1
    is Route.Network -> if (r.fromSettings) 2 else 1
    is Route.Sources -> if (r.fromSettings) 2 else 1
    is Route.Reader -> 2
    is Route.ComicRead -> if (r.fromCache) 4 else 2
    is Route.CustomSourceEdit -> if (r.fromSettings) 3 else 2
}

