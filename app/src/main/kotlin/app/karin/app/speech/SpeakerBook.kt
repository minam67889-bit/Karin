package app.karin.app.speech

import app.karin.app.store.EncryptedJson
import kotlinx.serialization.Serializable

/**
 * Who a voice belongs to, learned from the owner's own corrections (D-096).
 *
 * The rule the whole design rests on: **the app never invents a person.** It has a small set of voices the
 * owner has named ("me", "Ali"), and for each new window it either recognises one of them with a margin, or it
 * says nothing and leaves the label empty. A wrong name attached to a private conversation is worse than no
 * name — it is a factual claim about someone's words.
 *
 * Every automatic label is therefore provisional: it is marked `auto` in the record, the owner can rename it in
 * one tap, and each correction is counted so "how often is it right?" is a number with a denominator, not a
 * feeling (KI-58).
 */
@Serializable
data class SpeakerProfile(
    val id: String,
    val name: String,
    val isSelf: Boolean = false,
    val centroid: List<Float>,
    val samples: Int = 1,
    val createdAt: Long = 0,
)

@Serializable
data class SpeakerTally(
    val auto: Int = 0,
    val agreed: Int = 0,
) {
    /** Null until there is at least one confirmed auto label: "0 of 0" is not a success rate. */
    val accuracy: Double? get() = if (auto > 0) agreed.toDouble() / auto else null
}

@Serializable
private data class SpeakerFile(
    val profiles: List<SpeakerProfile> = emptyList(),
    val tally: SpeakerTally = SpeakerTally(),
)

data class SpeakerMatch(
    val profile: SpeakerProfile?,
    val similarity: Double,
    val margin: Double,
    /** True only when the best match clears both the floor and the gap to the runner-up. */
    val confident: Boolean,
)

class SpeakerBook(private val store: EncryptedJson) {

    companion object {
        private const val FILE = "speakers.json"

        /**
         * Cosine floor for "this is the same voice". Calibrated against spectral-timbre vectors, not against a
         * neural embedder, which is why it is generous: 0.92 admits the same person on a different day and
         * rejects a stranger, and the margin below stops two similar voices from being confused.
         */
        const val MIN_SIMILARITY = 0.92
        const val MIN_MARGIN = 0.03
    }

    private fun read(): SpeakerFile =
        store.read(FILE, SpeakerFile.serializer(), SpeakerFile())

    private fun write(value: SpeakerFile) = store.write(FILE, SpeakerFile.serializer(), value)

    fun profiles(): List<SpeakerProfile> = read().profiles

    fun tally(): SpeakerTally = read().tally

    /** True when nothing is enrolled yet — the UI uses this to ask for one sample before guessing. */
    fun isEmpty(): Boolean = read().profiles.isEmpty()

    /**
     * The best candidate for this voice print, with its confidence. Never throws: a broken or empty print is
     * "no match", which is the answer that attaches no name.
     */
    fun match(vector: FloatArray?): SpeakerMatch {
        if (vector == null || vector.size != VoiceFeatures.DIM) return SpeakerMatch(null, 0.0, 0.0, false)
        val scored = read().profiles
            .mapNotNull { profile ->
                val centroid = profile.centroid.toFloatArray()
                if (centroid.size != vector.size) null else profile to VoiceFeatures.similarity(centroid, vector)
            }
            .sortedByDescending { it.second }
        val best = scored.firstOrNull() ?: return SpeakerMatch(null, 0.0, 0.0, false)
        val runnerUp = scored.getOrNull(1)?.second ?: 0.0
        val margin = best.second - runnerUp
        val confident = best.second >= MIN_SIMILARITY && (scored.size == 1 || margin >= MIN_MARGIN)
        return SpeakerMatch(best.first, best.second, margin, confident)
    }

    /**
     * Names a voice: creates the profile, or adds the sample to the existing one.
     *
     * When a name that was only guessed is confirmed or corrected, [recordAuto] is called by the caller with the
     * verdict — that is what keeps [SpeakerTally] honest.
     */
    fun label(name: String, vector: FloatArray?, self: Boolean = false, nowMs: Long = 0): SpeakerProfile? {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return null
        val file = read()
        val existing = file.profiles.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        val updated = if (existing != null) {
            val centroid = if (vector != null && vector.size == existing.centroid.size) {
                VoiceFeatures.merge(existing.centroid.toFloatArray(), existing.samples, vector).toList()
            } else {
                existing.centroid
            }
            existing.copy(
                centroid = centroid,
                samples = if (vector != null && vector.size == existing.centroid.size) existing.samples + 1 else existing.samples,
                isSelf = existing.isSelf || self,
            )
        } else {
            SpeakerProfile(
                id = "sp-" + clean.lowercase().hashCode().toString(36),
                name = clean,
                isSelf = self,
                centroid = (vector ?: FloatArray(VoiceFeatures.DIM)).toList(),
                samples = if (vector != null) 1 else 0,
                createdAt = nowMs,
            )
        }
        val profiles = file.profiles.filterNot { it.id == updated.id } +
            updated.copy(centroid = normalise(updated.centroid))
        write(file.copy(profiles = profiles.filter { it.samples > 0 }))
        return updated
    }

    /** Records whether an automatic label survived the owner's correction. */
    fun recordAuto(agreed: Boolean) {
        val file = read()
        val tally = file.tally
        write(file.copy(tally = tally.copy(auto = tally.auto + 1, agreed = tally.agreed + if (agreed) 1 else 0)))
    }

    /** The owner's own voice, once enrolled — used to default the "this is me" button. */
    fun self(): SpeakerProfile? = read().profiles.firstOrNull { it.isSelf }

    fun forget(name: String) {
        val file = read()
        write(file.copy(profiles = file.profiles.filterNot { it.name.equals(name.trim(), ignoreCase = true) }))
    }

    fun clear() {
        write(SpeakerFile())
    }

    private fun normalise(values: List<Float>): List<Float> {
        var norm = 0.0
        for (v in values) norm += v.toDouble() * v
        if (norm <= 1e-12) return values
        val n = kotlin.math.sqrt(norm).toFloat()
        return values.map { it / n }
    }
}

/** Kept for callers that want a plain name; null means "unknown", never "someone". */
fun SpeakerMatch.nameOrNull(): String? = if (confident) profile?.name else null
