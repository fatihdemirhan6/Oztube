package com.example.oztube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Canlı radyo istasyonları: radio-browser.info topluluk dizininden (ücretsiz, anahtar gerekmez). */
object RadioRepository {

    private val client = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private val mirrors = listOf(
        "https://de1.api.radio-browser.info",
        "https://nl1.api.radio-browser.info",
        "https://at1.api.radio-browser.info"
    )

    /** Türkiye'de en çok dinlenen çalışan istasyonlar. */
    suspend fun topTurkey(): List<VideoItem> = withContext(Dispatchers.IO) {
        var last: Exception? = null
        for (base in mirrors) {
            try {
                val request = Request.Builder()
                    .url("$base/json/stations/search?countrycode=TR&hidebroken=true&order=clickcount&reverse=true&limit=40")
                    .header("User-Agent", "OzTube/0.1")
                    .build()
                val body = client.newCall(request).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    r.body?.string() ?: throw IOException("Boş yanıt")
                }
                val arr = JSONArray(body)
                val list = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.getJSONObject(i)
                    val stream = o.optString("url_resolved").ifBlank { o.optString("url") }
                    val name = o.optString("name").trim()
                    val id = o.optString("stationuuid")
                    if (stream.isBlank() || name.isBlank() || id.isBlank()) null
                    else VideoItem(
                        url = "radio:$id",
                        title = name,
                        channel = "Canlı radyo",
                        thumbnail = o.optString("favicon").ifBlank { null },
                        durationSec = 0,
                        streamUrl = stream
                    )
                }.distinctBy { it.title.lowercase() }.take(30)
                if (list.isNotEmpty()) return@withContext list
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("Radyo listesi alınamadı")
    }
}
