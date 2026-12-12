package com.example.demo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.metrolist.innertubex.extraction.ExtractedStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Writes a resolved stream into a Storage Access Framework folder the user picked. */
object Saver {
    private const val PREFS = "saver"
    private const val KEY_TREE = "tree"

    fun savedTree(context: Context): Uri? =
        context.getSharedPreferences(PREFS, 0).getString(KEY_TREE, null)?.let { Uri.parse(it) }

    fun rememberTree(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        context.getSharedPreferences(PREFS, 0).edit().putString(KEY_TREE, uri.toString()).apply()
    }

    /** "primary:Music" -> "Music", the closest thing to a folder name without querying the provider. */
    fun folderLabel(uri: Uri): String {
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        return id?.substringAfter(':')?.takeIf { it.isNotBlank() } ?: "folder"
    }

    fun fileName(text: String): String =
        text.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(120).ifBlank { "track" }

    suspend fun save(
        context: Context,
        tree: Uri,
        stream: ExtractedStream,
        baseName: String,
        status: (String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val webm = stream.mimeType?.contains("webm", ignoreCase = true) == true
        val extension = if (webm) "webm" else "m4a"
        val mimeType = if (webm) "audio/webm" else "audio/mp4"
        val uri = create(context, tree, mimeType, "$baseName.$extension")
        try {
            status("downloading...")
            write(stream, context.contentResolver.openOutputStream(uri) ?: error("cannot open the new file"))
            status("saved $baseName.$extension")
        } catch (error: Exception) {
            // Don't leave a truncated file behind if the transfer dies halfway.
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
            throw error
        }
    }

    private fun create(context: Context, tree: Uri, mimeType: String, name: String): Uri {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return runCatching { DocumentsContract.createDocument(resolver, parent, mimeType, name) }.getOrNull()
            ?: DocumentsContract.createDocument(resolver, parent, mimeType, name.withSuffix())
            ?: error("the folder refused a new file, pick another one")
    }

    private fun String.withSuffix(): String {
        val dot = lastIndexOf('.')
        val stem = if (dot > 0) substring(0, dot) else this
        val ext = if (dot > 0) substring(dot) else ""
        return "$stem ${System.currentTimeMillis() % 10_000}$ext"
    }

    private fun write(stream: ExtractedStream, out: OutputStream) {
        out.use { output ->
            val connection = URL(stream.audioUrl).openConnection() as HttpURLConnection
            try {
                stream.headers.forEach { (key, value) -> runCatching { connection.setRequestProperty(key, value) } }
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                val code = connection.responseCode
                if (code !in 200..299) error("audio server said HTTP $code")
                val expected = connection.contentLengthLong
                var total = 0L
                connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        total += read
                    }
                }
                // A dropped connection can end the stream early without throwing.
                if (expected > 0 && total != expected) error("download stopped at $total of $expected bytes")
            } finally {
                connection.disconnect()
            }
        }
    }
}
