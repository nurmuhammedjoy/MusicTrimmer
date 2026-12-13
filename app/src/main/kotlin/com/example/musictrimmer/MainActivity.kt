package com.example.musictrimmer

import android.Manifest
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.content.pm.PackageManager
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.innertubex.pages.SongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import kotlin.math.roundToInt

private val Bg @Composable get() = MaterialTheme.colorScheme.background
private val Bar @Composable get() = MaterialTheme.colorScheme.surfaceContainer
private val Chip @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh
private val Card @Composable get() = MaterialTheme.colorScheme.surfaceContainerHighest
private val Muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val Accent @Composable get() = MaterialTheme.colorScheme.primary

/** Wallpaper colors on Android 12+, a fixed violet scheme below that. */
@Composable
private fun colors(): ColorScheme =
    if (Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(LocalContext.current)
    else darkColorScheme(
        primary = Color(0xFFB4A9FF),
        onPrimary = Color(0xFF211560),
        secondaryContainer = Color(0xFF393370),
        background = Color(0xFF101116),
        surface = Color(0xFF101116),
        surfaceContainer = Color(0xFF17181F),
        surfaceContainerHigh = Color(0xFF1D1F27),
        surfaceContainerHighest = Color(0xFF252733),
    )

class MainActivity : ComponentActivity() {
    /** Set by App so the preview stops instead of playing in the background. */
    var onStopCallback: (() -> Unit)? = null

    override fun onStop() {
        super.onStop()
        onStopCallback?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.load(this)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent {
            MaterialTheme(colors()) {
                Surface(color = Bg) { App() }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var page by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<SongItem>()) }
    var message by remember { mutableStateOf("Search for a song") }
    var homeLoading by remember { mutableStateOf(true) }
    var song by remember { mutableStateOf<SongItem?>(null) }
    var trimming by remember { mutableStateOf(false) }
    var start by remember { mutableIntStateOf(0) }
    var end by remember { mutableIntStateOf(30) }
    var position by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val searchList = rememberLazyListState()
    val downloadList = rememberLazyListState()
    val box = remember { PlayerBox(context) }
    DisposableEffect(Unit) { onDispose { box.release() } }
    val clips = remember { ClipPlayer(context) }
    DisposableEffect(Unit) { onDispose { clips.stop() } }
    // Only one of the preview and the saved clip plays at a time.
    LaunchedEffect(clips.playing) {
        if (clips.playing) {
            box.player?.playWhenReady = false
            paused = true
        }
    }
    LaunchedEffect(page) { if (page != 1) clips.pause() }
    // Stop when the playing clip is removed or deleted.
    val gone = clips.item?.let { clip -> Store.items.none { it.id == clip.id } } == true
    LaunchedEffect(gone) { if (gone) clips.stop() }

    val activity = context as? MainActivity
    DisposableEffect(activity) {
        activity?.onStopCallback = {
            box.player?.playWhenReady = false
            paused = true
            clips.pause()
        }
        onDispose { activity?.onStopCallback = null }
    }

    var folderSheet by remember { mutableStateOf(false) }

    fun startSelectedDownload(s: SongItem, from: Int, to: Int) {
        Store.download(context, s, from, to)
        box.release()
        song = null
        page = 1
        downloadList.requestScrollToItem(0)
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        song?.let { startSelectedDownload(it, start, end) }
    }
    fun startDownload() {
        val s = song ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startSelectedDownload(s, start, end)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) {
            Store.setFolder(context, it)
            folderSheet = false
            // Changing the folder from Downloads must not start a download.
            if (page == 0) startDownload()
        }
    }
    if (folderSheet) {
        // Open the system screen in Music, where a folder is allowed.
        val music = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
        FolderSheet({ picker.launch(music) }) { folderSheet = false }
    }

    LaunchedEffect(Unit) {
        // Home feed gives the app something to show before the first search.
        try {
            val picks = Tube.home()
            if (query.isBlank() && picks.isNotEmpty()) {
                results = picks
                message = ""
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Leave the search prompt alone when the home feed fails.
        } finally {
            homeLoading = false
        }
    }

    LaunchedEffect(song?.id) {
        val s = song ?: return@LaunchedEffect
        try {
            box.play(Tube.resolve(s.id))
            box.player?.playWhenReady = !paused
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "Preview failed: ${e.message}"
        }
        while (true) {
            box.player?.let {
                val ms = it.currentPosition
                if (ms < start * 1000L - 500 || ms >= end * 1000L) it.seekTo(start * 1000L)
                position = (ms / 1000).toInt()
            }
            delay(200)
        }
    }

    fun search() {
        focus.clearFocus()
        if (query.isBlank()) return
        message = ""
        searching = true
        results = emptyList()
        scope.launch {
            try {
                results = Tube.search(query.trim())
                message = if (results.isEmpty()) "No songs found" else ""
            } catch (e: Exception) {
                message = "Search failed: ${e.message}"
            } finally {
                searching = false
            }
        }
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)) {
        if (page == 0) {
            TextField(
                query,
                { query = it },
                Modifier.fillMaxWidth().padding(start = 16.dp, top = 24.dp, end = 16.dp),
                placeholder = { Text("Search songs", color = Muted) },
                leadingIcon = { Icon(R.drawable.ic_search, null, Muted) },
                singleLine = true,
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Chip,
                    unfocusedContainerColor = Chip,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
            )
            if (message.isNotEmpty() && !homeLoading) Text(message, Modifier.padding(16.dp), Muted)
            LazyColumn(state = searchList, modifier = Modifier.weight(1f).padding(16.dp, 10.dp, 16.dp, 0.dp).clip(RoundedCornerShape(16.dp))) {
                if (searching || (homeLoading && query.isBlank())) item {
                    Box(Modifier.fillParentMaxSize(), Alignment.Center) {
                        CircularProgressIndicator(color = Accent)
                    }
                }
                items(results, key = { it.id }) { s ->
                    val active = s.id == song?.id
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (active) Chip else Bg).clickable {
                            focus.clearFocus()
                            if (!active) {
                                box.release()
                                start = 0
                                end = minOf(30, s.durationSeconds ?: 30)
                                position = 0
                                paused = false
                                trimming = false
                                message = ""
                                song = s
                            }
                        }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Cover(s.thumbnail)
                        Column(Modifier.padding(start = 14.dp)) {
                            Line(s.title, if (active) Accent else Color.White)
                            Line(
                                s.artists.joinToString(", ") { it.name } +
                                    (s.durationSeconds?.let { " • ${time(it)}" } ?: ""),
                                Muted,
                            )
                        }
                    }
                }
            }
            song?.let { s ->
                val length = s.durationSeconds ?: 600
                // 24dp card - 10dp padding = 14dp for everything inside.
                val inner = RoundedCornerShape(14.dp)
                Column(Modifier.padding(8.dp).clip(RoundedCornerShape(24.dp)).background(Card).padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.clip(inner).clickable {
                                paused = !paused
                                box.player?.playWhenReady = !paused
                            },
                            Alignment.Center,
                        ) {
                            Cover(s.thumbnail, 14.dp)
                            // Scrim keeps the icon readable on busy artwork.
                            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.35f)))
                            Icon(if (paused) R.drawable.ic_play else R.drawable.ic_pause, "Play or pause", Color.White)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Line(s.title, Color.White)
                            Line("${time(start)} – ${time(end)}", Muted)
                        }
                        FilledTonalIconButton({ trimming = !trimming }, Modifier.size(48.dp), shape = inner) {
                            Icon(R.drawable.ic_cut, "Trim", if (trimming) Accent else Color.White)
                        }
                        Spacer(Modifier.width(6.dp))
                        FilledIconButton(
                            { if (Store.canDownload(context)) startDownload() else folderSheet = true },
                            Modifier.size(48.dp),
                            shape = inner,
                        ) { Icon(R.drawable.ic_download, "Download", MaterialTheme.colorScheme.onPrimary) }
                    }
                    if (trimming) {
                        Trimmer(s.id.hashCode(), length, start, end, position, { a, b ->
                            start = a
                            end = b
                        }) { box.player?.seekTo(start * 1000L) }
                    }
                }
            }
        } else {
            Downloads(downloadList, Modifier.weight(1f), clips, { folderSheet = true }) { page = 0 }
        }
        NavigationBar(containerColor = Bar, windowInsets = WindowInsets.navigationBarsIgnoringVisibility) {
            listOf("Search" to R.drawable.ic_search, "Downloads" to R.drawable.ic_download).forEachIndexed { i, (label, icon) ->
                NavigationBarItem(
                    selected = page == i,
                    onClick = { page = i },
                    icon = { Icon(icon, null, if (page == i) Accent else Muted) },
                    label = { Text(label) },
                )
            }
        }
    }
}

