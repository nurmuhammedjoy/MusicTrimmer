package com.example.musictrimmer

import android.util.Log
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogEvent
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.charts
import com.metrolist.innertubex.pages.home
import com.metrolist.innertubex.pages.searchPage
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

object Tube {
    private val logger = InnerTubeLogger { event: InnerTubeLogEvent ->
        // Library messages and details can contain signed URLs or other sensitive data.
        Log.d("InnerTube", "${event.level} ${event.tag}")
    }

    private val http = HttpClient(OkHttp) {
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = 60_000
            connectTimeoutMillis = 10_000
        }
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }
    private val tube = InnerTube(http, logger = logger)
    private val cipher = YouTubeCipherService(http, logger = logger)
    private val config = YtConfigParserImpl(http, tube, logger = logger, cipherService = cipher)
    private val extractor = InnerTubeExtractor(config, cipher, tube, logger = logger)

    // Playback uses direct files. Downloads additionally accept bounded-range formats.
    private val playbackHints = ContentHints().withStreamCapabilities(
        allowHls = false,
        allowSabr = false,
        allowBoundedRange = false,
    )
    private val downloadHints = ContentHints().withStreamCapabilities(
        allowHls = false,
        allowSabr = false,
        allowBoundedRange = true,
    )

    suspend fun search(query: String): List<SongItem> =
        tube.searchPage(query, SearchFilter.SONGS).items
            .filterIsInstance<SongItem>()
            .distinctBy { it.id } // LazyColumn keys must be unique or it crashes

    /** Home feed songs for the empty state, with charts as a fallback. */
    suspend fun home(): List<SongItem> {
        val songs = tube.home().sections.flatMap { it.items }.filterIsInstance<SongItem>()
        val source = songs.ifEmpty { tube.charts().sections.flatMap { it.items }.filterIsInstance<SongItem>() }
        return source.distinctBy { it.id }
    }

    fun parseVideoId(input: String): String {
        val value = input.trim()
        val id = when {
            Regex("^[A-Za-z0-9_-]{11}$").matches(value) -> value
            else -> Regex("^(?:https?://)?(?:www\\.)?(?:youtube\\.com/watch\\?v=|youtu\\.be/)([A-Za-z0-9_-]{11})(?:[&#?/].*)?$")
                .matchEntire(value)?.groupValues?.get(1)
        }
        return id ?: throw IllegalArgumentException("Enter an 11-character video id or YouTube URL")
    }

    suspend fun resolve(videoId: String): ExtractedStream = resolve(videoId, playbackHints)

    suspend fun resolveForDownload(videoId: String): ExtractedStream = resolve(videoId, downloadHints)

    private suspend fun resolve(videoId: String, hints: ContentHints): ExtractedStream {
        val stream = try {
            extractor.extract(
                videoId = videoId,
                hints = hints,
                excludedClients = emptySet(),
                audioQuality = AudioQuality.HIGH,
                clientPlaybackNonce = generateClientPlaybackNonce(),
            ) ?: error("No stream returned")
        } catch (exception: StreamResolveException) {
            val attempts = exception.diagnostics?.attempts.orEmpty().take(3)
                .joinToString(separator = "\n") { "${it.clientName}: ${it.outcome}" }
            val detail = if (attempts.isEmpty()) "" else "\n$attempts"
            throw IllegalStateException("${exception.reason}$detail", exception)
        }
        if (!stream.audioUrl.startsWith("https://")) {
            throw IllegalStateException("Unsupported audio URL scheme: ${stream.audioUrl.substringBefore(':')}")
        }
        return stream
    }
}
