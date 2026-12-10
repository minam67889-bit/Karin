package app.karin.app.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads a model file straight from a URL (D-081).
 *
 * Why this exists: the app ships no weights (licence and size are the owner's business), and asking a
 * person to move a 4 GB file through a computer, a cable and a file picker is how a feature becomes
 * unused. Hugging Face serves plain HTTPS links, so a URL field is enough.
 *
 * Rules that keep it honest:
 * * writes to `.part` and renames only on success, so a half file can never be imported as a model;
 * * reports bytes actually written, not an estimate, and never resumes silently;
 * * refuses non-https URLs — a model fetched over plain HTTP could be swapped on the way.
 */
class ModelDownloader(private val modelsDir: File) {

    suspend fun download(
        url: String,
        fileName: String,
        onProgress: (received: Long, total: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(url.startsWith("https://", ignoreCase = true)) { "only https:// links are accepted" }
            require(fileName.isNotBlank()) { "the link has no file name; add one" }
            val safeName = fileName.substringAfterLast('/').substringBefore('?')
            require(
                safeName.endsWith(".gguf", ignoreCase = true) || safeName.endsWith(".bin", ignoreCase = true),
            ) { "expected .gguf (chat/embedding) or .bin (whisper)" }

            modelsDir.mkdirs()
            val target = File(modelsDir, safeName)
            val part = File(modelsDir, "$safeName.part")
            part.delete()

            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 30_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "Karin/0.1 (personal, on-device)")
            }
            try {
                val code = connection.responseCode
                check(code in 200..299) { "server answered HTTP $code" }
                val total = connection.contentLengthLong
                var received = 0L
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(1 shl 20)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            received += read
                            onProgress(received, total)
                        }
                    }
                }
                check(received > 0) { "the server sent no bytes" }
                if (total > 0) check(received == total) { "incomplete download ($received of $total bytes)" }
            } finally {
                connection.disconnect()
            }
            check(part.renameTo(target)) { "could not move the finished download into place" }
            target
        }
    }
}
