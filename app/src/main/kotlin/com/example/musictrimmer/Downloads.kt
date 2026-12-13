package com.example.musictrimmer

import android.app.ActivityOptions
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun Downloads(list: LazyListState, modifier: Modifier, player: ClipPlayer, onFolder: () -> Unit, onFind: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val items = Store.items
    Column(modifier) {
        Column(Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 4.dp)) {
            Text("Downloads", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            val saved = items.filter { it.uri.isNotEmpty() }
            val bytes = saved.sumOf { it.size }
            Text(
                (if (saved.size == 1) "1 clip" else "${saved.size} clips") +
                    if (bytes > 0) " • ${Formatter.formatShortFileSize(context, bytes)}" else "",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            AssistChip(
                onClick = onFolder,
                label = { Text(Store.folderName.ifEmpty { "Choose folder" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.padding(top = 4.dp),
                leadingIcon = { Glyph(R.drawable.ic_folder, "Save folder") },
            )
        }
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                Box(Modifier.size(88.dp).clip(CircleShape).background(colors.secondaryContainer), Alignment.Center) {
                    Glyph(R.drawable.ic_download, null)
                }
                Text("No clips yet", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                Text("Trim a song and it shows up here", color = colors.onSurfaceVariant)
                FilledTonalButton(onFind, Modifier.padding(top = 16.dp)) { Text("Find a song") }
            }
            return@Column
        }
        val groups = listOf(
            "In progress" to items.filter { it.active },
            "Needs attention" to items.filter { it.failed },
            "Saved" to items.filter { !it.active && !it.failed },
        )
        LazyColumn(state = list, modifier = Modifier.weight(1f), contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 12.dp)) {
            groups.forEach { (title, rows) ->
                if (rows.isEmpty()) return@forEach
                // A lone "Saved" header only repeats the page title.
                if (title != "Saved" || rows.size < items.size) item(key = title) {
                    Row(
                        Modifier.animateItem().fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(title, Modifier.weight(1f), color = colors.primary, style = MaterialTheme.typography.labelLarge)
                        if (title == "Needs attention" && rows.size > 1) {
                            TextButton({ rows.forEach { Store.remove(context, it) } }) { Text("Clear all") }
                        }
                    }
                }
                items(rows, key = { it.id }) { Clip(it, player, Modifier.animateItem().padding(bottom = 8.dp)) }
            }
        }
        MiniPlayer(player)
    }
}

@Composable
private fun Clip(item: Item, player: ClipPlayer, modifier: Modifier) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val saved = !item.active && !item.failed
    val current = player.item?.id == item.id
    val playing = current && player.playing
    Surface(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).clickable(enabled = saved) { player.toggle(item) },
        shape = RoundedCornerShape(22.dp),
        color = if (current) colors.secondaryContainer else colors.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(contentAlignment = Alignment.Center) {
                    Cover(item.thumb, 12.dp)
                    if (saved) {
                        Box(Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), Alignment.Center) {
                            Icon(
                                painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                                if (playing) "Pause" else "Play",
                                Modifier.size(18.dp),
                                Color.White,
                            )
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        item.name.substringAfter(" - "),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        item.name.substringBefore(" - "),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                    val percent = ((Store.progress[item.id] ?: 0f) * 100).toInt()
                    val status = when {
                        item.failed -> reason(item.state)
                        item.state == "Downloading" -> "Downloading $percent%"
                        item.state == "Starting" -> "Preparing…"
                        item.state == "Saving" -> "Trimming and saving…"
                        item.size > 0 -> Formatter.formatShortFileSize(context, item.size)
                        else -> "Saved"
                    }
                    Text(
                        "${item.range} • $status",
                        maxLines = 2,
                        color = if (item.failed) colors.error else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (item.active) {
                    IconButton({ Store.remove(context, item) }) { Glyph(R.drawable.ic_close, "Cancel") }
                } else if (item.failed) {
                    if (item.songId.isNotEmpty()) {
                        FilledTonalIconButton({ Store.retry(context, item) }) { Glyph(R.drawable.ic_retry, "Retry") }
                    }
                    IconButton({ Store.remove(context, item) }) { Glyph(R.drawable.ic_close, "Dismiss") }
                } else {
                    Box {
                        IconButton({ menu = true }) { Glyph(R.drawable.ic_more, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Open with…") }, { menu = false; player.pause(); open(context, item) })
                            DropdownMenuItem({ Text("Share") }, { menu = false; share(context, item) })
                            DropdownMenuItem({ Text("Remove from list") }, { menu = false; Store.remove(context, item) })
                            DropdownMenuItem({ Text("Delete file", color = colors.error) }, { menu = false; confirm = true })
                        }
                    }
                }
            }
            if (item.active) {
                val bar = Modifier.fillMaxWidth().padding(top = 10.dp).height(6.dp).clip(CircleShape)
                if (item.state == "Downloading") {
                    LinearProgressIndicator(
                        progress = { Store.progress[item.id] ?: 0f },
                        modifier = bar,
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = bar,
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                    )
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete this clip?") },
        text = { Text("The audio file is removed from your folder.") },
        confirmButton = { TextButton({ confirm = false; Store.deleteFile(context, item) }) { Text("Delete") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Glyph(id: Int, label: String?) =
    Icon(painterResource(id), label, tint = MaterialTheme.colorScheme.onSurfaceVariant)

private fun reason(state: String): String {
    val raw = state.removePrefix("Failed: ")
    return when {
        listOf("reset", "dropped", "abort").any { raw.contains(it, true) } -> "Connection lost"
        raw.contains("resolve host", true) -> "No internet"
        raw.contains("timeout", true) || raw.contains("timed out", true) -> "Timed out"
        else -> "Failed: ${raw.lineSequence().first()}"
    }
}

private fun open(c: Context, item: Item) {
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(item.uri), "audio/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val readable = runCatching { c.contentResolver.openFileDescriptor(Uri.parse(item.uri), "r")!!.close() }.isSuccess
    if (!readable) toast(c, "File not found. It may have been moved or deleted.")
    else runCatching { launchStill(c, view) }.onFailure { toast(c, "No app can play this file") }
}

/** Starts a system sheet with no window transition, so the app behind it stays where it is. */
private fun launchStill(c: Context, intent: Intent) = c.startActivity(
    intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION),
    ActivityOptions.makeCustomAnimation(c, 0, 0).toBundle(),
)

private fun toast(c: Context, text: String) = Toast.makeText(c, text, Toast.LENGTH_SHORT).show()

private fun share(c: Context, item: Item) {
    val uri = Uri.parse(item.uri)
    val send = Intent(Intent.ACTION_SEND)
        .setType("audio/*")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(item.name, uri)
    runCatching { launchStill(c, Intent.createChooser(send, "Share clip")) }
}

