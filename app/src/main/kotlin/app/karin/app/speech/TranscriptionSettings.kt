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
    val initialPrompt: String =
        "این یک ضبط شخصی است. گفتگو ممکن است فارسی یا انگلیسی باشد. " +
            "This is a personal recording; the conversation may switch between Persian and English.",
    /** Windows shorter than this are merged with their neighbours before whisper sees them. */
    val minWindowMs: Int = 3_000,
    /** Upper bound: whisper decodes in 30 s chunks, so a window never exceeds that. */
    val maxWindowMs: Int = 25_000,
    /** Two, not four: four threads decode faster and heat the phone; the queue is not in a hurry. */
    val threads: Int = 2,
    /** Gaps larger than this are treated as separate utterances, not as one window. */
    val maxGapMs: Int = 1_500,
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
