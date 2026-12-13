package com.example.musictrimmer

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.pages.SongItem
import io.github.yuroyami.kiteaudio.codec.AudioDecoder
import io.github.yuroyami.kiteaudio.codec.AudioKodec
import io.github.yuroyami.kiteaudio.codec.EncodeTarget
import io.github.yuroyami.kiteaudio.core.AudioFormat
import io.github.yuroyami.kiteaudio.core.PcmSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

data class Item(
   val id: Long, val name: String, val range: String, val state: String, val uri: String = "",
    val songId: String = "", val thumb: String = "", val start: Int = 0, val end: Int = 0, val size: Long = 0,
) {
    val active get() = state == "Starting" || state == "Downloading" || state == "Saving"
    val failed get() = state.startsWith("Failed")
}

fun time(sec: Int) = "%d:%02d".format(sec / 60, sec % 60)

/** Download list: survives screen changes, finished rows survive restarts. */
object Store {
    val items = mutableStateListOf<Item>()
    val progress = mutableStateMapOf<Long, Float>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loaded = false

    /** Shown on the Downloads page; empty until a folder is picked. */
    var folderName by mutableStateOf("")
        private set

    private fun readFolderName(c: Context) {
        val tree = folder(c)
        if (tree == null) {
            folderName = if (Build.VERSION.SDK_INT >= 29) DEFAULT_FOLDER else ""
            return
        }
        folderName = runCatching {
            val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val column = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            c.contentResolver.query(doc, column, null, null, null)!!.use { it.moveToFirst(); it.getString(0) }
        }.getOrDefault("Selected folder")
    }

    private fun prefs(c: Context) = c.getSharedPreferences("store", 0)
    fun folder(c: Context): Uri? = prefs(c).getString("tree", null)?.let(Uri::parse)

    fun setFolder(c: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { c.contentResolver.takePersistableUriPermission(uri, flags) }
        prefs(c).edit().putString("tree", uri.toString()).apply()
        readFolderName(c)
    }

    /** Android 10+ can save to Music without asking for a folder. */
    fun canDownload(c: Context) = Build.VERSION.SDK_INT >= 29 || folder(c) != null

    fun useDefaultFolder(c: Context) {
        prefs(c).edit().remove("tree").apply()
        readFolderName(c)
    }

    private fun createTarget(c: Context, tree: Uri?, name: String): Uri {
        if (tree != null) {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            return DocumentsContract.createDocument(c.contentResolver, parent, "audio/mpeg", name)
                ?: error("Folder refused the file")
        }
        check(Build.VERSION.SDK_INT >= 29) { "Choose a folder first" }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, DEFAULT_FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val music = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        return c.contentResolver.insert(music, values) ?: error("Couldn't create the file")
    }

