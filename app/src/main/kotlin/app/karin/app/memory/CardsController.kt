package app.karin.app.memory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.karin.app.AppSession
import app.karin.common.Ulid
import kotlinx.coroutines.launch

/** Capture and recall with no model involved — the part of the app that works on day one. */
class CardsController(
    private val session: AppSession,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {

    var query by mutableStateOf("")
        private set
    var cards by mutableStateOf(session.cards.all())
        private set

    val visible: List<Card> get() = if (query.isBlank()) cards else session.cards.search(query)

    /**
     * Search is unified: cards, speech transcripts and synced Telegram messages, ranked by the same
     * retriever the chat prompt uses (D-073). One box, because the owner does not think in tables.
     */
    var hits by mutableStateOf<List<app.karin.app.chat.ContextHit>>(emptyList())
        private set

    fun search(text: String) {
        query = text
        if (text.isBlank()) {
            hits = emptyList()
            return
        }
        scope.launch {
            hits = runCatching { session.retriever.retrieve(text, limit = 20) }.getOrDefault(emptyList())
        }
    }

    /** Speech transcripts, newest first — the other half of "memory". */
    var transcripts by mutableStateOf(session.transcripts.list())
        private set

    var showSpeech by mutableStateOf(false)
        private set

    /** Audio that exists and has no text yet, and what whisper is doing — so an empty tab explains itself. */
    var pendingSpeech by mutableStateOf(session.transcription.pendingCount())
        private set

    val speechProblem: String?
        get() = session.transcription.state.value.error

    val speechPhase: String
        get() = session.transcription.state.value.phase

    fun showCards() { showSpeech = false; refresh() }

    fun showTranscripts() { showSpeech = true; refreshTranscripts() }

    fun refreshTranscripts() { transcripts = session.transcripts.list() }

    /**
     * The owner's correction of a transcript (D-094). The vector for the old words is replaced, not kept:
     * a search that still finds the mistake would make the correction pointless.
     */
    fun editTranscript(segmentId: String, text: String) {
        val updated = session.transcripts.updateText(segmentId, text) ?: return
        app.karin.app.diagnostic.DiagnosticLog.event(
            "STORE", "transcript edited by the owner",
            "id" to segmentId, "chars" to updated.text.length,
        )
        refreshTranscripts()
        scope.launch { runCatching { session.semantic.reembed("speech:$segmentId", updated.text) } }
    }

    /** Adopts a different decode of the same audio; also the owner's decision, so it is marked edited. */
    fun chooseTranscriptVariant(segmentId: String, pass: String) {
        val updated = session.transcripts.chooseAlternative(segmentId, pass) ?: return
        app.karin.app.diagnostic.DiagnosticLog.event(
            "STORE", "transcript variant chosen",
            "id" to segmentId, "pass" to pass, "chars" to updated.text.length,
        )
        refreshTranscripts()
        scope.launch { runCatching { session.semantic.reembed("speech:$segmentId", updated.text) } }
    }

    fun deleteTranscript(segmentId: String) {
        session.transcripts.delete(segmentId)
        refreshTranscripts()
    }

    // ── speakers (D-096) ─────────────────────────────────────────────────────

    /** Everyone the app can recognise; empty until one voice is named. */
    val speakerProfiles: List<app.karin.app.speech.SpeakerProfile> get() = session.speakers.profiles()

    /** How often the app's own labels survived the owner's correction. */
    val speakerTally: app.karin.app.speech.SpeakerTally get() = session.speakers.tally()

    /**
     * Names the speaker of one transcript and teaches the profile from the print stored with it.
     *
     * Two things happen at once and they are deliberately separate: the record gets the owner's word (a fact),
     * and the profile gets one more sample (a statistic). A guessed label that the owner leaves alone counts as
     * a hit; one they change counts as a miss — that is the only honest way to know whether any of this works.
     */
    fun nameSpeaker(record: app.karin.app.speech.TranscriptRecord, name: String) {
        val clean = name.trim().take(40)
        session.transcripts.updateSpeaker(record.segmentId, clean.ifBlank { null }, auto = false) ?: return
        if (clean.isNotBlank()) {
            val vector = record.voice
                .takeIf { it.size == app.karin.app.speech.VoiceFeatures.DIM }
                ?.toFloatArray()
            session.speakers.label(
                name = clean,
                vector = vector,
                self = clean.equals("me", true) || clean.equals("من", true),
                nowMs = System.currentTimeMillis(),
            )
        }
        if (record.speakerAuto) {
            session.speakers.recordAuto(record.speaker.equals(clean, ignoreCase = true))
        }
        app.karin.app.diagnostic.DiagnosticLog.event(
            "STORE", "transcript speaker named",
            "segment" to record.segmentId,
            "name" to clean.ifBlank { "(cleared)" },
            "wasAuto" to record.speakerAuto,
        )
        refreshTranscripts()
    }

    fun forgetSpeaker(name: String) {
        session.speakers.forget(name)
        refreshTranscripts()
    }

    fun refresh() {
        cards = session.cards.all()
        transcripts = session.transcripts.list()
        pendingSpeech = session.transcription.pendingCount()
    }

    fun add(kind: String, title: String, body: String, core: Boolean, tags: List<String> = emptyList()) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        val now = System.currentTimeMillis()
        session.cards.save(
            Card(
                id = Ulid.at(now), kind = kind, title = trimmed, body = body.trim(),
                core = core, tags = tags, createdAt = now, updatedAt = now,
            ),
        )
        refresh()
    }

    fun toggleCore(card: Card) {
        session.cards.save(card.copy(core = !card.core, updatedAt = System.currentTimeMillis()))
        refresh()
    }

    fun delete(card: Card) {
        session.cards.delete(card.id)
        refresh()
    }

    val coreCount: Int get() = cards.count { it.core }
}
