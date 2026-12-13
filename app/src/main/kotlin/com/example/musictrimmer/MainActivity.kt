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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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

/**
 * The selection frame stays still and the song scrolls under it. The strip below jumps anywhere,
 * chips and +/- set the clip length. Bar heights are decorative.
 */
@Composable
private fun Trimmer(seed: Int, length: Int, start: Int, end: Int, position: Int, onChange: (Int, Int) -> Unit, onDone: () -> Unit) {
    val clip = end - start
    val from by rememberUpdatedState(start)
    val size by rememberUpdatedState(clip)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val accent = Accent
    val idle = Muted.copy(alpha = 0.35f)
    val track = Bg
    fun moveTo(sec: Float) {
        val a = sec.roundToInt().coerceIn(0, maxOf(0, length - size))
        change(a, a + size)
    }
    fun resize(seconds: Int) {
        val n = seconds.coerceIn(minOf(5, length), length)
        val a = start.coerceAtMost(length - n)
        onChange(a, a + n)
        onDone()
    }

    Row(Modifier.fillMaxWidth().padding(6.dp, 14.dp, 6.dp, 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(time(start), color = accent, fontWeight = FontWeight.Bold)
        Text("Drag the wave", color = Muted, style = MaterialTheme.typography.labelMedium)
        Text(time(end), color = accent, fontWeight = FontWeight.Bold)
    }
    Canvas(
        Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(12.dp)).pointerInput(length) {
            var at = 0f
            detectHorizontalDragGestures(onDragStart = { at = from.toFloat() }, onDragEnd = { done() }) { pointer, dx ->
                pointer.consume()
                at = (at - dx / (this.size.width * 0.6f) * size).coerceIn(0f, maxOf(0, length - size).toFloat())
                moveTo(at)
            }
        },
    ) {
        val width = this.size.width
        val height = this.size.height
        val left = width * 0.2f
        val frame = width * 0.6f
        val gap = 7.dp.toPx()
        val perPx = clip / frame
        val offset = start / perPx - left
        for (i in (offset / gap).toInt()..((offset + width) / gap).toInt()) {
            val x = i * gap - offset
            val sec = start + (x - left) * perPx
            if (sec < 0 || sec > length) continue
            val noise = abs((seed + i * 7919) * 31 % 97) / 97f
            val h = height * (0.2f + 0.55f * noise)
            val color = when {
                x < left || x > left + frame -> idle
                sec <= position -> accent
                else -> Color.White
            }
            drawLine(color, Offset(x, (height - h) / 2), Offset(x, (height + h) / 2), 3.5.dp.toPx(), StrokeCap.Round)
        }
        drawRoundRect(accent, Offset(left, 2.dp.toPx()), Size(frame, height - 4.dp.toPx()), CornerRadius(12.dp.toPx()), Stroke(3.dp.toPx()))
    }
    Canvas(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(28.dp)
            .pointerInput(length) {
                detectTapGestures { moveTo(it.x / this.size.width * length - size / 2f); done() }
            }
            .pointerInput(length) {
                detectHorizontalDragGestures(onDragEnd = { done() }) { pointer, _ ->
                    pointer.consume()
                    moveTo(pointer.position.x / this.size.width * length - size / 2f)
                }
            },
    ) {
        val y = this.size.height / 2
        drawLine(track, Offset(0f, y), Offset(this.size.width, y), 6.dp.toPx(), StrokeCap.Round)
        val a = start.toFloat() / length * this.size.width
        val b = end.toFloat() / length * this.size.width
        drawLine(accent, Offset(a, y), Offset(maxOf(b, a + 1f), y), 8.dp.toPx(), StrokeCap.Round)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        listOf(15, 30, 60).filter { it <= length }.forEach {
            FilterChip(clip == it, { resize(it) }, { Text("${it}s") })
        }
        FilterChip(clip == length, { resize(length) }, { Text("Full") })
    }
    Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
        FilledTonalButton({ resize(clip - 1) }) { Text("−1s") }
        Text(time(clip), Modifier.padding(horizontal = 20.dp), fontWeight = FontWeight.Bold)
        FilledTonalButton({ resize(clip + 1) }) { Text("+1s") }
    }
}
