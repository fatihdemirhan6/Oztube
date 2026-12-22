package com.example.oztube

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.OrientationEventListener
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        YtRepository.init()
        PlayStats.init(this)
        setContent {
            OzTubeTheme { App(controller) }
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get() }, MoreExecutors.directExecutor())
        controllerFuture = future
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        super.onStop()
    }
}

private fun Context.findActivity(): ComponentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is ComponentActivity) return c
        c = c.baseContext
    }
    return null
}

/** Ana sayfa bölümü. query == null ise canlı radyo listesidir. */
private data class HomeSection(val title: String, val query: String?)

private val homeSections = listOf(
    HomeSection("Yerli Pop", "türkçe pop şarkılar 2026"),
    HomeSection("Yabancı Pop", "pop hits 2026"),
    HomeSection("Rap / Hip-Hop", "türkçe rap hit şarkılar"),
    HomeSection("Rock", "rock hits şarkılar"),
    HomeSection("Arabesk", "arabesk şarkılar"),
    HomeSection("Slow / Duygusal", "türkçe slow duygusal şarkılar"),
    HomeSection("Oyun Havası", "oyun havası halay roman havası"),
    HomeSection("Egzersiz", "workout gym motivation music"),
    HomeSection("Chill / Lo-fi", "lofi chill beats"),
    HomeSection("Yolculuk", "yolculuk şarkıları araba müzik"),
    HomeSection("Son Çıkanlar", "yeni çıkan türkçe şarkılar 2026"),
    HomeSection("Hit Şarkılar", "hit türkçe şarkılar"),
    HomeSection("Çok Dinlenenler", "en çok dinlenen şarkılar türkiye"),
    HomeSection("Canlı Radyolar", null)
)

