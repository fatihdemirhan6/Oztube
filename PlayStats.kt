package com.example.oztube

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** Hangi parçanın kaç kez dinlendiğini tutar. Hem uygulama hem servis (Android Auto) aynı nesneyi kullanır. */
object PlayStats {

    data class Entry(val item: VideoItem, val count: Int)

    private var prefs: SharedPreferences? = null

    var entries by mutableStateOf<List<Entry>>(emptyList())
        private set

    val top: List<VideoItem>
        get() = entries.sortedByDescending { it.count }.take(30).map { it.item }

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences("stats", Context.MODE_PRIVATE)
        entries = load()
    }

    private fun key(v: VideoItem) = if (isRadioId(v.url)) v.url else YtRepository.normalize(v.url)

    private fun load(): List<Entry> = runCatching {
        val arr = JSONArray(prefs?.getString("data", "[]") ?: "[]")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Entry(
                VideoItem(
                    url = o.getString("url"),
                    title = o.optString("title"),
                    channel = o.optString("channel"),
                    thumbnail = o.optString("thumb").ifBlank { null },
                    durationSec = o.optLong("dur", 0),
                    streamUrl = o.optString("stream").ifBlank { null }
                ),
                o.optInt("count", 1)
            )
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<Entry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject()
                    .put("url", e.item.url).put("title", e.item.title)
                    .put("channel", e.item.channel).put("thumb", e.item.thumbnail ?: "")
                    .put("dur", e.item.durationSec).put("stream", e.item.streamUrl ?: "")
                    .put("count", e.count)
            )
        }
        prefs?.edit()?.putString("data", arr.toString())?.apply()
    }

    fun record(item: VideoItem) {
        if (prefs == null) return
        if (item.durationSec in 1..70) return   // shorts sayılmaz
        val k = key(item)
        val cur = entries
        val found = cur.any { key(it.item) == k }
        var next = if (found) cur.map { if (key(it.item) == k) it.copy(count = it.count + 1) else it }
        else cur + Entry(item, 1)
        if (next.size > 300) next = next.sortedByDescending { it.count }.take(250)
        entries = next
        save(next)
    }
}
