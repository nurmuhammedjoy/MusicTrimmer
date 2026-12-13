package com.example.musictrimmer

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.unit.dp
import com.metrolist.innertubex.pages.SongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import kotlin.math.abs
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

@Composable
private fun App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var page by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<SongItem>()) }
    var message by remember { mutableStateOf("Search for a song") }
    var song by remember { mutableStateOf<SongItem?>(null) }
    var trimming by remember { mutableStateOf(false) }
    var start by remember { mutableIntStateOf(0) }
    var end by remember { mutableIntStateOf(30) }
    var position by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    val box = remember { PlayerBox(context) }
    DisposableEffect(Unit) { onDispose { box.release() } }

    fun startDownload() {
        val s = song ?: return
        Store.download(context, s, start, end)
        box.release()
        song = null
        page = 1
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) {
            Store.setFolder(context, it)
            startDownload()
        }
    }

    LaunchedEffect(song?.id) {
        val s = song ?: return@LaunchedEffect
        try {
            box.play(Tube.resolve(s.id))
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
        message = "Searching…"
        results = emptyList()
        scope.launch {
            try {
                results = Tube.search(query.trim())
                message = if (results.isEmpty()) "No songs found" else ""
            } catch (e: Exception) {
                message = "Search failed: ${e.message}"
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(20.dp, 12.dp, 8.dp, 8.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (page == 0) "MusicTrimmer" else "Downloads",
                Modifier.weight(1f),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            if (page == 1) IconButton({ picker.launch(null) }) { Icon(R.drawable.ic_folder, "Change folder", Muted) }
        }
        if (page == 0) {
            TextField(
                query,
                { query = it },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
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
            if (message.isNotEmpty()) Text(message, Modifier.padding(16.dp), Muted)
            LazyColumn(Modifier.weight(1f).padding(16.dp, 10.dp, 16.dp, 0.dp).clip(RoundedCornerShape(16.dp))) {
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
                Column(Modifier.padding(8.dp).clip(RoundedCornerShape(24.dp)).background(Card).padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.clickable {
                                paused = !paused
                                box.player?.playWhenReady = !paused
                            },
                            Alignment.Center,
                        ) {
                            Cover(s.thumbnail)
                            Icon(if (paused) R.drawable.ic_play else R.drawable.ic_pause, "Play or pause", Color.White)
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Line(s.title, Color.White)
                            Line("${time(start)} – ${time(end)}", Muted)
                        }
                        IconButton({ trimming = !trimming }) { Icon(R.drawable.ic_cut, "Trim", if (trimming) Accent else Color.White) }
                        FilledIconButton({
                            if (Store.folder(context) == null) picker.launch(null) else startDownload()
                        }) { Icon(R.drawable.ic_download, "Download", MaterialTheme.colorScheme.onPrimary) }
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
            if (Store.items.isEmpty()) Text("Nothing downloaded yet", Modifier.padding(16.dp), Muted)
            LazyColumn(Modifier.weight(1f)) {
                items(Store.items, key = { it.id }) { item ->
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp, 4.dp).clip(RoundedCornerShape(16.dp)).background(Chip).clickable(enabled = item.uri.isNotEmpty()) {
                            val view = Intent(Intent.ACTION_VIEW)
                                .setDataAndType(Uri.parse(item.uri), "audio/*")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            runCatching { context.startActivity(view) }
                        }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Line(item.name, Color.White)
                            Line("${item.range} • ${item.state}", Muted)
                            val busy = item.state == "Starting" || item.state == "Downloading"
                            if (busy) {
                                LinearProgressIndicator(
                                    progress = { Store.progress[item.id] ?: 0f },
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    color = Accent,
                                )
                            }
                        }
                        if (item.state == "Saved" || item.state.startsWith("Failed")) {
                            IconButton({ Store.remove(context, item) }) { Icon(R.drawable.ic_close, "Remove", Muted) }
                        }
                    }
                }
            }
        }
        NavigationBar(containerColor = Bar) {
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

@Composable
private fun Cover(url: String?) {
    val image by produceState<ImageBitmap?>(null, url) {
        value = withContext(Dispatchers.IO) {
            runCatching { URL(url).openStream().use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
        }
    }
    val shape = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp))
    image?.let { Image(it, null, shape, contentScale = ContentScale.Crop) } ?: Box(shape.background(Chip))
}

/** Fixed random-looking height (0..1) for bar [i] of one song, so it never repeats or flickers. */
private fun noise(seed: Int, i: Int): Float {
    var x = i * 374761393 + seed * 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 1023) / 1023f
}

/**
 * The whole song is on screen. Drag a side grip to move that edge, drag inside to move the clip,
 * or tap elsewhere to jump there. -/+ adjust each edge by one second. Bars are decorative.
 */
@Composable
private fun Trimmer(seed: Int, length: Int, start: Int, end: Int, position: Int, onChange: (Int, Int) -> Unit, onDone: () -> Unit) {
    val from by rememberUpdatedState(start)
    val to by rememberUpdatedState(end)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val accent = Accent
    val grip = MaterialTheme.colorScheme.onPrimary
    val idle = Muted.copy(alpha = 0.35f)
    val shortest = minOf(5, length)

    fun setStart(sec: Int) = change(sec.coerceIn(0, maxOf(0, to - shortest)), to)
    fun setEnd(sec: Int) = change(from, sec.coerceIn(minOf(length, from + shortest), length))
    fun move(sec: Int) {
        val clip = to - from
        val a = sec.coerceIn(0, maxOf(0, length - clip))
        change(a, a + clip)
    }

    Canvas(
        Modifier.fillMaxWidth().padding(top = 16.dp).height(84.dp).pointerInput(length) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val width = size.width.toFloat()
                val a = from.toFloat() / length * width
                val b = to.toFloat() / length * width
                val x = down.position.x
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
                    apply(it.position.x)
                }
                done()
            }
        },
    ) {
        val width = size.width
        val height = size.height
        val a = start.toFloat() / length * width
        val b = end.toFloat() / length * width
        val gap = 5.dp.toPx()
        val bars = (width / gap).toInt()
        for (i in 0 until bars) {
            val x = (i + 0.5f) * width / bars
            // Small detail on top of slower loud and quiet sections.
            val level = 0.6f * noise(seed, i) + 0.4f * noise(seed + 1, i / 7)
            val h = height * (0.12f + 0.7f * level)
            val color = when {
                x < a || x > b -> idle
                x <= position.toFloat() / length * width -> accent
                else -> Color.White
            }
            drawLine(color, Offset(x, (height - h) / 2), Offset(x, (height + h) / 2), 2.5.dp.toPx(), StrokeCap.Round)
        }
        drawRoundRect(accent, Offset(a, 0f), Size(b - a, height), CornerRadius(8.dp.toPx()), Stroke(2.dp.toPx()))
        listOf(a, b).forEach { x ->
            val w = 14.dp.toPx()
            val left = (x - w / 2).coerceIn(0f, width - w)
            drawRoundRect(accent, Offset(left, height * 0.25f), Size(w, height * 0.5f), CornerRadius(w / 2))
            drawLine(grip, Offset(left + w / 2, height * 0.4f), Offset(left + w / 2, height * 0.6f), 2.dp.toPx(), StrokeCap.Round)
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) {
        Stepper("Start", start) {
            setStart(start + it)
            onDone()
        }
        Stepper("End", end) {
            setEnd(end + it)
            onDone()
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
        listOf(15, 30, 60, length).distinct().filter { it <= length }.forEach { n ->
            FilterChip(
                selected = end - start == n,
                onClick = {
                    val a = start.coerceAtMost(length - n)
                    onChange(a, a + n)
                    onDone()
                },
                label = { Text(if (n == length) "Full" else "${n}s") },
            )
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, step: (Int) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ step(-1) }) { Text("−", style = MaterialTheme.typography.titleLarge) }
            Text(time(value), fontWeight = FontWeight.Bold)
            TextButton({ step(1) }) { Text("+", style = MaterialTheme.typography.titleLarge) }
        }
    }
}

