package app.karin.app.speech

import app.karin.app.store.EncryptedJson
import kotlinx.serialization.Serializable

/**
 * How speech becomes text (D-082), stored so a restart does not silently change behaviour.
 *
 * Every default here exists because of something heard on a real device:
 * * [minWindowMs] = 3 s — whisper on a 0.8 s clip produces confident nonsense; a window that short has
 *   no context to disambiguate «سلام» from «السلام»;
 * * [language] = "auto" but overridable — per-clip detection on short windows is the other half of the
 *   same problem, and a person who speaks mostly Persian can say so;
 * * [initialPrompt] — whisper biases towards words it has already "seen"; naming the languages and a
 *   handful of domain words is free accuracy.
 *
 * D-085 changed what [autoTranscribe] means: it is the **hourly queue**, not a continuous loop. The
 * continuous loop ran whisper every 30 seconds next to a live microphone, heated the phone and never
 * produced a transcript the owner could see. Off means "only when I press the button".
 */
@Serializable
data class TranscriptionSettings(
    val autoTranscribe: Boolean = true,
    /** "auto" | "fa" | "en" — passed to whisper as-is. */
    val language: String = "auto",
    /**
     * Empty by default (D-091). The old bilingual prompt made whisper *repeat the sentence* on two of six
     * measured clips — the prompt is decoded context, not an instruction. An empty prompt is neutral; a
     * single-language one is fine; a two-language mix is not.
     */
    val initialPrompt: String = "",
    /** Windows shorter than this are merged with their neighbours before whisper sees them. */
    val minWindowMs: Int = 3_000,
    /**
     * Upper bound on one decode (D-089). 25 s was too much: a single window then took minutes on two
     * threads, looked hung, and one failure cost the whole pass. 12 s halves the worst case and keeps
     * the queue responsive.
     */
    val maxWindowMs: Int = 12_000,
    /**
     * Four, not two (D-089). Two threads were chosen to be gentle, but the measured effect was the same
     * heat for twice the wall-clock time — more time at full CPU, more of the phone warm, and the owner
     * waiting. Four finishes sooner and lets the phone cool sooner.
     */
    val threads: Int = 4,
    /** Gaps larger than this are treated as separate utterances, not as one window. */
    val maxGapMs: Int = 1_500,
    /**
     * Decode each window up to three times and keep the best (D-094). Off by default: it costs up to three
     * times the battery and time, and the queue already escalates by itself when a single decode looks
     * unconvincing. On means "always thorough", which is what the owner asked for as a manual choice.
     */
    val thorough: Boolean = false,
    /**
     * Suggest who was speaking (D-096). On by default because it costs nothing extra: the voice print is
     * computed from audio that is about to be deleted anyway. Suggestions are marked and always correctable;
     * with no voice enrolled it produces nothing.
     */
    val autoSpeakers: Boolean = true,
    /**
     * Where recognition runs (D-092). Empty/off means "whisper on this phone", exactly as before, so an
     * install that never opened the settings behaves identically.
     */
    val remote: RemoteSpeech = RemoteSpeech(),
) {
    val languageHint: String? get() = language.takeIf { it != "auto" && it.isNotBlank() }

    companion object {
        const val LANGUAGE_AUTO = "auto"
    }
}

class TranscriptionSettingsStore(private val store: EncryptedJson) {
    private val name = "transcription-settings.json"

    fun get(): TranscriptionSettings = store.read(name, TranscriptionSettings.serializer(), TranscriptionSettings())

    fun set(value: TranscriptionSettings) = store.write(name, TranscriptionSettings.serializer(), value)

    fun update(block: (TranscriptionSettings) -> TranscriptionSettings) = set(block(get()))
}
