package com.example.oztube

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Playlist(val id: String, val name: String, val items: List<VideoItem>)

/** Çalma listelerini telefonda (SharedPreferences içinde JSON olarak) saklar. */
class PlaylistStore(context: Context) {

    private val prefs = context.getSharedPreferences("playlists", Context.MODE_PRIVATE)

    var playlists by mutableStateOf(load())
        private set

    private fun load(): List<Playlist> = runCatching {
        val arr = JSONArray(prefs.getString("data", "[]") ?: "[]")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val itemsArr = o.getJSONArray("items")
            Playlist(
                id = o.getString("id"),
                name = o.getString("name"),
                items = (0 until itemsArr.length()).map { j ->
                    val v = itemsArr.getJSONObject(j)
                    VideoItem(
                        url = v.getString("url"),
                        title = v.optString("title"),
                        channel = v.optString("channel"),
                        thumbnail = v.optString("thumb").ifBlank { null },
                        durationSec = v.optLong("dur", 0),
                        streamUrl = v.optString("stream").ifBlank { null }
                    )
                }
            )
        }
    }.getOrDefault(emptyList())

    private fun commit(list: List<Playlist>) {
        playlists = list
        val arr = JSONArray()
        list.forEach { p ->
            val items = JSONArray()
            p.items.forEach { v ->
                items.put(
                    JSONObject()
                        .put("url", v.url)
                        .put("title", v.title)
                        .put("channel", v.channel)
                        .put("thumb", v.thumbnail ?: "")
                        .put("dur", v.durationSec)
                        .put("stream", v.streamUrl ?: "")
                )
            }
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("items", items))
        }
        prefs.edit().putString("data", arr.toString()).apply()
    }

    fun create(name: String, items: List<VideoItem> = emptyList()) {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifBlank { "Yeni liste" }, items)
        commit(playlists + p)
    }

    /** Eklendiyse true, zaten listedeyse false döner. */
    fun addItem(id: String, item: VideoItem): Boolean {
        val key = YtRepository.normalize(item.url)
        val target = playlists.firstOrNull { it.id == id } ?: return false
        if (target.items.any { YtRepository.normalize(it.url) == key }) return false
        commit(playlists.map { if (it.id == id) it.copy(items = it.items + item) else it })
        return true
    }

    fun removeItem(id: String, index: Int) {
        commit(playlists.map {
            if (it.id == id) it.copy(items = it.items.filterIndexed { i, _ -> i != index }) else it
        })
    }

    fun delete(id: String) {
        commit(playlists.filter { it.id != id })
    }
}
