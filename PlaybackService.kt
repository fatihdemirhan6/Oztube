package com.example.oztube

import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.exoplayer.DefaultLoadControl
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaMetadata
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.IOException
import java.util.concurrent.Executors

/** "oztube://stream?u=...&k=audio|video" adresini, yükleme anında gerçek akış adresine çevirir. */
class YtResolver : ResolvingDataSource.Resolver {
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (uri.scheme != "oztube") return dataSpec
        val u = uri.getQueryParameter("u") ?: throw IOException("Geçersiz bağlantı")
        val entry = try {
            StreamCache.get(u)
        } catch (e: Exception) {
            throw IOException("Akış çözülemedi: ${e.message}", e)
        }
        val picked: String? = try {
            when (uri.getQueryParameter("k")) {
                "audio" -> entry.audioOrMuxed()
                else -> entry.video()
            }
        } catch (e: Exception) {
            throw IOException("Akış seçilemedi: ${e.message}", e)
        }
        val real = picked ?: throw IOException("Bu içerik için akış bulunamadı")
        return dataSpec.withUri(Uri.parse(real))
    }
}

/** Parça "video" olarak işaretliyse görüntü ve sesi birleştirir, değilse sadece sesi/akışı çalar. */
class MergingSourceFactory(private val ds: DataSource.Factory) : MediaSource.Factory {

    private val progressive = ProgressiveMediaSource.Factory(ds)
    private val default = DefaultMediaSourceFactory(ds)   // canlı radyo (mp3/aac/HLS) için

    override fun setDrmSessionManagerProvider(p: DrmSessionManagerProvider): MediaSource.Factory {
        progressive.setDrmSessionManagerProvider(p)
        default.setDrmSessionManagerProvider(p)
        return this
    }

    override fun setLoadErrorHandlingPolicy(p: LoadErrorHandlingPolicy): MediaSource.Factory {
        progressive.setLoadErrorHandlingPolicy(p)
        default.setLoadErrorHandlingPolicy(p)
        return this
    }

    override fun getSupportedTypes(): IntArray = default.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        if (isRadioId(mediaItem.mediaId)) return default.createMediaSource(mediaItem)
        val video = mediaItem.mediaMetadata.extras?.getBoolean("video", false) == true
        if (!video) return progressive.createMediaSource(mediaItem)
        val audioItem = MediaItem.Builder()
            .setMediaId(mediaItem.mediaId)
            .setUri(streamUri(mediaItem.mediaId, "audio"))
            .build()
        return MergingMediaSource(
            progressive.createMediaSource(mediaItem),
            progressive.createMediaSource(audioItem)
        )
    }
}

/**
 * Oynatıcı ve sıra (liste) burada yaşar: ekran kapansa da çalar, şarkı bitince sıradakine geçer,
 * bildirimde önceki/oynat/sonraki düğmeleri çıkar.
 */
class PlaybackService : MediaLibraryService() {

    private var session: MediaLibrarySession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var statRunnable: Runnable? = null

    private fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build()
        ).build()

    /** Android Auto'da yalnızca ses çalınır; bu yüzden video=false. */
    private fun browseItem(v: VideoItem): MediaItem {
        val mi = v.toMediaItem(false)
        return mi.buildUpon().setMediaMetadata(
            mi.mediaMetadata.buildUpon().setIsPlayable(true).setIsBrowsable(false).build()
        ).build()
    }

    private fun allKnown(): List<VideoItem> =
        PlayStats.top + PlaylistStore(this).playlists.flatMap { it.items }

    private inner class LibCallback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(folder("root", "OzTube"), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val lists = PlaylistStore(this@PlaybackService).playlists
            val children: List<MediaItem> = when {
                parentId == "root" -> listOf(
                    folder("top", "En çok dinlenenler"),
                    folder("lists", "Çalma listeleri")
                )
                parentId == "top" -> PlayStats.top.map { browseItem(it) }
                parentId == "lists" -> lists.map { folder("pl:" + it.id, it.name) }
                parentId.startsWith("pl:") ->
                    lists.firstOrNull { it.id == parentId.removePrefix("pl:") }
                        ?.items?.map { browseItem(it) } ?: emptyList()
                else -> emptyList()
            }
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(children), params))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val known = allKnown()
            val resolved = mediaItems.map { mi ->
                if (mi.localConfiguration != null) mi
                else known.firstOrNull {
                    (if (isRadioId(it.url)) it.url else YtRepository.normalize(it.url)) == mi.mediaId
                }?.toMediaItem(false) ?: mi
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }
    }
    private var retried = false
    private val prefetchPool = Executors.newFixedThreadPool(3)

    override fun onCreate() {
        super.onCreate()
        PlayStats.init(this)
        val upstream = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        val dataSource = ResolvingDataSource.Factory(upstream, YtResolver())

        // Daha kısa ön tamponla çalmaya daha çabuk başla
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 1_000, 2_000)
            .build()

        val player = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(MergingSourceFactory(dataSource))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        // Çalan ve sıradaki 2 parçanın akış adreslerini arka planda önceden çöz:
        // parça geçişlerinin yavaş olmasının asıl sebebi adres çözme beklemesiydi.
        fun prefetch() {
            val start = player.currentMediaItemIndex
            if (start < 0) return
            val end = minOf(start + 4, player.mediaItemCount - 1)
            for (i in start..end) {
                val item = player.getMediaItemAt(i)
                val id = item.mediaId
                if (isRadioId(id)) continue
                val wantVideo = item.mediaMetadata.extras?.getBoolean("video", false) == true
                prefetchPool.execute {
                    runCatching {
                        val entry = StreamCache.get(id)
                        if (wantVideo) entry.video()
                    }
                }
            }
        }

        // Hata olursa adresleri yenileyip bir kez otomatik tekrar dene
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                prefetch()
            }

            override fun onPlayerError(error: PlaybackException) {
                val id = player.currentMediaItem?.mediaId
                if (!retried && id != null) {
                    retried = true
                    StreamCache.invalidate(id)
                    player.prepare()
                    player.play()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                retried = false
                prefetch()
                statRunnable?.let { handler.removeCallbacks(it) }
                if (mediaItem != null && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    val id = mediaItem.mediaId
                    val r = Runnable {
                        if (player.currentMediaItem?.mediaId == id && player.isPlaying) {
                            PlayStats.record(mediaItem.toVideoItem())
                        }
                    }
                    statRunnable = r
                    handler.postDelayed(r, 15_000)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) retried = false
            }
        })

        session = MediaLibrarySession.Builder(this, player, LibCallback()).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onDestroy() {
        statRunnable?.let { handler.removeCallbacks(it) }
        prefetchPool.shutdownNow()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
