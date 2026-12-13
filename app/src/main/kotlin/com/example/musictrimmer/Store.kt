package com.example.musictrimmer

import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import com.yausername.aria2c.Aria2c
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.metrolist.innertubex.pages.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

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

    private fun prefs(c: Context) = c.getSharedPreferences("store", 0)
    fun folder(c: Context): Uri? = prefs(c).getString("tree", null)?.let(Uri::parse)

    fun setFolder(c: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { c.contentResolver.takePersistableUriPermission(uri, flags) }
        prefs(c).edit().putString("tree", uri.toString()).apply()
    }

    fun load(c: Context) {
        if (loaded) return
        loaded = true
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
        YoutubeDL.getInstance().destroyProcessById(item.id.toString())
        items.removeAll { it.id == item.id }
        DownloadNotifications.cancel(c, item.id)
        DownloadProgressService.refresh(c)
        persist(c)
    }

    fun deleteFile(c: Context, item: Item) {
        val ok = runCatching { DocumentsContract.deleteDocument(c.contentResolver, Uri.parse(item.uri)) }.getOrDefault(false)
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
        val tree = folder(c) ?: return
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
            val work = File(c.cacheDir, id.toString())
            val cut = File(c.cacheDir, "$id.cut")
            try {
                update { it.copy(state = "Downloading") }
                val uri = withContext(Dispatchers.IO) {
                    ensureActive()
                    work.mkdirs()
                    YoutubeDL.getInstance().init(c)
                    Aria2c.getInstance().init(c)
                    val sourceTemplate = File(work, "audio.%(ext)s").absolutePath
                    val request = YoutubeDLRequest("https://www.youtube.com/watch?v=$songId")
                        .addOption("--no-playlist")
                        .addOption("--no-mtime")
                        .addOption("--downloader", "libaria2c.so")
                        .addOption("--downloader-args", "aria2c:-x 8 -s 8 -k 1M")
                        .addOption("-f", "bestaudio")
                        .addOption("-o", sourceTemplate)
                    YoutubeDL.getInstance().execute(request, id.toString()) { percent, _, _ ->
                        val value = percent.coerceIn(0f, 100f)
                        scope.launch(Dispatchers.Main) {
                            progress[id] = value / 100f
                            items.firstOrNull { it.id == id }?.let {
                                DownloadNotifications.update(c, it, value.toInt())
                            }
                        }
                    }
                    ensureActive()
                    val source = work.listFiles()?.firstOrNull { it.isFile && it.name.startsWith("audio.") }
                        ?: error("yt-dlp did not create an audio file")
                    withContext(Dispatchers.Main) { update { it.copy(state = "Saving") } }
                    val webm = trim(source, cut, start * 1_000_000L, end * 1_000_000L)
                    ensureActive()
                    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                    val target = DocumentsContract.createDocument(
                        c.contentResolver,
                        parent,
                        if (webm) "audio/webm" else "audio/mp4",
                        "$name (${start}-${end}s).${if (webm) "webm" else "m4a"}",
                    ) ?: error("Folder refused the file")
                    try {
                        c.contentResolver.openOutputStream(target)!!.use { out -> cut.inputStream().use { it.copyTo(out) } }
                        ensureActive()
                    } catch (e: Exception) {
                        runCatching { DocumentsContract.deleteDocument(c.contentResolver, target) }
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
                work.deleteRecursively()
                cut.delete()
                DownloadProgressService.refresh(c)
            }
        }
    }

    /** Copies the chosen part without re-encoding. Returns true if the output is WebM. */
    private fun trim(source: File, out: File, startUs: Long, endUs: Long): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(source.path)
            val index = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            }
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME)
            val webm = mime == MediaFormat.MIMETYPE_AUDIO_OPUS || mime == MediaFormat.MIMETYPE_AUDIO_VORBIS
            if (mime == MediaFormat.MIMETYPE_AUDIO_OPUS && Build.VERSION.SDK_INT < 29) error("Opus needs Android 10+")
            val m = MediaMuxer(
                out.path,
                if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )
            muxer = m
            val track = m.addTrack(format)
            m.start()
            extractor.selectTrack(index)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val buffer = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            var first = -1L
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                val t = extractor.sampleTime
                if (size < 0 || t > endUs) break
                if (first < 0) first = t
                info.set(0, size, t - first, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                m.writeSampleData(track, buffer, info)
                extractor.advance()
            }
            m.stop()
            return webm
        } finally {
            muxer?.release()
            extractor.release()
        }
    }
}
