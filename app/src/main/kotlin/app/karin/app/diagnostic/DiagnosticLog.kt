package app.karin.app.diagnostic

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One plain-text file that says what the app did and what went wrong (D-088).
 *
 * Why a file and not Logcat: the owner is not holding a laptop while the phone misbehaves, the process
 * dies and takes Logcat's ring buffer with it, and Android drops `Log.d` from release builds. A file on
 * the device survives the crash, can be read by the person who owns the phone, and can be copied out in
 * one tap and pasted into a message.
 *
 * Rules this log obeys:
 * * **no secrets** — never a phone number, a code, a password, an API hash, transcript text or a message;
 *   sizes, counts, model file names, state names and exception messages only;
 * * **bounded** — one file, rotated at [MAX_BYTES] to `karin-log.1.txt`, so it cannot grow into the
 *   thing it is supposed to diagnose;
 * * **never fatal** — every write is wrapped; a log that crashes the app is worse than no log;
 * * **readable** — one line per event, `time  AREA  message  key=value …`, with `ERROR` for failures.
 */
object DiagnosticLog {

    private const val FILE_NAME = "karin-log.txt"
    private const val ROTATED_NAME = "karin-log.1.txt"
    private const val MAX_BYTES = 2L * 1024 * 1024            // 2 MB, then rotate
    private const val AREA_WIDTH = 12

    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val lock = Any()

    /** The newest lines, for the Status tab. UI-only; the file stays the source of truth. */
    private val recent = CopyOnWriteArrayList<String>()

    private var dir: File? = null

    fun init(context: Context) {
        if (dir != null) return
        synchronized(lock) {
            if (dir != null) return
            val target = File(File(context.filesDir, "karin"), "logs").apply { mkdirs() }
            dir = target
        }
        event(
            "APP",
            "started",
            "android" to Build.VERSION.RELEASE,
            "sdk" to Build.VERSION.SDK_INT,
            "abi" to Build.SUPPORTED_ABIS.joinToString(","),
            "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "largeHeap" to runCatching {
                (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_LARGE_HEAP) != 0
            }.getOrDefault(false),
            "heapMax" to "$heapMb MB",
        )
    }

    fun event(area: String, message: String, vararg data: Pair<String, Any?>) =
        write("INFO", area, message, data, null)

    /** A failure with an exception, its message, and whatever counts as context. */
    fun error(area: String, message: String, cause: Throwable? = null, vararg data: Pair<String, Any?>) =
        write("ERROR", area, message, data, cause)

    /** Everything the Status tab shows, newest last. */
    fun tail(lines: Int = 60): List<String> = recent.takeLast(lines)

    fun snapshot(): String = synchronized(lock) { tail(400).joinToString("\n") }

    fun file(): File? = dir?.let { File(it, FILE_NAME) }

    fun sizeBytes(): Long = file()?.length() ?: 0L

    fun path(): String = file()?.absolutePath ?: "not initialised"

    fun clear() {
        synchronized(lock) {
            recent.clear()
            runCatching { file()?.delete() }
            event("APP", "log cleared")
        }
    }

    /** Copies the whole log to the clipboard — the shortest path from "it broke" to a message. */
    fun copyToClipboard(context: Context): Int {
        val text = snapshot()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("Karin log", text))
        return text.lines().size
    }

    /**
     * Writes a copy to Downloads, where a person can find it in a file manager and send it on.
     * MediaStore is used instead of a FileProvider because it needs neither a permission nor a
     * manifest entry on the API levels this app supports (minSdk 31).
     */
    fun saveToDownloads(context: Context): Result<String> = runCatching {
        val name = "karin-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        val body = snapshot()
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused the file")
        context.contentResolver.openOutputStream(uri)?.use { it.write(body.toByteArray()) }
            ?: error("could not open the destination")
        event("APP", "log exported", "file" to name, "chars" to body.length)
        "Downloads/$name"
    }

    private fun heapMb(): Long = runCatching {
        val runtime = Runtime.getRuntime()
        (runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()) / (1024 * 1024)
    }.getOrDefault(-1)

    private fun write(
        level: String,
        area: String,
        message: String,
        data: Array<out Pair<String, Any?>>,
        cause: Throwable?,
    ) = runCatching {
        val line = buildString {
            append(stamp.format(Date()))
            append("  ")
            append(level.padEnd(5))
            append(' ')
            append(area.take(AREA_WIDTH).padEnd(AREA_WIDTH))
            append(' ')
            append(message)
            for ((key, value) in data) {
                if (value == null) continue
                append("  ")
                append(key)
                append('=')
                append(value.toString().replace('\n', ' ').take(120))
            }
            if (cause != null) {
                append("  ")
                append(cause::class.java.simpleName)
                append(": ")
                append((cause.message ?: "no message").replace('\n', ' ').take(240))
                cause.stackTrace.firstOrNull()?.let { frame ->
                    append("  at ")
                    append(frame.toString().take(160))
                }
            }
        }
        recent.add(line)
        while (recent.size > 400) recent.removeAt(0)

        synchronized(lock) {
            val target = file() ?: return@runCatching
            target.parentFile?.mkdirs()
            if (target.length() > MAX_BYTES) {
                runCatching { target.renameTo(File(target.parentFile, ROTATED_NAME)) }
                    .onFailure { target.delete() }
            }
            target.appendText(line + "\n")
        }
    }.onFailure {
        // A diagnostics failure must never surface: there is nowhere left to report it.
    }
}
