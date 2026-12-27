package com.storm.shijuan.data.storage

import android.content.SharedPreferences
import com.storm.shijuan.data.model.Book
import com.storm.shijuan.data.model.FinishedBookRecord
import com.storm.shijuan.data.source.comic.Comic
import org.json.JSONArray


internal class StoreFinishedPrefs(
    private val sp: SharedPreferences,
    private val onFinishedChanged: () -> Unit,
) {
    fun finishedBooks(): List<FinishedBookRecord> {
        val raw = sp.getString("finished_books_v1", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<FinishedBookRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                FinishedBookRecord.fromJson(obj)?.let { list.add(it) }
            }
            list.sortedWith(
                compareByDescending<FinishedBookRecord> { it.finishedDate }
                    .thenByDescending { it.finishedAtMs },
            )
        }.getOrDefault(emptyList())
    }

    fun finishedKeys(): Set<String> = finishedBooks().mapTo(HashSet()) { it.key }

    fun finishedRecordOf(url: String, isComic: Boolean): FinishedBookRecord? {
        val key = FinishedBookRecord.keyOf(url, isComic)
        return finishedBooks().firstOrNull { it.key == key }
    }

    internal fun saveFinishedList(list: List<FinishedBookRecord>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        sp.edit().putString("finished_books_v1", arr.toString()).apply()
        onFinishedChanged()
    }

    fun markBookFinished(book: Book, finishedDate: String = ReadingStatsStore.todayKey()) {
        val key = FinishedBookRecord.keyOf(book.url, isComic = false)
        val list = finishedBooks().filterNot { it.key == key }.toMutableList()
        list.add(
            0,
            FinishedBookRecord(
                key = key,
                isComic = false,
                sourceId = book.sourceId,
                url = book.url,
                name = book.name,
                author = book.author,
                cover = book.cover,
                finishedDate = finishedDate.trim().ifBlank { ReadingStatsStore.todayKey() },
                finishedAtMs = System.currentTimeMillis(),
            ),
        )
        saveFinishedList(list)
    }

    fun markComicFinished(comic: Comic, finishedDate: String = ReadingStatsStore.todayKey()) {
        val key = FinishedBookRecord.keyOf(comic.url, isComic = true)
        val list = finishedBooks().filterNot { it.key == key }.toMutableList()
        list.add(
            0,
            FinishedBookRecord(
                key = key,
                isComic = true,
                sourceId = comic.sourceId,
                url = comic.url,
                name = comic.name,
                author = comic.author,
                cover = comic.cover,
                finishedDate = finishedDate.trim().ifBlank { ReadingStatsStore.todayKey() },
                finishedAtMs = System.currentTimeMillis(),
            ),
        )
        saveFinishedList(list)
    }

    fun updateFinishedDate(key: String, finishedDate: String) {
        val clean = finishedDate.trim()
        if (clean.isBlank()) return
        val list = finishedBooks().map {
            if (it.key == key) it.copy(finishedDate = clean) else it
        }
        saveFinishedList(list)
    }

    fun unmarkFinished(url: String, isComic: Boolean) {
        unmarkFinishedByKey(FinishedBookRecord.keyOf(url, isComic))
    }

    fun unmarkFinishedByKey(key: String) {
        val list = finishedBooks().filterNot { it.key == key }
        saveFinishedList(list)
    }
}