@Composable
private fun App(controller: MediaController?) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.findActivity() }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val store = remember { PlaylistStore(ctx) }
    val scope = rememberCoroutineScope()

    var tab by remember { mutableIntStateOf(0) }
    var videoOn by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var nowTitle by remember { mutableStateOf("") }
    var nowArtist by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var queue by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<VideoItem?>(null) }
    var savingQueue by remember { mutableStateOf(false) }
    var forcedOrientation by remember { mutableStateOf<Int?>(null) }
    var repeatAll by remember { mutableStateOf(false) }

    // Ana sayfa verisi burada tutulur ki sekme değişince yeniden yüklenmesin
    val homeData = remember { mutableStateMapOf<String, List<VideoItem>>() }
    val homeFailed = remember { mutableStateMapOf<String, Boolean>() }

    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    DisposableEffect(controller) {
        val c = controller
        if (c == null) {
            onDispose { }
        } else {
            fun refresh() {
                queue = (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }
                currentIndex = c.currentMediaItemIndex
                nowTitle = c.mediaMetadata.title?.toString() ?: ""
                nowArtist = c.mediaMetadata.artist?.toString() ?: ""
            }
            refresh()
            isPlaying = c.isPlaying
            buffering = c.playbackState == Player.STATE_BUFFERING
            repeatAll = c.repeatMode == Player.REPEAT_MODE_ALL
            c.currentMediaItem?.mediaMetadata?.extras?.let { videoOn = it.getBoolean("video", false) }

            val listener = object : Player.Listener {
                override fun onTimelineChanged(timeline: Timeline, reason: Int) = refresh()
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    refresh(); error = null
                }
                override fun onMediaMetadataChanged(m: MediaMetadata) {
                    nowTitle = m.title?.toString() ?: ""
                    nowArtist = m.artist?.toString() ?: ""
                }
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                    if (playing) error = null
                }
                override fun onPlaybackStateChanged(state: Int) {
                    buffering = state == Player.STATE_BUFFERING
                }
                override fun onRepeatModeChanged(repeatMode: Int) {
                    repeatAll = repeatMode == Player.REPEAT_MODE_ALL
                }
                override fun onPlayerError(e: PlaybackException) {
                    error = "Oynatılamadı (${e.errorCodeName}). Sonraki şarkıya geçmeyi dene."
                }
            }
            c.addListener(listener)
            onDispose { c.removeListener(listener) }
        }
    }

    // --- Tam ekran / yön ---------------------------------------------------------
    // Video açıkken telefon yatay olunca otomatik tam ekran olur. ⛶ düğmesi yönü zorlar,
    // telefon fiziksel olarak o yöne gelince zorlama kalkar ve otomatik döndürme geri gelir.
    val hasMedia = queue.isNotEmpty()
    val currentIsRadio = queue.getOrNull(currentIndex)?.let { isRadioId(it.mediaId) } == true
    val videoVisible = hasMedia && videoOn && !currentIsRadio
    val fullscreen = videoVisible && isLandscape && controller != null

    DisposableEffect(forcedOrientation) {
        val act = activity
        val f = forcedOrientation
        if (act == null) {
            onDispose { }
        } else if (f == null) {
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            onDispose { }
        } else {
            act.requestedOrientation = f
            val l = object : OrientationEventListener(act) {
                override fun onOrientationChanged(o: Int) {
                    if (o == ORIENTATION_UNKNOWN) return
                    val land = o in 60..120 || o in 240..300
                    val port = o in 0..30 || o in 330..359 || o in 150..210
                    if ((f == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE && land) ||
                        (f == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT && port)
                    ) forcedOrientation = null
                }
            }
            if (l.canDetectOrientation()) l.enable()
            onDispose { l.disable() }
        }
    }

    LaunchedEffect(fullscreen) {
        val act = activity ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(act.window, act.window.decorView)
        if (fullscreen) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun toggleFullscreen() {
        forcedOrientation = if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    // --- Oynatma işlemleri -------------------------------------------------------
    fun notReady() {
        error = "Oynatıcı hazırlanıyor, birkaç saniye sonra tekrar dene."
    }

    /** Listeyi (satır / arama sonuçları / çalma listesi) sıra yapıp seçilen parçadan başlatır. */
    fun playList(list: List<VideoItem>, index: Int, loop: Boolean = false) {
        val c = controller
        if (c == null) { notReady(); return }
        if (list.isEmpty()) return
        error = null
        c.repeatMode = if (loop) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        c.setMediaItems(list.map { it.toMediaItem(videoOn) }, index, 0L)
        c.prepare()
        c.play()
    }

    /** Aramadan seçilen şarkıyı çalar, ardından YouTube'un benzer şarkılarını sıraya ekler. */
    fun playWithRelated(item: VideoItem) {
        val c = controller
        if (c == null) { notReady(); return }
        playList(listOf(item), 0)
        val key = YtRepository.normalize(item.url)
        scope.launch {
            val related = runCatching {
                withContext(Dispatchers.IO) { StreamCache.get(key).related }
            }.getOrDefault(emptyList())
            runCatching {
                // Bu arada başka bir şarkıya geçildiyse sırayı karıştırma
                if (related.isNotEmpty() && c.mediaItemCount == 1 && c.currentMediaItem?.mediaId == key) {
                    c.addMediaItems(related.map { it.toMediaItem(videoOn) })
                }
            }
        }
    }

    /** Shorts akışı: tek videoyu döngüde çalar, kaydırınca sıradakine geçer. */
    fun playShorts(list: List<VideoItem>, page: Int) {
        val c = controller
        if (c == null) { notReady(); return }
        if (list.isEmpty()) return
        videoOn = true
        error = null
        c.repeatMode = Player.REPEAT_MODE_ONE
        val first = c.takeIf { it.mediaItemCount == list.size }?.getMediaItemAt(0)
        val same = first != null &&
            first.mediaId == YtRepository.normalize(list[0].url) &&
            first.mediaMetadata.extras?.getBoolean("video", false) == true
        if (same) {
            if (c.currentMediaItemIndex != page) c.seekTo(page, 0L)
            c.play()
        } else {
            c.setMediaItems(list.map { it.toMediaItem(true) }, page, 0L)
            c.prepare()
            c.play()
        }
    }

    fun addToQueue(item: VideoItem) {
        val c = controller
        if (c == null) { notReady(); return }
        if (c.mediaItemCount == 0) {
            playList(listOf(item), 0)
        } else {
            c.addMediaItem(item.toMediaItem(videoOn))
            Toast.makeText(ctx, "Sıraya eklendi", Toast.LENGTH_SHORT).show()
        }
    }

    /** Çalan parçayı aynı konumdan ses <-> video moduna çevirir. */
    fun setVideo(v: Boolean) {
        if (v == videoOn) return
        videoOn = v
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        val items = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).withMode(v) }
        val index = c.currentMediaItemIndex
        val pos = c.currentPosition
        val wasPlaying = c.playWhenReady
        c.setMediaItems(items, index, pos)
        c.prepare()
        c.playWhenReady = wasPlaying
    }

    val showMini = hasMedia && !videoVisible && tab != 2

    if (fullscreen) {
        BackHandler { forcedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            VideoBox(controller!!, true, { toggleFullscreen() }, Modifier.fillMaxSize())
        }
    } else {
        Scaffold(
            bottomBar = {
                Column {
                    if (showMini) {
                        MiniPlayer(
                            title = nowTitle,
                            artist = nowArtist,
                            isPlaying = isPlaying,
                            onPrev = {
                                controller?.let {
                                    if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0)
                                }
                            },
                            onToggle = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
                            onNext = { controller?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() } }
                        )
                    }
                    NavigationBar {
                        NavigationBarItem(
                            selected = tab == 0, onClick = { tab = 0 },
                            icon = { Text("🏠") }, label = { Text("Ana Sayfa", maxLines = 1) }
                        )
                        NavigationBarItem(
                            selected = tab == 1, onClick = { tab = 1 },
                            icon = { Text("🔎") }, label = { Text("Ara", maxLines = 1) }
                        )
                        NavigationBarItem(
                            selected = tab == 2, onClick = { tab = 2 },
                            icon = { Text("📱") }, label = { Text("Shorts", maxLines = 1) }
                        )
                        NavigationBarItem(
                            selected = tab == 3, onClick = { tab = 3 },
                            icon = { Text("📃") }, label = { Text("Sıra", maxLines = 1) }
                        )
                        NavigationBarItem(
                            selected = tab == 4, onClick = { tab = 4 },
                            icon = { Text("⭐") }, label = { Text("Listeler", maxLines = 1) }
                        )
                    }
                }
            }
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize().statusBarsPadding()) {
                if (videoVisible && controller != null && tab != 2) {
                    VideoBox(
                        controller, false, { toggleFullscreen() },
                        Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    )
                }
                if (tab != 2) Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !videoOn,
                        onClick = { setVideo(false) },
                        label = { Text("🎧 Ses") }
                    )
                    FilterChip(
                        selected = videoOn,
                        onClick = { setVideo(true) },
                        label = { Text("🎬 Video") }
                    )
                    FilterChip(
                        selected = repeatAll,
                        onClick = {
                            controller?.let {
                                it.repeatMode = if (it.repeatMode == Player.REPEAT_MODE_ALL)
                                    Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ALL
                            }
                        },
                        label = { Text("🔁 Döngü") }
                    )
                }
                if (buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
                }
                when (tab) {
                    0 -> HomeScreen(
                        data = homeData,
                        top = PlayStats.top,
                        failed = homeFailed,
                        onPlay = { list, i -> playList(list, i) },
                        onPick = { picking = it }
                    )
                    1 -> SearchScreen(
                        onPlay = { playWithRelated(it) },
                        onPick = { picking = it }
                    )
                    2 -> ShortsScreen(
                        controller = controller,
                        onPage = { l, p -> playShorts(l, p) },
                        onPick = { picking = it }
                    )
                    3 -> QueueScreen(
                        queue = queue,
                        currentIndex = currentIndex,
                        onJump = { i -> controller?.let { it.seekTo(i, 0L); it.play() } },
                        onRemove = { i -> controller?.removeMediaItem(i) },
                        onSave = { savingQueue = true }
                    )
                    else -> PlaylistsScreen(
                        store = store,
                        onPlay = { list, i -> playList(list, i, loop = true) }
                    )
                }
            }
        }
    }

    picking?.let { item ->
        AddDialog(
            item = item,
            playlists = store.playlists,
            onQueue = { addToQueue(item); picking = null },
            onAddTo = { p ->
                val added = store.addItem(p.id, item)
                Toast.makeText(
                    ctx,
                    if (added) "“${p.name}” listesine eklendi" else "Zaten bu listede",
                    Toast.LENGTH_SHORT
                ).show()
                picking = null
            },
            onCreate = { name ->
                store.create(name, listOf(item))
                Toast.makeText(ctx, "“$name” listesi oluşturuldu", Toast.LENGTH_SHORT).show()
                picking = null
            },
            onDismiss = { picking = null }
        )
    }

    if (savingQueue) {
        NameDialog(
            title = "Sırayı liste olarak kaydet",
            confirmLabel = "Kaydet",
            onConfirm = { name ->
                store.create(name, queue.map { it.toVideoItem() })
                Toast.makeText(ctx, "Liste kaydedildi", Toast.LENGTH_SHORT).show()
                savingQueue = false
            },
            onDismiss = { savingQueue = false }
        )
    }
}

