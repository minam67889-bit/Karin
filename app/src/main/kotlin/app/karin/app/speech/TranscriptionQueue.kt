package app.karin.app.speech

import app.karin.app.capture.SegmentSpool
import app.karin.app.diagnostic.DiagnosticLog
import app.karin.app.model.ModelEntry
import app.karin.app.model.ModelManager
import app.karin.engine.speech.AsrEngine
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
 * D-085 changed the shape of the whole thing after the owner reported a warm phone, a five-minute
 * wait and no text:
 * * **the model is loaded once and its load is a reported event** — phase, duration, and the exact
 *   failure are part of [Progress], so "nothing happened" is no longer a possible screen;
 * * **a failed load is not retried every thirty seconds** — each failure costs one attempt, and after
 *   [MAX_LOAD_FAILURES] the queue refuses to try again until the owner asks (a loop that re-loads a
 *   800 MB model forever is how a phone gets hot with nothing to show);
 * * **a pass is bounded** — the button does [MANUAL_WINDOWS], the hourly worker does
 *   [worker windows], and neither of them runs whisper continuously.
 */
class TranscriptionQueue(
    private val spool: SegmentSpool,
    private val transcripts: TranscriptStore,
    private val models: ModelManager,
    private val modelsDir: File,
    private val settings: TranscriptionSettingsStore,
    /** Optional: when an embedding model is chosen, each transcript is also vectorised. */
    private val semantic: SemanticIndex? = null,
    /** The last pass, persisted so "it finished" survives the tab being recreated (D-090). */
    private val runs: TranscriptionRunStore? = null,
    /** Voice prints and the people they belong to; null disables speaker suggestions entirely. */
    private val speakers: SpeakerBook? = null,
) {
    private val store = InMemoryJobStore()
    private val coalescer = SegmentCoalescer(spool)
    // One transcriber at a time. The worker, the button and the service can all fire; two whisper
    // decodes on one phone is how it gets hot for no extra text (D-083).
    private val gate = kotlinx.coroutines.sync.Mutex()
    private var engine: AsrEngine? = null
    private var engineModelId: String? = null

    /** Load failures since the last success, and when the next automatic attempt is allowed. */
    private var loadFailures = 0
    private var nextAttemptAtMs = 0L

    /**
     * Stop request from the owner. Volatile and checked between windows: a native whisper decode is not
     * interruptible, so the honest promise is "stops after the window in flight" — at 12 s of audio that
     * is seconds, not minutes, and the UI says exactly that (D-090).
     */
    @Volatile
    private var stopRequested = false

    private val _state = MutableStateFlow(Progress())
    val state: StateFlow<Progress> = _state.asStateFlow()

    data class Progress(
        val running: Boolean = false,
        val done: Int = 0,
        val failed: Int = 0,
        val pending: Int = 0,
        val message: String? = null,
        /** idle | loading | transcribing | failed | blocked — what the tab prints verbatim. */
        val phase: String = "idle",
        /** The model file whisper was asked to open, so "which model?" is never a guess. */
        val model: String? = null,
        /** How long the last load took, in ms. A loaded model is cached for the process lifetime. */
        val loadMs: Long = 0,
        /** The first real error of the last pass, in the engine's own words. */
        val error: String? = null,
        val errorAtMs: Long = 0,
        /** Windows this pass will attempt, and the free Java heap at the time it started. */
        val windows: Int = 0,
        val freeHeapMb: Int = 0,
        val loadFailures: Int = 0,
        /** Segments parked after repeated failures; they need the owner's "retry" to come back (D-089). */
        val parked: Int = 0,
        /** Which window of the pass is being decoded, and how many the pass will attempt (D-090). */
        val windowIndex: Int = 0,
        val passStartedAtMs: Long = 0,
        val passFinishedAtMs: Long = 0,
        /** True when the owner pressed stop: the difference between "finished" and "I cancelled it". */
        val stoppedByOwner: Boolean = false,
    )

    fun pendingCount(): Int = spool.pendingTranscription().size

    /** The verdict of the previous pass, from disk; null when nothing has ever run. */
    fun lastRun(): TranscriptionRun? = runs?.last()

    /**
     * Asks the running pass to stop after the window in flight. Safe to call when nothing is running:
     * the next pass clears the flag on entry.
     */
    fun requestStop() {
        if (_state.value.running) {
            stopRequested = true
            _state.update { it.copy(message = "stopping after the current window…") }
            DiagnosticLog.event("SPEECH", "stop requested")
        } else {
            DiagnosticLog.event("SPEECH", "stop requested while idle")
        }
    }

    /** Was the last pass stopped by the owner rather than finished with the queue empty? */
    fun isStopRequested(): Boolean = stopRequested

    /** True when an automatic pass may run: not blocked by repeated load failures, and off back-off. */
    fun autoAllowed(nowMs: Long = System.currentTimeMillis()): Boolean =
        loadFailures < MAX_LOAD_FAILURES && nowMs >= nextAttemptAtMs

    /** Why automatic conversion is parked, or null when it is not. */
    fun blockedReason(nowMs: Long = System.currentTimeMillis()): String? = when {
        loadFailures >= MAX_LOAD_FAILURES ->
            "the model failed to load $loadFailures times — press “Test model” or “Transcribe now” to try again"
        nowMs < nextAttemptAtMs ->
            "next automatic attempt in ${((nextAttemptAtMs - nowMs) / 60_000) + 1} min after a failed load"
        else -> null
    }

    /**
     * Runs a bounded number of windows. Callers choose the budget: the button asks for more than the
     * hourly worker, because a person is waiting in one case and nobody is in the other.
     */
    suspend fun transcribePending(maxWindows: Int = MANUAL_WINDOWS): Progress {
        if (!gate.tryLock()) {
            DiagnosticLog.event("SPEECH", "pass skipped, already transcribing")
            return _state.value.copy(message = "already transcribing")
        }
        try {
            return transcribeLocked(maxWindows)
        } finally {
            gate.unlock()
        }
    }

    private suspend fun transcribeLocked(maxWindows: Int): Progress {
        stopRequested = false
        val startedAt = System.currentTimeMillis()
        val config = settings.get()
        // A configured server wins and makes the local whisper model optional (D-092). The phone then
        // only uploads a window and waits — the only way an accurate model fits this device at all.
        val remote = config.remote
        val useRemote = remote.usable
        val asrModel = if (useRemote) null else models.activeAsr()
        if (asrModel == null && !useRemote) {
            val why = if (WhisperAsrEngine.supported())
                "no speech model is set — import a multilingual whisper .bin in Models, or point the app at a server"
            else "this APK has no whisper native library — point the app at a server in the Record tab"
            _state.value = Progress(pending = pendingCount(), phase = "failed", error = why, errorAtMs = System.currentTimeMillis())
            DiagnosticLog.error("SPEECH", "no usable speech model", null, "reason" to why)
            return _state.value
        }
        // One label for the engine, printed everywhere, so "which engine ran?" is never a guess.
        val modelLabel = asrModel?.fileName ?: (remote.model + " @ " + remote.host)

        val coalesced = coalescer.coalesce(spool.pendingTranscription(), config)
        // Audio that cannot be read must stop being "pending" the moment we know, or every pass spends
        // its minutes on the same unreadable files (D-089).
        coalesced.unreadable.forEach { id ->
            spool.markUnreadable(id)
            DiagnosticLog.error("SPEECH", "segment audio unreadable, parked", null, "segment" to id)
        }
        val windows = coalesced.windows.take(maxWindows)
        if (windows.isEmpty()) {
            _state.value = Progress(
                pending = pendingCount(),
                phase = "idle",
                parked = spool.parkedCount(),
                model = modelLabel,
                message = if (coalesced.unreadable.isEmpty()) "nothing to transcribe"
                else "${coalesced.unreadable.size} segment(s) had no readable audio and are parked",
            )
            return _state.value
        }

        DiagnosticLog.event(
            "SPEECH", "pass start",
            "windows" to windows.size, "pending" to pendingCount(),
            "model" to modelLabel, "sizeMb" to (asrModel?.sizeBytes ?: 0L) / (1024 * 1024),
            "language" to config.language,
        )

        // The load is the expensive, silent part. Say it is happening, and time it.
        _state.value = Progress(
            running = true,
            phase = if (engine != null && engineModelId == engineKeyFor(asrModel, remote)) "transcribing" else "loading",
            model = modelLabel,
            windows = windows.size,
            pending = windows.size,
            freeHeapMb = freeHeapMb(),
            loadFailures = loadFailures,
            passStartedAtMs = startedAt,
        )

        val loaded = loadEngine(asrModel, config)
        if (loaded.isFailure) {
            val error = loaded.exceptionOrNull()?.message ?: "model did not load"
            loadFailures++
            nextAttemptAtMs = System.currentTimeMillis() + backoffMs(loadFailures)
            _state.value = Progress(
                running = false,
                phase = "failed",
                model = modelLabel,
                pending = pendingCount(),
                error = error,
                errorAtMs = System.currentTimeMillis(),
                loadFailures = loadFailures,
                freeHeapMb = freeHeapMb(),
                message = "model failed to load (attempt $loadFailures of $MAX_LOAD_FAILURES)",
            )
            DiagnosticLog.event(
                "SPEECH", "model failed to load", "model" to modelLabel,
                "error" to error, "failures" to loadFailures, "nextAttemptMin" to (backoffMs(loadFailures) / 60_000),
                "freeHeapMb" to freeHeapMb(),
            )
            return _state.value
        }
        val asr = loaded.getOrThrow()
        loadFailures = 0
        nextAttemptAtMs = 0
        val loadMs = _state.value.loadMs

        _state.value = _state.value.copy(
            phase = "transcribing",
            message = "transcribing ${windows.size} window(s) with ${modelLabel}",
        )
        DiagnosticLog.event("SPEECH", "engine ready", "model" to modelLabel, "loadMs" to loadMs, "freeHeapMb" to freeHeapMb())

        for (window in windows) store.enqueue(job(window.key))
        val byKey = windows.associateBy { it.key }
        val errors = mutableListOf<String>()
        // Which windows whisper could not read, and which ones it did — a strike only counts if the
        // window never produced text (a retry that succeeds must not park the audio) (D-089).
        val failedKeys = mutableSetOf<String>()
        val doneKeys = mutableSetOf<String>()

        var done = 0
        var failed = 0
        val runner = JobRunner(
            store = store,
            handlers = mapOf(
                Stage.TRANSCRIBE to StageHandler { job ->
                    val window = byKey[job.targetId] ?: error("window vanished")
                    // One decode is a guess; three decodes with different assumptions are a measurement
                    // (D-094). The first pass always runs; the others only when it was not convincing, or
                    // when the owner turned thorough mode on, because each extra pass is real battery.
                    suspend fun decodePass(
                        pass: SpeechScoring.Pass,
                        pcm: ShortArray,
                        language: String?,
                    ): Pair<SpeechScoring.Candidate, app.karin.engine.speech.Transcript> {
                        val result = asr.transcribe(pcm, window.sampleRate, language = language)
                        val transcript = result.getOrElse { cause ->
                            failedKeys += window.key
                            errors += (cause.message ?: cause::class.simpleName ?: "whisper failed")
                            DiagnosticLog.error(
                                "SPEECH", "window failed",
                                cause,
                                "ms" to window.durationMs, "segments" to window.ids.size, "pass" to pass.id,
                            )
                            throw IllegalStateException(cause.message ?: "whisper failed")
                        }
                        // Whisper repeats itself on short, noisy or musical audio — the owner heard «how
                        // are you» six times from one sentence (D-093). The JNI stops the self-conditioning
                        // and this removes what still slips through, counting every removal.
                        val (cleanedWindow, droppedSegments) = TranscriptCleaner.cleanWindow(transcript.segments.map { it.text })
                        val logprobs = transcript.segments.mapNotNull { it.logprob }
                        val noSpeech = transcript.segments.mapNotNull { it.noSpeechProb }.maxOrNull()
                        val candidate = SpeechScoring.Candidate(
                            pass = pass.id,
                            text = cleanedWindow.text,
                            language = transcript.language,
                            logprob = if (logprobs.isEmpty()) null else logprobs.average(),
                            noSpeechProb = noSpeech,
                            repeatsRemoved = cleanedWindow.removed + droppedSegments,
                        )
                        return candidate to transcript
                    }

                    val (firstCandidate, transcript) = decodePass(
                        SpeechScoring.Pass.AS_RECORDED,
                        window.pcm,
                        config.languageHint,
                    )
                    val candidates = mutableListOf(firstCandidate)
                    if (SpeechScoring.needsMorePasses(firstCandidate, config.thorough)) {
                        // Locking the language is the direct answer to "auto sometimes detects the wrong
                        // language"; normalising the level answers the quiet-room case. A pass that throws
                        // is skipped — the first one already produced text, and losing it to a retry would
                        // be worse than the disagreement.
                        for (pass in SpeechScoring.Pass.ESCALATION) {
                            val pcm = if (pass.normaliseLevel) SpeechScoring.normalisePcm(window.pcm) else window.pcm
                            val language = if (pass.lockLanguage) {
                                transcript.language ?: config.languageHint
                            } else {
                                config.languageHint
                            }
                            runCatching { decodePass(pass, pcm, language) }
                                .getOrNull()
                                ?.let { candidates += it.first }
                        }
                    }
                    val verdict = SpeechScoring.choose(candidates)
                    val text = verdict.best.text
                    val repeatsRemoved = verdict.best.repeatsRemoved
                    if (text.isEmpty()) {
                        failedKeys += window.key
                        errors += "whisper heard ${window.durationMs} ms of audio but produced no words"
                        error("no speech recognised")
                    }
                    val detected = (verdict.best.language ?: transcript.language)
                        ?.takeIf { it != "?" && it.isNotBlank() }
                    // Never the text itself: the log is a diagnostic, not a transcript.
                    DiagnosticLog.event(
                        "SPEECH", "window transcribed",
                        "ms" to window.durationMs, "chars" to text.length,
                        "segments" to window.ids.size, "lang" to (detected ?: "?"),
                        "repeatsRemoved" to repeatsRemoved,
                        "passes" to candidates.size,
                        "score" to "%.2f".format(SpeechScoring.score(verdict.best)),
                        "uncertain" to verdict.uncertain,
                    )
                    // Taken from audio that is about to be deleted, before it is deleted: after this line
                    // the only record of how someone sounded is these 28 numbers (D-096).
                    val voice = runCatching { VoiceFeatures.of(window.pcm, window.sampleRate) }.getOrNull()
                    val speakerMatch = if (settings.get().autoSpeakers) speakers?.match(voice) else null
                    val named = speakerMatch?.takeIf { it.confident }
                    transcripts.save(
                        TranscriptRecord(
                            segmentId = window.key,
                            segmentIds = window.ids,
                            text = text,
                            language = detected,
                            modelId = asr.modelId,
                            startMs = window.startMs,
                            endMs = window.endMs,
                            createdAt = System.currentTimeMillis(),
                            recordedAtEpochMs = window.recordedAtEpochMs,
                            // Only kept when there is a real choice to make, and only when the passes did
                            // not all say the same thing — otherwise every transcript would carry noise.
                            alternatives = if (candidates.size > 1 && candidates.any { it.text != text }) {
                                verdict.ranked
                                    .filter { it.text != text && it.text.isNotBlank() }
                                    .map {
                                        TranscriptAlternative(
                                            pass = it.pass,
                                            text = it.text,
                                            score = SpeechScoring.score(it),
                                            language = it.language,
                                        )
                                    }
                            } else {
                                emptyList()
                            },
                            uncertainty = verdict.reason,
                            speaker = named?.profile?.name,
                            speakerAuto = named != null,
                            speakerSimilarity = named?.similarity,
                            voice = voice?.toList() ?: emptyList(),
                        ),
                    )
                    if (named != null) {
                        DiagnosticLog.event(
                            "SPEECH", "speaker suggested",
                            "name" to named.profile?.name, "similarity" to "%.3f".format(named.similarity),
                            "margin" to "%.3f".format(named.margin),
                        )
                    }
                    // Every segment in the window is now text; the audio can go with it.
                    doneKeys += window.key
                    window.ids.forEach { spool.markTranscribed(it, detected) }
                    runCatching { semantic?.embedOne("speech:${window.key}", text) }
                },
            ),
            maxAttempts = 2,
        )

        var attempted = 0
        while (true) {
            // Stop is honoured between windows: a native decode already running cannot be interrupted, and
            // pretending otherwise would leave a "stopped" screen while whisper keeps the CPU (D-090).
            if (stopRequested) break
            val outcome = runner.runOnce()
            if (outcome == null) break
            attempted++
            when (outcome) {
                JobState.DONE -> {
                    done++
                    _state.update {
                        it.copy(
                            done = it.done + 1,
                            pending = (it.pending - 1).coerceAtLeast(0),
                            windowIndex = attempted,
                        )
                    }
                }
                JobState.FAILED -> {
                    failed++
                    _state.update {
                        it.copy(
                            failed = it.failed + 1,
                            pending = (it.pending - 1).coerceAtLeast(0),
                            windowIndex = attempted,
                        )
                    }
                }
                else -> Unit
            }
        }

        // One strike per window that ended without text; after SegmentSpool.MAX_ATTEMPTS the audio is
        // parked and the Record tab offers a retry instead of spending minutes on it every pass.
        (failedKeys - doneKeys).forEach { key ->
            byKey[key]?.ids?.forEach { spool.markAttemptFailed(it) }
        }

        val finishedAt = System.currentTimeMillis()
        val stopped = stopRequested
        val parked = spool.parkedCount()
        val progress = Progress(
            running = false,
            done = done,
            failed = failed,
            pending = pendingCount(),
            // "done" is a real state now: the tab can say it finished, and when (D-090).
            phase = when {
                stopped -> "stopped"
                failed > 0 && done == 0 -> "failed"
                else -> "done"
            },
            model = modelLabel,
            loadMs = loadMs,
            windows = windows.size,
            freeHeapMb = freeHeapMb(),
            loadFailures = loadFailures,
            error = errors.firstOrNull(),
            errorAtMs = if (errors.isEmpty()) 0 else finishedAt,
            parked = parked,
            windowIndex = attempted,
            passStartedAtMs = startedAt,
            passFinishedAtMs = finishedAt,
            stoppedByOwner = stopped,
            message = when {
                stopped && done == 0 -> "stopped — nothing converted in this pass"
                stopped -> "stopped after $done of ${windows.size} window(s)"
                failed > 0 && done == 0 -> "finished with nothing converted: $failed window(s) failed"
                failed > 0 -> "finished: $done converted, $failed failed"
                else -> "finished: $done window(s) → text in ${((finishedAt - startedAt) / 1000)} s"
            },
        )
        _state.value = progress
        runs?.let { store ->
            runCatching {
                store.save(
                    TranscriptionRun(
                        atMs = finishedAt,
                        durationMs = finishedAt - startedAt,
                        converted = done,
                        failed = failed,
                        parked = parked,
                        stoppedByOwner = stopped,
                        windows = windows.size,
                        model = modelLabel,
                        error = errors.firstOrNull(),
                    ),
                )
            }
        }
        DiagnosticLog.event(
            "SPEECH", "pass end",
            "done" to done, "failed" to failed, "pendingLeft" to progress.pending,
            "loadMs" to loadMs, "message" to progress.message,
        )
        return progress
    }

    /** Drops whatever engine is cached. Only whisper owns native memory; a server engine owns nothing. */
    private fun releaseEngine() {
        (engine as? WhisperAsrEngine)?.release()
        engine = null
        engineModelId = null
    }

    /** The identity of the engine the current settings describe — server or a specific local file. */
    private fun engineKeyFor(model: ModelEntry?, remote: RemoteSpeech): String =
        if (model == null) "remote:${remote.base}:${remote.model}:${remote.denoise}" else model.id

    /**
     * Loads the model and reports why it failed as a sentence, not as a boolean.
     *
     * Three failures look identical from the outside and must not: the APK has no native library, the
     * file is gone, and whisper refused the file (corrupt download, wrong quantisation, or simply not
     * enough RAM for a 800 MB model next to llama and TDLib).
     */
    private fun loadEngine(entry: ModelEntry?, config: TranscriptionSettings): Result<AsrEngine> {
        // A server engine needs no load: there is nothing to open, and pretending to "load" it would put
        // a meaningless few hundred milliseconds in the load counter (D-092).
        val remote = config.remote
        if (remote.usable) {
            val key = engineKeyFor(entry, remote)
            engine?.let { if (engineModelId == key) return Result.success(it) }
            releaseEngine()
            val created = RemoteAsrEngine(remote)
            engine = created
            engineModelId = key
            _state.update { it.copy(loadMs = 0) }
            DiagnosticLog.event(
                "SPEECH", "server engine selected",
                "host" to remote.host, "model" to remote.model, "denoise" to remote.denoise,
            )
            return Result.success(created)
        }
        val model = entry ?: return Result.failure(IllegalStateException("no speech model is selected"))
        engine?.let { if (engineModelId == model.id) return Result.success(it) }
        releaseEngine()

        if (!WhisperAsrEngine.supported()) {
            DiagnosticLog.error("SPEECH", "whisper native library missing")
            return Result.failure(IllegalStateException("this build has no whisper native library"))
        }
        val file = File(modelsDir, model.fileName)
        if (!file.exists()) return Result.failure(IllegalStateException("${model.fileName} is not in the model folder any more"))
        if (file.length() < 1_000_000) {
            DiagnosticLog.error("SPEECH", "model file too small", null, "model" to model.fileName, "bytes" to file.length())
            return Result.failure(IllegalStateException("${model.fileName} is only ${file.length()} bytes — the download did not finish"))
        }

        val started = System.currentTimeMillis()
        val created = runCatching {
            WhisperAsrEngine(
                model = file,
                threads = config.threads,
                initialPrompt = config.initialPrompt.takeIf { it.isNotBlank() },
            )
        }.getOrElse { return Result.failure(IllegalStateException("whisper threw while loading: ${it.message ?: it::class.simpleName}")) }

        if (!created.isAvailable) {
            val free = freeHeapMb()
            val hint = if (free in 0 until (model.sizeBytes / (1024 * 1024) / 2).toInt())
                " — only $free MB of heap is free, this model wants about ${model.sizeBytes / (1024 * 1024)} MB"
            else ""
            return Result.failure(
                IllegalStateException("whisper could not open ${model.fileName}$hint (corrupt file, unsupported quantisation, or out of memory)"),
            )
        }
        engine = created
        engineModelId = model.id
        _state.update { it.copy(loadMs = System.currentTimeMillis() - started) }
        return Result.success(created)
    }

    /**
     * Loads (or re-loads) the model on demand and reports the outcome. This is the button that answers
     * "is whisper even working on this phone?" without waiting for a pass to fail.
     */
    suspend fun probe(): String {
        DiagnosticLog.event("SPEECH", "probe requested")
        if (!gate.tryLock()) return "already transcribing"
        return try {
            val config = settings.get()
            // With a server configured, "Test model load" becomes "Test server": the question the owner
            // is actually asking is whether the address and token work (D-092).
            if (config.remote.usable) {
                val health = RemoteAsrEngine(config.remote).health()
                _state.value = Progress(
                    phase = if (health.ok) "idle" else "failed",
                    model = config.remote.model + " @ " + config.remote.host,
                    error = if (health.ok) null else health.message,
                    errorAtMs = if (health.ok) 0 else System.currentTimeMillis(),
                    message = health.message,
                )
                return if (health.ok) {
                    "server ok in ${health.latencyMs} ms" +
                        (health.serverModel?.let { " (model: $it)" } ?: "")
                } else "server: ${health.message}"
            }
            val model = models.activeAsr() ?: return "no speech model is set — import a .bin in Models"
            releaseEngine()
            loadFailures = 0
            nextAttemptAtMs = 0
            _state.value = Progress(running = true, phase = "loading", model = model.fileName, freeHeapMb = freeHeapMb())
            val result = loadEngine(model, config)
            val progress = result.fold(
                onSuccess = {
                    Progress(
                        phase = "idle",
                        model = model.fileName,
                        loadMs = _state.value.loadMs,
                        freeHeapMb = freeHeapMb(),
                        message = "model loaded in ${_state.value.loadMs} ms",
                    )
                },
                onFailure = { error ->
                    loadFailures++
                    Progress(
                        phase = "failed",
                        model = model.fileName,
                        error = error.message,
                        errorAtMs = System.currentTimeMillis(),
                        freeHeapMb = freeHeapMb(),
                        message = "model failed to load",
                    )
                },
            )
            _state.value = progress
            DiagnosticLog.event(
                "SPEECH", "probe finished",
                "ok" to result.isSuccess, "loadMs" to _state.value.loadMs,
                "message" to progress.message, "error" to progress.error,
            )
            progress.message ?: "unknown outcome"
        } finally {
            gate.unlock()
        }
    }

    private fun job(key: String): Job = Job(
        id = "",
        stage = Stage.TRANSCRIBE,
        targetKind = "speech-window",
        targetId = key,
        version = "whisper-v2",
        createdAtMs = System.currentTimeMillis(),
    )

    /** Forgets the last pass's counters; used when the user clears or stops. */
    fun reset() {
        loadFailures = 0
        nextAttemptAtMs = 0
        _state.value = Progress(pending = pendingCount())
    }

    fun release() {
        releaseEngine()
    }

    /** A failed load waits longer each time; a person pressing the button always jumps the queue. */
    private fun backoffMs(failures: Int): Long = when (failures) {
        0, 1 -> 5 * 60_000L
        2 -> 15 * 60_000L
        else -> 60 * 60_000L
    }

    private fun freeHeapMb(): Int = runCatching {
        val runtime = Runtime.getRuntime()
        ((runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()) / (1024 * 1024)).toInt()
    }.getOrDefault(-1)

    companion object {
        /** The button is a person waiting: two windows is roughly a minute of speech. */
        const val MANUAL_WINDOWS: Int = 2

        /** The hourly worker is nobody waiting: one window, so a hot phone is never the price. */
        const val WORKER_WINDOWS: Int = 1

        /** After this many failed loads the queue stops trying by itself (D-085). */
        const val MAX_LOAD_FAILURES: Int = 3
    }
}