@Composable
private fun Icon(id: Int, label: String?, tint: Color) =
    androidx.compose.material3.Icon(painterResource(id), label, tint = tint)

@Composable
private fun Line(text: String, color: Color) =
    Text(text, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)

private val covers = LruCache<String, ImageBitmap>(100)

@Composable
internal fun Cover(url: String?, radius: Dp = 8.dp) {
    val key = url.orEmpty()
    val image by produceState(covers.get(key), key) {
        value = covers.get(key) ?: withContext(Dispatchers.IO) {
            runCatching { URL(key).openStream().use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
        }?.also { covers.put(key, it) }
    }
    val shape = Modifier.size(52.dp).clip(RoundedCornerShape(radius))
    image?.let { Image(it, null, shape, contentScale = ContentScale.Crop) }
        ?: Box(shape.background(MaterialTheme.colorScheme.surfaceContainerHighest))
}

/** Fixed random-looking value (0..1) for bar [i] of one song. */
private fun noise(seed: Int, i: Int): Float {
    var x = i * 374761393 + seed * 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 1023) / 1023f
}

/**
 * The whole song is on screen. Drag a handle to move that edge, drag inside to move the clip,
 * or tap elsewhere to jump there. Bars are decorative.
 */
@Composable
private fun Trimmer(seed: Int, length: Int, start: Int, end: Int, position: Int, onChange: (Int, Int) -> Unit, onDone: () -> Unit) {
    val from by rememberUpdatedState(start)
    val to by rememberUpdatedState(end)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val accent = Accent
    val grip = MaterialTheme.colorScheme.onPrimary
    val surface = Card
    val idle = Muted.copy(alpha = 0.3f)
    val shortest = minOf(5, length)
    val handle = 16.dp

    fun setStart(sec: Int) = change(sec.coerceIn(0, maxOf(0, to - shortest)), to)
    fun setEnd(sec: Int) = change(from, sec.coerceIn(minOf(length, from + shortest), length))
    fun move(sec: Int) {
        val clip = to - from
        val a = sec.coerceIn(0, maxOf(0, length - clip))
        change(a, a + clip)
    }

    Canvas(
        Modifier.fillMaxWidth().padding(top = 10.dp).height(56.dp).pointerInput(length) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                // The timeline is inset by one handle on each side.
                val inset = handle.toPx()
                val width = size.width - 2 * inset
                val a = from.toFloat() / length * width
                val b = to.toFloat() / length * width
                val x = down.position.x - inset
                // Narrow clips keep their middle free for moving.
                val inner = minOf(24.dp.toPx(), (b - a) / 3)
                val outer = 32.dp.toPx()
                val edge = when {
                    x >= a - outer && x <= a + inner -> -1
                    x >= b - inner && x <= b + outer -> 1
                    else -> 0
                }
                fun secondsAt(px: Float) = px / width * length
                val offset = when {
                    edge < 0 -> secondsAt(x) - from
                    edge > 0 -> secondsAt(x) - to
                    x in a..b -> secondsAt(x) - from
                    else -> (to - from) / 2f
                }
                fun apply(px: Float) {
                    val sec = (secondsAt(px) - offset).roundToInt()
                    if (edge < 0) setStart(sec) else if (edge > 0) setEnd(sec) else move(sec)
                }
                apply(x)
                horizontalDrag(down.id) {
                    it.consume()
                    apply(it.position.x - inset)
                }
                done()
            }
        },
    ) {
        val inset = handle.toPx()
        val width = size.width - 2 * inset
        val height = size.height
        val a = inset + start.toFloat() / length * width
        val b = inset + end.toFloat() / length * width
        val now = inset + position.toFloat() / length * width
        val line = 3.dp.toPx()

        // One solid frame: accent block, then the middle painted back to the card color.
        drawRoundRect(accent, Offset(a - inset, 0f), Size(b - a + 2 * inset, height), CornerRadius(14.dp.toPx()))
        drawRoundRect(surface, Offset(a, line), Size(b - a, height - 2 * line), CornerRadius(4.dp.toPx()))

        // Fewer, thicker bars with uneven heights.
        val bars = (width / 6.dp.toPx()).toInt()
        for (i in 0 until bars) {
            val x = inset + (i + 0.5f) * width / bars
            val level = 0.5f * noise(seed, i) + 0.25f * noise(seed, i - 1) + 0.25f * noise(seed + 1, i / 6)
            val h = height * (0.1f + 0.6f * level)
            val color = when {
                x < a || x > b -> idle
                x <= now -> accent
                else -> Color.White
            }
            drawLine(color, Offset(x, (height - h) / 2), Offset(x, (height + h) / 2), 3.dp.toPx(), StrokeCap.Round)
        }

        // Grip marks on the two handles.
        listOf(a - inset / 2, b + inset / 2).forEach { x ->
            drawLine(grip, Offset(x, height * 0.36f), Offset(x, height * 0.64f), line, StrokeCap.Round)
        }
    }
}


