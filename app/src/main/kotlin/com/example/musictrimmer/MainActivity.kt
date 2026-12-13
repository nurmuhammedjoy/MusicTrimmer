package com.example.musictrimmer

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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

private val Bg = Color(0xFF212328)
private val Chip = Color(0xFF2C3036)
private val Card = Color(0xFF4A100D)
private val Playing = Color(0xFFADD2FF)
private val Yellow = Color(0xFFFFD600)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.load(this)
        setContent {
            MaterialTheme(darkColorScheme(background = Bg, surface = Bg, primary = Color.White, onPrimary = Color.Black)) {
                Surface { App() }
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

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.padding(16.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Search", "Downloads").forEachIndexed { i, label ->
                Text(
                    label,
                    Modifier.clip(RoundedCornerShape(10.dp)).background(if (page == i) Color.White else Chip)
                        .clickable { page = i }.padding(18.dp, 10.dp),
                    color = if (page == i) Color.Black else Color.White,
                )
            }
        }
        if (page == 0) {
            TextField(
                query,
                { query = it },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                placeholder = { Text("Search…") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Chip,
                    unfocusedContainerColor = Chip,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
            )
            if (message.isNotEmpty()) Text(message, Modifier.padding(16.dp), Color.Gray)
            LazyColumn(Modifier.weight(1f)) {
                items(results, key = { it.id }) { s ->
                    val active = s.id == song?.id
                    Row(
                        Modifier.fillMaxWidth().background(if (active) Chip else Bg).clickable {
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
                        }.padding(16.dp, 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Cover(s.thumbnail)
                        Column(Modifier.padding(start = 14.dp)) {
                            Line(s.title, if (active) Playing else Color.White)
                            Line(
                                s.artists.joinToString(", ") { it.name } +
                                    (s.durationSeconds?.let { " • ${time(it)}" } ?: ""),
                                Color.Gray,
                            )
                        }
                    }
                }
            }
            song?.let { s ->
                val length = s.durationSeconds ?: 600
                Column(Modifier.padding(8.dp).clip(RoundedCornerShape(24.dp)).background(Card).padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.clickable {
                                paused = !paused
                                box.player?.playWhenReady = !paused
                            },
                            Alignment.Center,
                        ) {
                            Cover(s.thumbnail)
                            Text(if (paused) "▶" else "❚❚", color = Color.White)
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Line(s.title, Color.White)
                            Line("${time(start)} – ${time(end)}", Color.LightGray)
                        }
                        TextButton({ trimming = !trimming }) { Text("✂", style = MaterialTheme.typography.headlineSmall) }
                        TextButton({
                            if (Store.folder(context) == null) picker.launch(null) else startDownload()
                        }) { Text("✓", style = MaterialTheme.typography.headlineMedium) }
                    }
                    if (trimming) {
                        Trimmer(length, start, end, position) { a, b ->
                            start = a
                            end = b
                        }
                    }
                }
            }
        } else {
            TextButton({ picker.launch(null) }, Modifier.padding(horizontal = 8.dp)) { Text("Change folder") }
            if (Store.items.isEmpty()) Text("Nothing downloaded yet", Modifier.padding(16.dp), Color.Gray)
            LazyColumn(Modifier.weight(1f)) {
                items(Store.items, key = { it.id }) { item ->
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = item.uri.isNotEmpty()) {
                            val view = Intent(Intent.ACTION_VIEW)
                                .setDataAndType(Uri.parse(item.uri), "audio/*")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            runCatching { context.startActivity(view) }
                        }.padding(16.dp, 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Line(item.name, Color.White)
                            Line("${item.range} • ${item.state}", Color.Gray)
                            val busy = item.state == "Starting" || item.state == "Downloading"
                            if (busy) {
                                LinearProgressIndicator(
                                    progress = { Store.progress[item.id] ?: 0f },
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    color = Yellow,
                                )
                            }
                        }
                        if (item.state == "Saved" || item.state.startsWith("Failed")) {
                            TextButton({ Store.remove(context, item) }) { Text("✕") }
                        }
                    }
                }
            }
        }
    }
}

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

/** Whole song as bars; drag either yellow handle. Bar heights are decorative. */
@Composable
private fun Trimmer(length: Int, start: Int, end: Int, position: Int, onChange: (Int, Int) -> Unit) {
    val from by rememberUpdatedState(start)
    val to by rememberUpdatedState(end)
    val change by rememberUpdatedState(onChange)
    Canvas(
        Modifier.fillMaxWidth().padding(8.dp, 14.dp, 8.dp, 4.dp).height(64.dp).pointerInput(length) {
            var left = true
            var x = 0f
            detectHorizontalDragGestures(onDragStart = {
                x = it.x
                val sec = x / size.width * length
                left = abs(sec - from) <= abs(sec - to)
            }) { pointer, dx ->
                pointer.consume()
                x += dx
                val sec = (x / size.width * length).roundToInt().coerceIn(0, length)
                if (left) change(minOf(sec, to - 1), to) else change(from, maxOf(sec, from + 1))
            }
        },
    ) {
        val bars = 48
        repeat(bars) {
            val sec = (it + 0.5f) / bars * length
            val x = (it + 0.5f) / bars * size.width
            val h = size.height * if (it % 2 == 0) 0.65f else 0.4f
            val color = when {
                sec < start || sec > end -> Color.White.copy(alpha = 0.12f)
                sec <= position -> Color.White
                else -> Color.White.copy(alpha = 0.4f)
            }
            drawLine(color, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), 3.dp.toPx(), StrokeCap.Round)
        }
        listOf(start, end).forEach {
            val x = it.toFloat() / length * size.width
            drawLine(Yellow, Offset(x, 0f), Offset(x, size.height), 4.dp.toPx(), StrokeCap.Round)
        }
    }
}
