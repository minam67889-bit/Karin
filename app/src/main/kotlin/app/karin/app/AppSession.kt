package app.karin.app

import android.content.Context
import app.karin.app.capture.SegmentSpool
import app.karin.app.chat.ChatEngine
import app.karin.app.chat.ChatStore
import app.karin.app.memory.CardStore
import app.karin.app.model.ModelManager
import app.karin.app.speech.TranscriptionQueue
import app.karin.app.speech.TranscriptStore
import app.karin.app.store.EncryptedJson
import app.karin.app.telegram.TelegramStore
import app.karin.crypto.BlobCipher
import java.io.File

/**
 * Everything that only exists after the user unlocks: the data key, the encrypted documents and the
 * engine. Kept separate from [AppGraph] so "locked" is a real state, not a flag somebody can forget
 * to check — no session, no data, no engine.
 */
class AppSession(
    private val context: Context,
    graph: AppGraph,
    dataKey: ByteArray,
) {
    private val dir = File(graph.dataDir, "store").apply { mkdirs() }
    private val cipher = BlobCipher(dataKey.copyOf())
    private val json = EncryptedJson(cipher, dir)

    val models = ModelManager(context.applicationContext, json, File(graph.dataDir, "models").apply { mkdirs() })
    val chats = ChatStore(json)
    val cards = CardStore(json)
    /** Telegram account data and credentials, encrypted like everything else. */
    val telegram = TelegramStore(json)

    /** Speech segments (encrypted PCM until transcribed) — the always-on capture's landing zone. */
    val segments = SegmentSpool(cipher, File(graph.dataDir, "audio").apply { mkdirs() }, json)
    val chatEngine = ChatEngine(graph.llmEngine, models)

    val transcripts = TranscriptStore(json)

    /** Speech → text. Owns the whisper context; one instance per session. */
    val transcription = TranscriptionQueue(segments, transcripts, models, File(graph.dataDir, "models"))

    fun storageBytes(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
