package app.karin.app.speech

import app.karin.app.capture.SegmentRecord
import app.karin.app.capture.SegmentSpool
import app.karin.app.model.ModelEntry
import app.karin.app.model.ModelManager
import app.karin.engine.speech.WhisperAsrEngine
import app.karin.pipeline.InMemoryJobStore
import app.karin.pipeline.Job
import app.karin.pipeline.JobRunner
import app.karin.pipeline.JobState
import app.karin.pipeline.Stage
import app.karin.pipeline.StageHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

/**
 * Turns recorded segments into text, through the job journal (ADR-0014, D-072).
 *
 * Why a queue and not a loop inside the recorder: transcription takes minutes per hour of speech and
 * must survive the screen turning off, the process being killed and the model not being imported yet.
 * A segment whose job cannot run stays visible as pending instead of disappearing.
 *
 * If whisper is not built into this APK or no ASR model is imported, [transcribePending] returns a
 * reason and nothing is marked done — the alternative would be a transcript that silently never
 * appears.
 */
class TranscriptionQueue(
    private val spool: SegmentSpool,
    private val transcripts: TranscriptStore,
    private val models: ModelManager,
    private val modelsDir: File,
    private val settings: TranscriptionSettingsStore,
    /** Optional: when an embedding model is chosen, each transcript is also vectorised. */
    private val semantic: SemanticIndex? = null,
) {
    private val store = InMemoryJobStore()
    private val coalescer = SegmentCoalescer(spool)
    // One transcriber at a time. The service loop, the WorkManager worker and the button can all
    // fire; two whisper decodes on one phone is how it gets hot for no extra text (D-083).
    private val gate = kotlinx.coroutines.sync.Mutex()
    private var engine: WhisperAsrEngine? = null
    private var engineModelId: String? = null

    private val _state = MutableStateFlow(Progress())
    val state: StateFlow<Progress> = _state.asStateFlow()

    data class Progress(
        val running: Boolean = false,
        val done: Int = 0,
        val failed: Int = 0,
        val pending: Int = 0,
        val message: String? = null,
    )

    fun pendingCount(): Int = spool.pendingTranscription().size

    /**
     * Runs the queue until it is empty. Callers are expected to run this while charging or on demand;
     * it is a suspend function so the UI can show progress and the user can walk away.
     */
    suspend fun transcribePending(maxWindows: Int = 4): Progress {
        if (!gate.tryLock()) return _state.value.copy(message = "already transcribing")
        try {
            return transcribeLocked(maxWindows)
        } finally {
            gate.unlock()
        }
    }

    private suspend fun transcribeLocked(maxWindows: Int): Progress {
        val config = settings.get()
        val asrModel = models.activeAsr()
            ?: return Progress(
                pending = pendingCount(),
                message = if (WhisperAsrEngine.supported())
                    "import a multilingual whisper model (.bin) first" else "this build has no whisper native library",
            )

        val whisper = engineForModel(asrModel, config)
            ?: return Progress(pending = pendingCount(), message = "could not load ${asrModel.fileName}")

        // Short, adjacent segments are merged first (D-082): whisper on a 1 s clip answers with
        // confident nonsense, and merging is free where a bigger model is not.
        val windows = coalescer.windows(spool.pendingTranscription(), config).take(maxWindows)
        if (windows.isEmpty()) return Progress(pending = 0, message = "nothing to transcribe")

        // Fresh counters per pass: the previous run's "done 5" must not reappear after a stop/clear.
        _state.value = Progress(running = true, pending = windows.size)
        for (window in windows) {
            store.enqueue(job(window.key))
        }
        val byKey = windows.associateBy { it.key }

        var done = 0
        var failed = 0
        val runner = JobRunner(
            store = store,
            handlers = mapOf(
                Stage.TRANSCRIBE to StageHandler { job ->
                    val window = byKey[job.targetId] ?: error("window vanished")
                    val result = whisper.transcribe(
                        window.pcm,
                        window.sampleRate,
                        language = config.languageHint,
                    )
                    val transcript = result.getOrElse { error(it.message ?: "whisper failed") }
                    val text = transcript.segments.joinToString(" ") { it.text }
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    if (text.isEmpty()) error("no speech recognised")
                    val detected = transcript.language?.takeIf { it != "?" && it.isNotBlank() }
                    transcripts.save(
                        TranscriptRecord(
                            segmentId = window.key,
                            segmentIds = window.ids,
                            text = text,
                            language = detected,
                            modelId = whisper.modelId,
                            startMs = window.startMs,
                            endMs = window.endMs,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                    // Every segment in the window is now text; the audio can go with it.
                    window.ids.forEach { spool.markTranscribed(it, detected) }
                    runCatching { semantic?.embedOne("speech:${window.key}", text) }
                },
            ),
            maxAttempts = 2,
        )

        while (true) {
            when (runner.runOnce()) {
                null -> break
                JobState.DONE -> {
                    done++
                    _state.update { it.copy(done = it.done + 1, pending = (it.pending - 1).coerceAtLeast(0)) }
                }
                JobState.FAILED -> {
                    failed++
                    _state.update { it.copy(failed = it.failed + 1, pending = (it.pending - 1).coerceAtLeast(0)) }
                }
                else -> Unit
            }
        }

        val progress = Progress(
            running = false,
            done = done,
            failed = failed,
            pending = pendingCount(),
            message = when {
                failed > 0 && done == 0 -> "whisper could not read ${failed} window(s)"
                failed > 0 -> "$done transcribed, $failed failed"
                else -> "$done window(s) → text"
            },
        )
        _state.value = progress
        return progress
    }

    private fun job(key: String): Job = Job(
        id = "",
        stage = Stage.TRANSCRIBE,
        targetKind = "speech-window",
        targetId = key,
        version = "whisper-v2",
        createdAtMs = System.currentTimeMillis(),
    )

    private fun engineForModel(model: ModelEntry, config: TranscriptionSettings): WhisperAsrEngine? {
        engine?.let { if (engineModelId == model.id) return it }
        engine?.release()
        val file = File(modelsDir, model.fileName)
        if (!file.exists()) return null
        val created = WhisperAsrEngine(
            model = file,
            threads = config.threads,
            initialPrompt = config.initialPrompt.takeIf { it.isNotBlank() },
        )
        if (!created.isAvailable) return null
        engine = created
        engineModelId = model.id
        return created
    }

    /** Forgets the last pass's counters; used when the user clears or stops. */
    fun reset() {
        _state.value = Progress(pending = pendingCount())
    }

    fun release() {
        engine?.release()
        engine = null
        engineModelId = null
    }
}
