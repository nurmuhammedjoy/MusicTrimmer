package com.example.demo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.innertubex.extraction.ExtractedStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var playerBox: PlayerBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playerBox = PlayerBox(this)
        setContent { DemoScreen(playerBox) }
    }

    override fun onDestroy() {
        playerBox.release()
        super.onDestroy()
    }
}

@Composable
private fun DemoScreen(playerBox: PlayerBox) {
    var input by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("idle") }
    var stream by remember { mutableStateOf<ExtractedStream?>(null) }
    var position by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(playerBox) {
        while (true) {
            position = playerBox.player?.currentPosition?.coerceAtLeast(0L) ?: 0L
            delay(500)
        }
    }

    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("video id or url") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    scope.launch {
                        status = "resolving..."
                        try {
                            val id = Tube.parseVideoId(input)
                            val resolved = Tube.resolve(id)
                            stream = resolved
                            playerBox.play(resolved)
                            status = "${resolved.itag} ${resolved.bitrate?.div(1000) ?: 0}kbps ${resolved.clientName}"
                        } catch (error: Exception) {
                            stream = null
                            status = "error: ${error.message ?: error.javaClass.simpleName}"
                        }
                    }
                }) { Text("Load") }
                Text(
                    status,
                    Modifier.weight(1f).padding(start = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) { }
            Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stream?.mediaMetadata?.title ?: "title", style = MaterialTheme.typography.titleSmall)
                            Text(stream?.mediaMetadata?.author ?: "author", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            playerBox.player?.let { if (it.isPlaying) it.pause() else it.play() }
                        }, enabled = playerBox.player != null) {
                            Text(if (playerBox.player?.isPlaying == true) "Pause" else "Play")
                        }
                    }
                    val duration = playerBox.player?.duration?.takeIf { it > 0 } ?: 0L
                    val progress = if (duration > 0L) position.toFloat() / duration else 0f
                    LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                }
            }
        }
    }
}
