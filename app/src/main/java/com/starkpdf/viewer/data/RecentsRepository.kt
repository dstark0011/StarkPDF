package com.starkpdf.viewer.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class RecentDoc(
    val uri: String,
    val name: String,
    val page: Int,
    val pageCount: Int,
    val lastOpened: Long,
    val thumb: String?,
)

/** Recently opened files, last-read page, and small app settings. Stored in SharedPreferences. */
class RecentsRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("starkpdf", Context.MODE_PRIVATE)
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<RecentDoc>> = _items.asStateFlow()

    var nightMode: Boolean
        get() = prefs.getBoolean(KEY_NIGHT, false)
        set(value) = prefs.edit().putBoolean(KEY_NIGHT, value).apply()

    fun get(uri: String): RecentDoc? = _items.value.firstOrNull { it.uri == uri }

    @Synchronized
    fun upsert(doc: RecentDoc) {
        save((listOf(doc) + _items.value.filter { it.uri != doc.uri }).take(MAX_ITEMS))
    }

    @Synchronized
    fun updatePage(uri: String, page: Int) {
        val list = _items.value
        if (list.none { it.uri == uri && it.page != page }) return
        save(list.map { if (it.uri == uri) it.copy(page = page) else it })
    }

    @Synchronized
    fun setThumb(uri: String, path: String) {
        save(_items.value.map { if (it.uri == uri) it.copy(thumb = path) else it })
    }

    @Synchronized
    fun remove(uri: String) {
        _items.value.firstOrNull { it.uri == uri }?.let { cleanup(it) }
        save(_items.value.filter { it.uri != uri })
    }

    @Synchronized
    fun clear() {
        _items.value.forEach { cleanup(it) }
        save(emptyList())
    }

    fun thumbFile(uri: String): File =
        File(File(context.filesDir, "thumbs").apply { mkdirs() }, "${uri.hashCode().toUInt()}.jpg")

    private fun cleanup(doc: RecentDoc) {
        doc.thumb?.let { runCatching { File(it).delete() } }
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(doc.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    private fun save(list: List<RecentDoc>) {
        _items.value = list
        val json = JSONArray()
        list.forEach {
            json.put(
                JSONObject()
                    .put("uri", it.uri)
                    .put("name", it.name)
                    .put("page", it.page)
                    .put("pageCount", it.pageCount)
                    .put("lastOpened", it.lastOpened)
                    .put("thumb", it.thumb ?: "")
            )
        }
        prefs.edit().putString(KEY_RECENTS, json.toString()).apply()
    }

    private fun load(): List<RecentDoc> = runCatching {
        val json = JSONArray(prefs.getString(KEY_RECENTS, "[]"))
        List(json.length()) { i ->
            val o = json.getJSONObject(i)
            RecentDoc(
                uri = o.getString("uri"),
                name = o.optString("name", "Document.pdf"),
                page = o.optInt("page", 0),
                pageCount = o.optInt("pageCount", 0),
                lastOpened = o.optLong("lastOpened", 0L),
                thumb = o.optString("thumb", "").ifBlank { null },
            )
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val KEY_RECENTS = "recents"
        private const val KEY_NIGHT = "night_mode"
        private const val MAX_ITEMS = 50
    }
}
