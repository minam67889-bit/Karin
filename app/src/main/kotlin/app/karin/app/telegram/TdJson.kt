package app.karin.app.telegram

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The JNI surface of TDLib's JSON client. Everything here is bytes, not strings: TDLib speaks UTF-8
 * and JNI's string constructors speak modified UTF-8, which corrupts any character outside the BMP
 * (emoji) and is a known source of silent data damage in Telegram wrappers.
 */
object TdJson {

    private val loaded: Boolean = runCatching { System.loadLibrary("karin_tdjson") }.isSuccess

    /** True only when the real libtdjson was linked; the stub library loads too, and does nothing. */
    val available: Boolean by lazy { loaded && runCatching { nativeIsReal() }.getOrDefault(false) }

    private val json = Json { ignoreUnknownKeys = true }

    private external fun nativeIsReal(): Boolean
    private external fun nativeCreate(): Long
    private external fun nativeSend(handle: Long, request: ByteArray)
    private external fun nativeReceive(handle: Long, timeoutSeconds: Double): ByteArray?
    private external fun nativeDestroy(handle: Long)

    internal fun create(): Long = if (available) nativeCreate() else 0L
    internal fun send(handle: Long, request: String) = nativeSend(handle, request.toByteArray(Charsets.UTF_8))
    internal fun destroy(handle: Long) = nativeDestroy(handle)

    /** Blocking read with a timeout; returns null when TDLib has nothing to say yet. */
    internal fun receive(handle: Long, timeoutSeconds: Double): JsonObject? {
        val bytes = nativeReceive(handle, timeoutSeconds) ?: return null
        return runCatching { json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject }.getOrNull()
    }
}
