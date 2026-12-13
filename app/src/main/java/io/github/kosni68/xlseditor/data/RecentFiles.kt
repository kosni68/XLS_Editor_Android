package io.github.kosni68.xlseditor.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class RecentFile(val uri: String, val name: String, val openedAt: Long)

/** Most recently opened documents, newest first, kept in shared preferences. */
class RecentFiles(context: Context) {
    private val prefs = context.getSharedPreferences("recent_files", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())

    val items: StateFlow<List<RecentFile>> = state.asStateFlow()

    /** Adds or moves [uri] to the top; returns the entries pushed out of the list. */
    fun add(uri: String, name: String, now: Long = System.currentTimeMillis()): List<RecentFile> {
        val updated = listOf(RecentFile(uri, name, now)) + state.value.filter { it.uri != uri }
        save(updated.take(MAX_ITEMS))
        return updated.drop(MAX_ITEMS)
    }

    fun rename(uri: String, name: String) {
        if (state.value.none { it.uri == uri }) return
        save(state.value.map { if (it.uri == uri) it.copy(name = name) else it })
    }

    fun remove(uri: String) = save(state.value.filter { it.uri != uri })

    fun clear(): List<RecentFile> = state.value.also { save(emptyList()) }

    private fun save(items: List<RecentFile>) {
        val array = JSONArray()
        items.forEach { array.put(JSONObject().put("uri", it.uri).put("name", it.name).put("openedAt", it.openedAt)) }
        prefs.edit { putString(KEY, array.toString()) }
        state.value = items
    }

    private fun load(): List<RecentFile> = runCatching {
        val array = JSONArray(prefs.getString(KEY, null) ?: return emptyList())
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            RecentFile(o.getString("uri"), o.getString("name"), o.optLong("openedAt"))
        }
    }.getOrDefault(emptyList())

    private companion object {
        const val KEY = "items"
        const val MAX_ITEMS = 20
    }
}