    /** Makes a finished MediaStore file visible to other apps. */
    private fun publish(c: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29 && uri.authority == MediaStore.AUTHORITY) {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            c.contentResolver.update(uri, values, null, null)
        }
    }

    private fun delete(c: Context, uri: Uri) = runCatching {
        if (uri.authority == MediaStore.AUTHORITY) c.contentResolver.delete(uri, null, null) > 0
        else DocumentsContract.deleteDocument(c.contentResolver, uri)
    }.getOrDefault(false)

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        readFolderName(c)
        prefs(c).getString("done", "")!!.lines().forEach {
            val p = it.split('\t')
            // 4 columns is the old format; those rows still load.
            if (p.size >= 4) items.add(
                Item(
                    p[0].toLong(), p[1], p[2], p.getOrNull(9) ?: "Saved", p[3],
                    p.getOrElse(4) { "" }, p.getOrElse(5) { "" },
                    p.getOrNull(6)?.toIntOrNull() ?: 0, p.getOrNull(7)?.toIntOrNull() ?: 0,
                    p.getOrNull(8)?.toLongOrNull() ?: 0,
                ),
            )
        }
    }

    private val jobs = mutableMapOf<Long, Job>()

    private fun persist(c: Context) = prefs(c).edit().putString(
        "done",
        items.filterNot { it.active }.joinToString("\n") {
            listOf(it.id, it.name, it.range, it.uri, it.songId, it.thumb, it.start, it.end, it.size, it.state)
                .joinToString("\t") { v -> v.toString().replace('\t', ' ').replace('\n', ' ') }
        },
    ).apply()

    /** Removes the row, stopping the download if it is still running. */
    fun remove(c: Context, item: Item) {
        jobs.remove(item.id)?.cancel()
        items.removeAll { it.id == item.id }
        DownloadNotifications.cancel(c, item.id)
        DownloadProgressService.refresh(c)
        persist(c)
    }

    fun deleteFile(c: Context, item: Item) {
        val ok = delete(c, Uri.parse(item.uri))
        if (ok) remove(c, item) else Toast.makeText(c, "Couldn't delete the file", Toast.LENGTH_SHORT).show()
    }

    fun retry(c: Context, item: Item) {
        remove(c, item)
        begin(c, item.songId, item.name, item.thumb, item.start, item.end)
    }

    fun download(context: Context, song: SongItem, start: Int, end: Int) {
        val artist = song.artists.joinToString(", ") { it.name }
        val name = "$artist - ${song.title}".replace(Regex("[\\\\/:*?\"<>|\\t\\n]"), "_").take(100)
        begin(context, song.id, name, song.thumbnail.orEmpty(), start, end)
    }

    private fun begin(context: Context, songId: String, name: String, thumb: String, start: Int, end: Int) {
        val c = context.applicationContext
        if (!canDownload(c)) return
        val tree = folder(c)
        val id = System.currentTimeMillis()
        val item = Item(id, name, "${time(start)} – ${time(end)}", "Starting", "", songId, thumb, start, end)
        items.add(0, item)
        DownloadProgressService.start(c)
        DownloadNotifications.update(c, item, null)
        fun update(change: (Item) -> Item) {
            val i = items.indexOfFirst { it.id == id }
            if (i >= 0) {
                val changed = change(items[i])
                items[i] = changed
                DownloadNotifications.update(c, changed, progress[id]?.times(100)?.toInt())
            }
        }
        jobs[id] = scope.launch {
            val source = File(c.cacheDir, "$id.src")
            val cut = File(c.cacheDir, "$id.cut")
            try {
                update { it.copy(state = "Downloading") }
                val uri = withContext(Dispatchers.IO) {
                    ensureActive()
                    val stream = Tube.resolveForDownload(songId)
                    val lastPercent = AtomicLong(-1)
                    fun report(bytes: Long, total: Long?) {
                        if (total == null || total <= 0) return
                        val percent = (bytes.coerceIn(0, total) * 100 / total).coerceIn(0, 100)
                        if (lastPercent.getAndSet(percent) != percent) {
                            scope.launch(Dispatchers.Main) {
                                progress[id] = percent / 100f
                                items.firstOrNull { it.id == id }?.let {
                                    DownloadNotifications.update(c, it, percent.toInt())
                                }
                            }
                        }
                    }
                    downloadAudio(stream, source, ::report)
                    ensureActive()
                    withContext(Dispatchers.Main) { update { it.copy(state = "Saving") } }
                    trim(source, cut, start * 1_000_000L, end * 1_000_000L)
                    ensureActive()
                    val target = createTarget(c, tree, "$name (${start}-${end}s).mp3")
                    try {
                        c.contentResolver.openOutputStream(target)!!.use { out -> cut.inputStream().use { it.copyTo(out) } }
                        publish(c, target)
                        ensureActive()
                    } catch (e: Exception) {
                        delete(c, target)
                        throw e
                    }
                    target
                }
                val bytes = cut.length()
                update { it.copy(state = "Saved", uri = uri.toString(), size = bytes) }
                persist(c)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update { it.copy(state = "Failed: ${e.message}") }
                persist(c)
            } finally {
                progress.remove(id)
                jobs.remove(id)
                source.delete()
                cut.delete()
                DownloadProgressService.refresh(c)
            }
        }
    }

    private suspend fun downloadAudio(
        stream: ExtractedStream,
        destination: File,
        onProgress: (Long, Long?) -> Unit,
    ) {
        val total = stream.contentLengthBytes?.takeIf { it > 0 } ?: probeLength(stream)
        if (total != null) {
            try {
                downloadRanges(stream, destination, total, onProgress)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                destination.delete()
                if (stream.requireBoundedRange) throw e
                onProgress(0, total)
            }
        }
        downloadSingle(stream, destination, total, onProgress)
    }

    private fun probeLength(stream: ExtractedStream): Long? {
        val conn = URL(stream.audioUrl).openConnection() as HttpURLConnection
        try {
            stream.headers.forEach { (key, value) -> conn.setRequestProperty(key, value) }
            conn.setRequestProperty("Range", "bytes=0-0")
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            if (conn.responseCode != HttpURLConnection.HTTP_PARTIAL) return null
            return CONTENT_RANGE.matchEntire(conn.getHeaderField("Content-Range").orEmpty())
                ?.groupValues?.get(3)?.toLongOrNull()?.takeIf { it > 0 }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadRanges(
        stream: ExtractedStream,
        destination: File,
        total: Long,
        onProgress: (Long, Long?) -> Unit,
    ) = coroutineScope {
        RandomAccessFile(destination, "rw").use { it.setLength(total) }
        val downloaded = AtomicLong()
        val chunkSize = if (stream.useRangeChunks) {
            stream.rangeChunkSizeBytes.coerceAtLeast(1L)
        } else {
            stream.rangeChunkSizeBytes.coerceAtLeast(MIN_RANGE_CHUNK_BYTES)
        }
        val nextStart = AtomicLong()
        List(RANGE_DOWNLOADS) {
            async(Dispatchers.IO) {
                while (true) {
                    ensureActive()
                    val start = nextStart.getAndAdd(chunkSize)
                    if (start >= total) break
                    val end = minOf(start + chunkSize - 1, total - 1)
                    val conn = URL(stream.audioUrl).openConnection() as HttpURLConnection
                    try {
                        stream.headers.forEach { (key, value) -> conn.setRequestProperty(key, value) }
                        conn.setRequestProperty("Range", "bytes=$start-$end")
                        conn.connectTimeout = 15_000
                        conn.readTimeout = 30_000
                        if (conn.responseCode != HttpURLConnection.HTTP_PARTIAL) error("Range request returned HTTP ${conn.responseCode}")
                        val contentRange = CONTENT_RANGE.matchEntire(conn.getHeaderField("Content-Range").orEmpty())
                            ?: error("Invalid Content-Range response")
                        if (contentRange.groupValues[1].toLong() != start ||
                            contentRange.groupValues[2].toLong() != end ||
                            contentRange.groupValues[3].toLong() != total
                        ) error("Server returned a different byte range")

                        RandomAccessFile(destination, "rw").use { out ->
                            out.seek(start)
                            conn.inputStream.use { input ->
                                val buffer = ByteArray(64 * 1024)
                                var received = 0L
                                val expected = end - start + 1
                                while (true) {
                                    ensureActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    if (received + count > expected) error("Range response was too large")
                                    out.write(buffer, 0, count)
                                    received += count
                                    onProgress(downloaded.addAndGet(count.toLong()), total)
                                }
                                if (received != expected) error("Incomplete range response")
                            }
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
            }
        }.awaitAll()
        onProgress(total, total)
    }

    private suspend fun downloadSingle(
        stream: ExtractedStream,
        destination: File,
        expectedSize: Long?,
        onProgress: (Long, Long?) -> Unit,
    ) {
        val conn = URL(stream.audioUrl).openConnection() as HttpURLConnection
        try {
            stream.headers.forEach { (key, value) -> conn.setRequestProperty(key, value) }
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val size = expectedSize ?: conn.contentLengthLong.takeIf { it > 0 }
            var total = 0L
            conn.inputStream.use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        total += count
                        onProgress(total, size)
                    }
                }
            }
            if (size != null && total != size) error("Incomplete audio response")
        } finally {
            conn.disconnect()
        }
    }

    /** Decodes the selected range and encodes it as MP3. */
    private fun trim(source: File, out: File, startUs: Long, endUs: Long) {
        val bytes = source.readBytes()
        AudioKodec.open(bytes).use { decoder ->
            val pcm = TrimmedPcmSource(decoder, startUs, endUs)
            check(pcm.frameCount > 0) { "Selected range contains no audio" }
            out.writeBytes(AudioKodec.encode(pcm, EncodeTarget.mp3(bitrate = 128_000)))
        }
    }

    private class TrimmedPcmSource(
        private val decoder: AudioDecoder,
        startUs: Long,
        endUs: Long,
    ) : PcmSource {
        override val format: AudioFormat = decoder.format
        private val firstFrame = startUs * format.sampleRate / 1_000_000L
        private val lastFrame = minOf(
            endUs * format.sampleRate / 1_000_000L,
            decoder.durationFrames ?: Long.MAX_VALUE,
        )
        override val frameCount: Long = (lastFrame - firstFrame).coerceAtLeast(0)
        private var framesRead = 0L
        private var block = decoder.run { seek(firstFrame); nextFrame() }
        private var blockOffset = 0

        init {
            require(format.channels in 1..2) { "MP3 output supports mono or stereo audio" }
            require(format.sampleRate in setOf(32_000, 44_100, 48_000)) {
                "MP3 output does not support ${format.sampleRate} Hz audio"
            }
        }

        override fun read(into: FloatArray, offset: Int, frames: Int): Int {
            val wanted = minOf(frames.toLong(), frameCount - framesRead).toInt()
            var written = 0
            while (written < wanted) {
                val current = block ?: break
                if (blockOffset >= current.frameCount) {
                    block = decoder.nextFrame()
                    blockOffset = 0
                    continue
                }
                val count = minOf(wanted - written, current.frameCount - blockOffset)
                val channels = format.channels
                current.samples.copyInto(
                    into,
                    offset + written * channels,
                    blockOffset * channels,
                    (blockOffset + count) * channels,
                )
                blockOffset += count
                written += count
            }
            framesRead += written
            return written
        }
    }

    const val DEFAULT_FOLDER = "Music/MusicTrimmer"
    private const val RANGE_DOWNLOADS = 4
    private const val MIN_RANGE_CHUNK_BYTES = 1024 * 1024L
    private val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)
}

