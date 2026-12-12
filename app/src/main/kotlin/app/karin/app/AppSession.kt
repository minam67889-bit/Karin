package app.karin.app

import android.content.Context
import app.karin.app.capture.SegmentSpool
import app.karin.app.chat.ChatEngine
import app.karin.app.chat.SessionRetriever
import app.karin.app.chat.ChatStore
import app.karin.app.memory.CardStore
import app.karin.app.model.ModelManager
import app.karin.app.speech.EmbeddingStore
import app.karin.app.speech.SemanticIndex
import app.karin.app.speech.TranscriptionQueue
import app.karin.app.speech.TranscriptionSettingsStore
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

    /**
     * Work that must outlive the screen (D-087). A whisper pass is a minute or more, and a tab switch
     * used to cancel it: the audio stayed pending and the owner saw "nothing happened" again.
     */
    val workScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate,
    )

    val models = ModelManager(context.applicationContext, json, File(graph.dataDir, "models").apply { mkdirs() })
    val chats = ChatStore(json)
    val cards = CardStore(json)
    val memoryPipeline = app.karin.app.memory.MemoryPipeline(json)
    /** Telegram account data and credentials, encrypted like everything else. */
    val telegram = TelegramStore(json)

    /** Speech segments (encrypted PCM until transcribed) — the always-on capture's landing zone. */
    val segments = SegmentSpool(cipher, File(graph.dataDir, "audio").apply { mkdirs() }, json)
    val transcripts = TranscriptStore(json)
    /** Named voices and their prints (D-096) — empty until the owner names one. */
    val speakers = app.karin.app.speech.SpeakerBook(json)

    val embeddings = EmbeddingStore(json)

    /**
     * Sentence vectors over the owner's speech. Null-safe by design: without an embedding model it
     * reports unavailable and search stays keyword-only instead of pretending to be semantic (D-077).
     */
    val semantic = SemanticIndex(models, embeddings, File(graph.dataDir, "models"))

    /** Speech → text. Owns the whisper context; one instance per session. */
    val transcriptionSettings = TranscriptionSettingsStore(json)

    /** The verdict of the previous pass, on disk (D-090). */
    val transcriptionRuns = app.karin.app.speech.TranscriptionRunStore(json)

    val transcription = TranscriptionQueue(
        spool = segments,
        transcripts = transcripts,
        models = models,
        modelsDir = File(graph.dataDir, "models"),
        settings = transcriptionSettings,
        semantic = semantic,
        runs = transcriptionRuns,
        speakers = speakers,
    )

    /**
     * Everything the model is allowed to know about the owner's life. Built before the chat engine so
     * the engine cannot be constructed without it: a chat tab that silently ignores the transcripts
     * would look identical to a working one (D-073).
     */
    val retriever = SessionRetriever(transcripts, cards, telegram, semantic)

    /**
     * The main model can live on a server (D-093). The settings are encrypted like everything else, and the
     * engine is a port implementation, so nothing above it — prompt building, retrieval, history — knows
     * the difference.
     */
    val cloudChat = app.karin.app.chat.CloudChatStore(json)

    val chatEngine = ChatEngine(
        engine = graph.llmEngine,
        models = models,
        retriever = retriever,
        cloud = app.karin.app.chat.CloudLlmEngine { cloudChat.get() },
    )

    init {
        // Repair what older builds wrote (D-092): every `.gguf` used to be imported as a chat model, so a
        // `bge-m3` embedding file sits in the chat list and takes the process down when tapped.
        runCatching { models.reclassifyMislabeled() }
    }


    fun storageBytes(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun close() {
        workScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}