@Composable
private fun VideoBox(
    controller: MediaController,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier
) {
    Box(modifier) {
        AndroidView(
            factory = { c -> PlayerView(c).apply { player = controller } },
            update = { it.player = controller },
            modifier = Modifier.fillMaxSize()
        )
        Text(
            if (fullscreen) "⤡" else "⛶",
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .background(Color(0x66000000))
                .clickable { onToggleFullscreen() }
                .padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun MiniPlayer(
    title: String,
    artist: String,
    isPlaying: Boolean,
    onPrev: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit
) {
    Surface(tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge)
                Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onPrev) { Text("⏮", style = MaterialTheme.typography.headlineSmall) }
            TextButton(onClick = onToggle) {
                Text(if (isPlaying) "⏸" else "▶", style = MaterialTheme.typography.headlineSmall)
            }
            TextButton(onClick = onNext) { Text("⏭", style = MaterialTheme.typography.headlineSmall) }
        }
    }
}

@Composable
private fun HomeScreen(
    data: MutableMap<String, List<VideoItem>>,
    failed: MutableMap<String, Boolean>,
    top: List<VideoItem>,
    onPlay: (List<VideoItem>, Int) -> Unit,
    onPick: (VideoItem) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item {
            Text(
                "Müzik",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(16.dp)
            )
        }
        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(homeSections) { i, sec ->
                    FilterChip(
                        selected = false,
                        onClick = { scope.launch { listState.animateScrollToItem(3 + i) } },
                        label = { Text(sec.title, maxLines = 1) }
                    )
                }
            }
        }
        item {
            Text(
                "🔥 En çok dinlediklerin",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp)
            )
            if (top.isEmpty()) {
                Text(
                    "Şarkı dinledikçe en çok dinlediklerin burada görünür.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(top) { i, item ->
                        SongCard(item, onPlay = { onPlay(top, i) }, onPick = { onPick(item) })
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        items(homeSections) { section ->
            val title = section.title
            val query = title
            LaunchedEffect(title) {
                if (data[query] == null) {
                    runCatching {
                        val q = section.query
                        if (q == null) RadioRepository.topTurkey() else YtRepository.search(q, music = true)
                    }
                        .onSuccess { data[query] = it; failed.remove(query) }
                        .onFailure { failed[query] = true }
                }
            }
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp)
            )
            val list = data[query]
            when {
                list != null -> LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(list) { i, item ->
                        SongCard(item, onPlay = { onPlay(list, i) }, onPick = { onPick(item) })
                    }
                }
                failed[query] == true -> Text(
                    "Yüklenemedi",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.error
                )
                else -> CircularProgressIndicator(Modifier.padding(horizontal = 16.dp).size(24.dp))
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SongCard(item: VideoItem, onPlay: () -> Unit, onPick: () -> Unit) {
    Column(Modifier.width(140.dp)) {
        AsyncImage(
            model = item.thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(140.dp).clip(RoundedCornerShape(8.dp)).clickable { onPlay() }
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).clickable { onPlay() }) {
                Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium)
                Text(item.channel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "＋",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.clickable { onPick() }.padding(start = 6.dp, end = 2.dp)
            )
        }
    }
}

