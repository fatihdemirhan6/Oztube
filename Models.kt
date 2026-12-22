package com.example.oztube

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

/**
 * Oynatıcıya gerçek akış adresi yerine "oztube://stream?u=...&k=audio|video" verilir.
 * Gerçek adres, parça yüklenmeden hemen önce serviste çözülür (bkz. YtResolver).
 * Canlı radyolar ise doğrudan kendi akış adresiyle çalınır.
 */
fun streamUri(watchUrl: String, kind: String): Uri =
    Uri.Builder().scheme("oztube").authority("stream")
        .appendQueryParameter("u", watchUrl)
        .appendQueryParameter("k", kind)
        .build()

fun isRadioId(mediaId: String) = mediaId.startsWith("radio:")

private fun extras(video: Boolean, stream: String? = null, dur: Long = 0) = Bundle().apply {
    putBoolean("video", video)
    putLong("dur", dur)
    if (stream != null) putString("stream", stream)
}

fun VideoItem.toMediaItem(video: Boolean): MediaItem {
    val meta = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(channel)
        .setArtworkUri(thumbnail?.let { Uri.parse(it) })

    if (streamUrl != null) {
        return MediaItem.Builder()
            .setMediaId(url)
            .setUri(streamUrl)
            .setMediaMetadata(meta.setExtras(extras(false, streamUrl, durationSec)).build())
            .build()
    }

    val id = YtRepository.normalize(url)
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(streamUri(id, if (video) "video" else "audio"))
        .setMediaMetadata(meta.setExtras(extras(video, null, durationSec)).build())
        .build()
}

/** Aynı parçayı ses/video moduna göre yeniden kurar (başlık, kapak vb. korunur). */
fun MediaItem.withMode(video: Boolean): MediaItem {
    val stream = mediaMetadata.extras?.getString("stream")
    if (isRadioId(mediaId) && stream != null) {
        return buildUpon().setUri(stream).build()   // radyoda görüntü yok
    }
    return buildUpon()
        .setUri(streamUri(mediaId, if (video) "video" else "audio"))
        .setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras(video, null, mediaMetadata.extras?.getLong("dur") ?: 0L)).build())
        .build()
}

/** Sıradaki bir parçayı kaydedilebilir listeye çevirir. */
fun MediaItem.toVideoItem(): VideoItem = VideoItem(
    url = mediaId,
    title = mediaMetadata.title?.toString() ?: "",
    channel = mediaMetadata.artist?.toString() ?: "",
    thumbnail = mediaMetadata.artworkUri?.toString(),
    durationSec = mediaMetadata.extras?.getLong("dur") ?: 0L,
    streamUrl = mediaMetadata.extras?.getString("stream")
)
