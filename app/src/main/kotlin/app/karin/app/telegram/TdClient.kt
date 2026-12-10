package app.karin.app.telegram

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * One TDLib client, one receive loop, and a request/response pairing built on `@extra`.
 *
 * TDLib's C API is a message bus: you send JSON, you receive an interleaved stream of results and
 * updates. Wrapping it as suspend functions is the only way the rest of the app can stay readable —
 * and the correlation id is what makes it safe, because `getChatHistory` answers arrive long after
 * the code that asked has moved on.
 */
class TdClient private constructor(private val handle: Long) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject?>>()
    private val nextExtra = AtomicLong(1)
    private val sendLock = Mutex()

    private val _updates = MutableSharedFlow<JsonObject>(
        replay = 0,
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val updates: SharedFlow<JsonObject> = _updates.asSharedFlow()

    private var receiver: Job? = null

    fun start(): TdClient {
        if (receiver == null) receiver = scope.launch { receiveLoop() }
        return this
    }

    private suspend fun receiveLoop() {
        while (scope.isActive) {
            val message = TdJson.receive(handle, RECEIVE_TIMEOUT_SECONDS)
            if (message == null) {
                delay(10)   // yields; the blocking call above already paced this loop
                continue
            }
            val extra = (message["@extra"] as? JsonObject)?.get("v")?.jsonPrimitive?.longOrNull
                ?: message["@extra"]?.jsonPrimitive?.longOrNull
            if (extra != null) {
                pending.remove(extra)?.complete(message)
            } else {
                _updates.emit(message)
            }
        }
    }

    /**
     * Sends [request] and waits for the matching answer. Returns the answer, or null on timeout —
     * callers must treat null as "unknown", never as success.
     */
    suspend fun send(request: JsonObject, timeoutMs: Long = DEFAULT_TIMEOUT_MS): JsonObject? {
        val extra = nextExtra.getAndIncrement()
        val deferred = CompletableDeferred<JsonObject?>()
        pending[extra] = deferred
        val tagged = buildJsonObject {
            request.forEach { (key, value) -> put(key, value) }
            put("@extra", extra)
        }
        sendLock.withLock { TdJson.send(handle, tagged.toString()) }
        val answer = withTimeoutOrNull(timeoutMs) { deferred.await() }
        pending.remove(extra)
        return answer
    }

    /** Fire-and-forget for requests whose result nobody waits for (`close`, `logOut`). */
    fun post(request: JsonObject) {
        scope.launch {
            val extra = nextExtra.getAndIncrement()
            val tagged = buildJsonObject {
                request.forEach { (key, value) -> put(key, value) }
                put("@extra", extra)
            }
            sendLock.withLock { TdJson.send(handle, tagged.toString()) }
        }
    }

    fun close() {
        runCatching { receiver?.cancel() }
        runCatching { TdJson.destroy(handle) }
        receiver = null
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 30_000L
        private const val RECEIVE_TIMEOUT_SECONDS = 0.5

        fun open(): TdClient? {
            if (!TdJson.available) return null
            val handle = TdJson.create()
            if (handle == 0L) return null
            return TdClient(handle).start()
        }
    }
}