@Composable
private fun ShortsScreen(
    controller: MediaController?,
    onPage: (List<VideoItem>, Int) -> Unit,
    onPick: (VideoItem) -> Unit
) {
    val cats = listOf("Sana özel", "Müzik", "Pop", "Rap", "Arabesk", "Komik", "Spor")
    var cat by remember { mutableStateOf(cats[0]) }
    var list by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val ctrl by rememberUpdatedState(controller)

    LaunchedEffect(cat) {
        loading = true
        val q = if (cat == "Sana özel") {
            val fav = PlayStats.top.map { it.channel }
                .filter { it.isNotBlank() && it != "Canlı radyo" }
                .distinct().take(2)
            if (fav.isEmpty()) "türkçe müzik" else fav.joinToString(" ")
        } else cat
        list = runCatching { YtRepository.shorts(q) }.getOrDefault(emptyList())
        loading = false
    }

    DisposableEffect(Unit) {
        onDispose { runCatching { ctrl?.repeatMode = Player.REPEAT_MODE_OFF } }
    }

    Column(Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(cats) { c ->
                FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c) })
            }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            list.isEmpty() -> Text(
                "Shorts bulunamadı. Başka bir kategori dene.",
                modifier = Modifier.padding(16.dp)
            )
            else -> key(list) { ShortsPager(list, controller, onPage, onPick) }
        }
    }
}

