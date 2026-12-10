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
    /** Optional: when an embedding model is chosen, each transcript is also vectorised. */
    private val semantic: SemanticIndex? = null,
) {
    private val store = InMemoryJobStore()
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
    suspend fun transcribePending(maxSegments: Int = 64): Progress {
        val asrModel = models.activeAsr()
            ?: return Progress(
                pending = pendingCount(),
                message = if (app.karin.engine.speech.WhisperAsrEngine.supported())
                    "import a multilingual whisper model (.bin) first" else "this build has no whisper native library",
            )

        val whisper = engineForModel(asrModel)
            ?: return Progress(pending = pendingCount(), message = "could not load ${asrModel.fileName}")

        val segmentList = spool.pendingTranscription().take(maxSegments)
        if (segmentList.isEmpty()) return Progress(pending = 0, message = "nothing to transcribe")
        _state.value = Progress(running = true, pending = segmentList.size)
        for (record in segmentList) {
            store.enqueue(job(record))
        }

        var done = 0
        var failed = 0
        val runner = JobRunner(
            store = store,
            handlers = mapOf(
                Stage.TRANSCRIBE to StageHandler { job ->
                    val segment = segmentList.firstOrNull { it.id == job.targetId }
                        ?: error("segment vanished")
                    val pcm = spool.readPcm(segment) ?: error("audio already purged")
                    // No hint: the recording decides, not the app (D-063). whisper's "auto" handles a
                    // clip that switches language mid-sentence.
                    val result = whisper.transcribe(pcm, segment.sampleRate, language = null)
                    val transcript = result.getOrElse { error(it.message ?: "whisper failed") }
                    val text = transcript.segments.joinToString(" ") { it.text }.trim()
                    if (text.isEmpty()) {
                        error("no speech recognised")
                    }
                    val detected = transcript.language
                    transcripts.save(
                        TranscriptRecord(
                            segmentId = segment.id,
                            text = text,
                            language = detected?.takeIf { it != "?" },
                            modelId = whisper.modelId,
                            startMs = segment.startMs,
                            endMs = segment.endMs,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                    spool.markTranscribed(segment.id, detected?.takeIf { it != "?" })
                    // Best effort: a missing embedding model must not lose the text we just produced.
                    runCatching { semantic?.embedOne("speech:${segment.id}", text) }
                },
            ),
            maxAttempts = 2,
        )

        while (true) {
            when (runner.runOnce()) {
                null -> break
                JobState.DONE -> {
                    done++
                    _state.update { it.copy(done = done, pending = (it.pending - 1).coerceAtLeast(0)) }
                }
                JobState.FAILED -> {
                    failed++
                    _state.update { it.copy(failed = failed, pending = (it.pending - 1).coerceAtLeast(0)) }
                }
                else -> Unit
            }
        }

        val progress = Progress(
            running = false,
            done = done,
            failed = failed,
            pending = spool.pendingTranscription().size,
            message = when {
                failed > 0 && done == 0 -> "whisper could not read these clips"
                failed > 0 -> "$done transcribed, $failed failed"
                else -> "$done segment(s) transcribed"
            },
        )
        _state.value = progress
        return progress
    }

    private fun job(record: SegmentRecord): Job = Job(
        id = "",
        stage = Stage.TRANSCRIBE,
        targetKind = "segment",
        targetId = record.id,
        version = "whisper-v1",
        createdAtMs = System.currentTimeMillis(),
    )

    private fun engineForModel(model: ModelEntry): WhisperAsrEngine? {
        engine?.let { if (engineModelId == model.id) return it }
        engine?.release()
        val file = File(modelsDir, model.fileName)
        if (!file.exists()) return null
        val created = WhisperAsrEngine(model = file, threads = 4)
        if (!created.isAvailable) return null
        engine = created
        engineModelId = model.id
        return created
    }

    fun release() {
        engine?.release()
        engine = null
        engineModelId = null
    }
}
