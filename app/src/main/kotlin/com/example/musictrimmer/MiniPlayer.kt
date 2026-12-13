package com.example.musictrimmer

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay

/** Plays one saved clip inside the app. */
class ClipPlayer(context: Context) {
    private val app = context.applicationContext
    private var exo: ExoPlayer? = null

    var item by mutableStateOf<Item?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(1L)
        private set

    /** Plays [clip], or pauses and resumes it if it is already loaded. */
    fun toggle(clip: Item) {
        val current = exo
        if (current != null && item?.id == clip.id) {
            if (playing) return pause()
            if (current.playbackState == Player.STATE_ENDED) seekTo(0)
            current.play()
            return
        }
        val uri = Uri.parse(clip.uri)
        if (runCatching { app.contentResolver.openFileDescriptor(uri, "r")!!.close() }.isFailure) {
            toast("File not found. It may have been moved or deleted.")
            return
        }
        stop()
        item = clip
        duration = ((clip.end - clip.start) * 1000L).coerceAtLeast(1)
        val audio = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        exo = ExoPlayer.Builder(app).build().also { p ->
            p.setAudioAttributes(audio, true)
            p.setHandleAudioBecomingNoisy(true)
            p.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                    if (player.duration > 0) duration = player.duration
                    position = player.currentPosition
                }

                override fun onPlayerError(error: PlaybackException) {
                    toast("Couldn't play this clip")
                    stop()
                }
            })
            p.setMediaItem(MediaItem.fromUri(uri))
            p.prepare()
            p.play()
        }
    }

    fun pause() {
        exo?.pause()
    }

    fun seekTo(ms: Long) {
        exo?.seekTo(ms)
        position = ms
    }

    fun tick() {
        exo?.let { position = it.currentPosition }
    }

    fun stop() {
        exo?.release()
        exo = null
        item = null
        playing = false
        position = 0
    }

    private fun toast(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniPlayer(player: ClipPlayer) {
    val clip = player.item ?: return
    val colors = MaterialTheme.colorScheme
    var scrub by remember(clip.id) { mutableStateOf<Float?>(null) }
    LaunchedEffect(player.playing) {
        while (player.playing) {
            player.tick()
            delay(200)
        }
    }
    val shown = scrub?.toLong() ?: player.position
    Surface(
        Modifier.fillMaxWidth().padding(8.dp),
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceContainerHighest,
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(clip.thumb, 14.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(clip.name.substringAfter(" - "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${time((shown / 1000).toInt())} / ${time((player.duration / 1000).toInt())}",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                FilledIconButton({ player.toggle(clip) }, Modifier.size(48.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(
                        painterResource(if (player.playing) R.drawable.ic_pause else R.drawable.ic_play),
                        if (player.playing) "Pause" else "Play",
                    )
                }
                IconButton({ player.stop() }) {
                    Icon(painterResource(R.drawable.ic_close), "Close player")
                }
            }
            val end = player.duration.toFloat()
            val at = shown.toFloat().coerceIn(0f, end)
            val sliderState = remember(clip.id, end) { SliderState(value = at, valueRange = 0f..end) }
            LaunchedEffect(at) {
                if (scrub == null) sliderState.value = at
            }
            // A slim bar and small dot: the default tall handle crowds the cover above.
            Slider(
                state = sliderState,
                onValueChange = { scrub = it },
                modifier = Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp).height(32.dp),
                onValueChangeFinished = {
                    scrub?.let { player.seekTo(it.toLong()) }
                    scrub = null
                },
                thumb = { _ -> Box(Modifier.size(14.dp).background(colors.primary, CircleShape)) },
                track = { state ->
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.outlineVariant)) {
                        Box(Modifier.fillMaxWidth(state.value / end).fillMaxHeight().background(colors.primary))
                    }
                },
            )
        }
    }
}
