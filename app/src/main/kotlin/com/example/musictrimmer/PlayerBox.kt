package com.example.musictrimmer

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultHttpDataSource
import com.metrolist.innertubex.extraction.ExtractedStream

class PlayerBox(context: Context) {
    private val appContext = context.applicationContext
    var player: ExoPlayer? = null
        private set

    fun play(stream: ExtractedStream) {
        player?.release()
        val dataSource = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(stream.headers)
            .setAllowCrossProtocolRedirects(true)
        player = ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .build()
            .also {
                it.setMediaItem(MediaItem.fromUri(stream.audioUrl))
                it.prepare()
                it.play()
            }
    }

    fun release() {
        player?.release()
        player = null
    }
}