@Composable
private fun ShortsPager(
    list: List<VideoItem>,
    controller: MediaController?,
    onPage: (List<VideoItem>, Int) -> Unit,
    onPick: (VideoItem) -> Unit
) {
    val pager = rememberPagerState { list.size }
    LaunchedEffect(pager.settledPage, controller != null) {
        if (controller != null) onPage(list, pager.settledPage)
    }
    VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
        val item = list[page]
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (page == pager.settledPage && controller != null) {
                AndroidView(
                    factory = { c -> PlayerView(c).apply { player = controller; useController = false } },
                    update = { it.player = controller },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                AsyncImage(
                    model = item.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                Modifier.fillMaxSize().clickable {
                    controller?.let { if (it.isPlaying) it.pause() else it.play() }
                }
            )
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 24.dp, end = 72.dp)
            ) {
                Text(item.title, color = Color.White, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(item.channel, color = Color(0xFFB3B3B3), maxLines = 1,
                    style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "＋",
                color = Color.White,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                    .clickable { onPick(item) }
            )
        }
    }
}

@Composable
private fun SearchScreen(
    onPlay: (VideoItem) -> Unit,
    onPick: (VideoItem) -> Unit
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun search() {
        if (query.isBlank()) return
        scope.launch {
            loading = true; error = null
            runCatching { YtRepository.search(query) }
                .onSuccess { results = it }
                .onFailure { error = "Arama başarısız: ${it.message}" }
            loading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Ara") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            modifier = Modifier.fillMaxWidth().padding(12.dp)
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }

        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(results) { index, item ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPlay(item) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = item.thumbnail,
                        contentDescription = null,
                        modifier = Modifier.width(140.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "${item.channel} • ${formatDuration(item.durationSec)}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        "＋",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.clickable { onPick(item) }.padding(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueScreen(
    queue: List<MediaItem>,
    currentIndex: Int,
    onJump: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onSave: () -> Unit
) {
    if (queue.isEmpty()) {
        Text(
            "Sıra boş. Bir şarkıya dokun ya da ＋ ile ekle.",
            modifier = Modifier.padding(16.dp)
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Sıra (${queue.size})",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onSave) { Text("💾 Liste yap") }
            }
        }
        itemsIndexed(queue) { i, mi ->
            val current = i == currentIndex
            Row(
                Modifier.fillMaxWidth().clickable { onJump(i) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (current) "▶" else "${i + 1}", modifier = Modifier.width(32.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        mi.mediaMetadata.title?.toString() ?: "",
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (current) FontWeight.Bold else FontWeight.Normal
                    )
                    Text(
                        mi.mediaMetadata.artist?.toString() ?: "",
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text("✕", modifier = Modifier.clickable { onRemove(i) }.padding(12.dp))
            }
        }
    }
}

@Composable
private fun PlaylistsScreen(
    store: PlaylistStore,
    onPlay: (List<VideoItem>, Int) -> Unit
) {
    var openId by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Playlist?>(null) }
    val open = store.playlists.firstOrNull { it.id == openId }

    if (open == null) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Listelerim",
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { creating = true }) { Text("＋ Yeni liste") }
                }
            }
            if (store.playlists.isEmpty()) {
                item {
                    Text(
                        "Henüz liste yok. “＋ Yeni liste” ile oluştur, sonra şarkıların yanındaki ＋ ile şarkı ekle.",
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            items(store.playlists, key = { it.id }) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable { openId = p.id }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("📃", modifier = Modifier.padding(end = 12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${p.items.size} şarkı", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("🗑", modifier = Modifier.clickable { deleting = p }.padding(12.dp))
                }
            }
        }
    } else {
        BackHandler { openId = null }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { openId = null }) { Text("←") }
                    Text(
                        open.name,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Button(
                        onClick = { onPlay(open.items, 0) },
                        enabled = open.items.isNotEmpty()
                    ) { Text("▶ Çal") }
                }
            }
            if (open.items.isEmpty()) {
                item {
                    Text(
                        "Bu liste boş. Şarkıların yanındaki ＋ ile buraya ekleyebilirsin.",
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            itemsIndexed(open.items) { i, item ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPlay(open.items, i) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = item.thumbnail,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(item.channel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("✕", modifier = Modifier.clickable { store.removeItem(open.id, i) }.padding(12.dp))
                }
            }
        }
    }

    if (creating) {
        NameDialog(
            title = "Yeni liste",
            confirmLabel = "Oluştur",
            onConfirm = { store.create(it); creating = false },
            onDismiss = { creating = false }
        )
    }

    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Listeyi sil?") },
            text = { Text("“${p.name}” silinecek. Bu geri alınamaz.") },
            confirmButton = {
                TextButton(onClick = { store.delete(p.id); deleting = null }) { Text("Sil") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Vazgeç") } }
        )
    }
}

@Composable
private fun AddDialog(
    item: VideoItem,
    playlists: List<Playlist>,
    onQueue: () -> Unit,
    onAddTo: (Playlist) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton(onClick = onQueue) { Text("➕ Sıraya ekle") }
                HorizontalDivider()
                Text(
                    "Listeye ekle",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 8.dp)
                )
                playlists.forEach { p ->
                    TextButton(onClick = { onAddTo(p) }) { Text("📃 ${p.name} (${p.items.size})") }
                }
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Yeni liste adı") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
                TextButton(
                    onClick = { onCreate(newName) },
                    enabled = newName.isNotBlank()
                ) { Text("🆕 Oluştur ve ekle") }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Kapat") } }
    )
}

@Composable
private fun NameDialog(
    title: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Liste adı") },
                singleLine = true
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } }
    )
}

private fun formatDuration(sec: Long): String {
    if (sec <= 0) return "Canlı"
    val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
