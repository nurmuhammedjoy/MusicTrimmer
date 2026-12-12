package com.example.demo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.innertubex.pages.SongItem
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GrabScreen() }
    }
}

@Composable
private fun GrabScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SongItem>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("idle") }
    var folder by remember { mutableStateOf(Saver.savedTree(context)) }
    val rowStatus = remember { mutableStateMapOf<String, String>() }
    val player = remember { PlayerBox(context) }
    DisposableEffect(Unit) { onDispose { player.release() } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            Saver.rememberTree(context, uri)
            folder = uri
        }
    }

    fun search() {
        val text = query.trim()
        if (text.isEmpty() || busy) return
        busy = true
        status = "searching..."
        scope.launch {
            try {
                results = Tube.search(text)
                status = "${results.size} songs"
            } catch (error: Exception) {
                results = emptyList()
                status = "error: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    fun save(song: SongItem) {
        val target = folder ?: return
        if (rowStatus[song.id] == "resolving..." || rowStatus[song.id] == "downloading...") return
        rowStatus[song.id] = "resolving..."
        scope.launch {
            try {
                val stream = Tube.resolve(song.id)
                val artist = song.artists.joinToString(", ") { it.name }
                val name = Saver.fileName(listOfNotNull(artist.takeIf { it.isNotBlank() }, song.title).joinToString(" - "))
                Saver.save(context, target, stream, name) { rowStatus[song.id] = it }
            } catch (error: Exception) {
                rowStatus[song.id] = "error: ${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { picker.launch(null) }) { Text("Folder") }
                Text(
                    folder?.let { Saver.folderLabel(it) } ?: "pick a download folder",
                    Modifier.weight(1f).padding(start = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("search songs") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { search() }, enabled = !busy && query.isNotBlank()) {
                    Text(if (busy) "wait" else "Search")
                }
                Text(
                    status,
                    Modifier.weight(1f).padding(start = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                )
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(results, key = { it.id }) { song ->
                    SongRow(
                        song = song,
                        note = rowStatus[song.id],
                        canSave = folder != null,
                        onPlay = {
                            scope.launch {
                                try {
                                    player.play(Tube.resolve(song.id))
                                    status = "playing ${song.title}"
                                } catch (error: Exception) {
                                    status = "error: ${error.message ?: error.javaClass.simpleName}"
                                }
                            }
                        },
                        onSave = { save(song) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SongRow(
    song: SongItem,
    note: String?,
    canSave: Boolean,
    onPlay: () -> Unit,
    onSave: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    song.artists.joinToString(", ") { it.name },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onSave, enabled = canSave) { Text("Save") }
        }
        if (note != null) Text(note, style = MaterialTheme.typography.labelSmall)
    }
}
