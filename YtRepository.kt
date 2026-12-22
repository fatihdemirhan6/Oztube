package com.example.oztube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.ConcurrentHashMap

/**
 * streamUrl != null ise bu bir canlı radyodur (doğrudan akış adresi), YouTube çözümlemesi yapılmaz.
 */
data class VideoItem(
    val url: String,
    val title: String,
    val channel: String,
    val thumbnail: String?,
    val durationSec: Long,
    val streamUrl: String? = null
)

private fun StreamInfoItem.toVideo() = VideoItem(
    url = url,
    title = name,
    channel = uploaderName ?: "",
    thumbnail = thumbnails.firstOrNull()?.url,
    durationSec = duration
)

/**
 * Bir videonun çözülmüş akış bilgisi. Sadece gerekenler hesaplanır:
 * ses hemen, video ve birleşik akış yalnızca istenirse, benzer şarkılar yalnızca istenirse.
 */
class StreamEntry(
    val audio: String?,
    private val extractor: StreamExtractor,
    private val selfKey: String
) {
    val at = System.currentTimeMillis()

    private var videoUrl: String? = null
    private var videoDone = false
    private var muxedUrl: String? = null
    private var muxedDone = false

    @Synchronized
    fun muxed(): String? {
        if (!muxedDone) {
            muxedUrl = runCatching { extractor.videoStreams.maxByOrNull { it.height }?.content }.getOrNull()
            muxedDone = true
        }
        return muxedUrl
    }

    /** Sadece görüntü akışı (en fazla 720p); yoksa birleşik akış. */
    @Synchronized
    fun video(): String? {
        if (!videoDone) {
            videoUrl = runCatching {
                val all = extractor.videoOnlyStreams
                val low = all.filter { it.height <= 720 }
                val pool = if (low.isNotEmpty()) low else all
                val mp4 = pool.filter { it.format == MediaFormat.MPEG_4 }
                (if (mp4.isNotEmpty()) mp4 else pool).maxByOrNull { it.height }?.content
            }.getOrNull()
            videoDone = true
        }
        return videoUrl ?: muxed()
    }

    fun audioOrMuxed(): String? = audio ?: muxed()

    /** YouTube'un "sıradaki / benzer" önerileri: otomatik çalma için. */
    val related: List<VideoItem> by lazy {
        runCatching {
            val raw = extractor.relatedItems?.items ?: emptyList()
            val items = raw.filterIsInstance<StreamInfoItem>()
                .filter { it.duration > 0 && YtRepository.normalize(it.url) != selfKey }
                .distinctBy { YtRepository.normalize(it.url) }
            val songs = items.filter { it.duration in 60L..900L }
            (if (songs.size >= 5) songs else items).take(25).map { it.toVideo() }
        }.getOrDefault(emptyList())
    }
}

object YtRepository {

    fun init() {
        NewPipe.init(DownloaderImpl.instance, Localization("tr", "TR"))
    }

    suspend fun search(query: String, music: Boolean = false): List<VideoItem> =
        withContext(Dispatchers.IO) {
            val service = ServiceList.YouTube

            fun run(filter: String): List<VideoItem> {
                val handler = service.searchQHFactory.fromQuery(query, listOf(filter), "")
                return SearchInfo.getInfo(service, handler).relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .map { it.toVideo() }
            }

            if (music) {
                runCatching { run("music_songs") }.getOrNull()
                    ?.takeIf { it.isNotEmpty() } ?: run("videos")
            } else {
                run("videos")
            }
        }

    /** Kısa dikey videolar: aramayı "shorts" ile yapar, süreye göre süzer. */
    suspend fun shorts(query: String): List<VideoItem> = withContext(Dispatchers.IO) {
        val service = ServiceList.YouTube
        val all = mutableListOf<VideoItem>()
        for (q in listOf("$query shorts", "$query #shorts")) {
            runCatching {
                val handler = service.searchQHFactory.fromQuery(q, listOf("videos"), "")
                all += SearchInfo.getInfo(service, handler).relatedItems
                    .filterIsInstance<StreamInfoItem>().map { it.toVideo() }
            }
        }
        val unique = all.distinctBy { normalize(it.url) }
        val short = unique.filter { it.durationSec in 1L..70L }
        (if (short.size >= 4) short else unique.filter { it.durationSec in 1L..180L }).take(30)
    }

    /** Her türlü YouTube / YouTube Music bağlantısını watch?v=ID biçimine çevirir. */
    fun normalize(url: String): String {
        val u = url.trim()
        val id = Regex("[?&]v=([A-Za-z0-9_-]{11})").find(u)?.groupValues?.get(1)
            ?: Regex("youtu\\.be/([A-Za-z0-9_-]{11})").find(u)?.groupValues?.get(1)
        return if (id != null) "https://www.youtube.com/watch?v=$id" else u
    }

    /** Bloklayan çağrı: yalnızca arka plan iş parçacıklarında kullanılır. */
    fun fetchEntry(watchUrl: String): StreamEntry {
        val key = normalize(watchUrl)
        val extractor = ServiceList.YouTube.getStreamExtractor(key)
        extractor.fetchPage()
        val audios = extractor.audioStreams
        val audio = audios.filter { it.format == MediaFormat.M4A }.maxByOrNull { it.averageBitrate }
            ?: audios.maxByOrNull { it.averageBitrate }
        return StreamEntry(audio?.content, extractor, key)
    }
}

/** Çözülmüş adresleri bir süre saklar (adresler yaklaşık 6 saat geçerli). */
object StreamCache {
    private val map = ConcurrentHashMap<String, StreamEntry>()
    private val locks = ConcurrentHashMap<String, Any>()

    fun get(watchUrl: String): StreamEntry {
        val lock = locks.computeIfAbsent(watchUrl) { Any() }
        synchronized(lock) {
            map[watchUrl]?.let {
                if (System.currentTimeMillis() - it.at < 20 * 60_000) return it
            }
            val fresh = YtRepository.fetchEntry(watchUrl)
            map[watchUrl] = fresh
            return fresh
        }
    }

    fun invalidate(watchUrl: String) {
        map.remove(watchUrl)
    }
}
