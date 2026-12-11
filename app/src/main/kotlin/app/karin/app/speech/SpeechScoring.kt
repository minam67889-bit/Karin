package app.karin.app.speech

/**
 * "Decode it more than once and keep the best" (D-094).
 *
 * The owner's report was precise: the text is often right, but sometimes wrong, and language detection on
 * `auto` picks the wrong language. Both are characteristics of a single greedy decode of a short window on
 * a small quantised model — and both are *visible* while decoding: whisper reports its own average
 * log-probability per segment, and its no-speech probability. This file turns those two numbers into a
 * decision, instead of trusting the first answer just because it arrived first.
 *
 * Three passes, each attacking a different failure:
 * * **as recorded** — the normal decode, and the only one that runs by default;
 * * **language locked** — the same audio with the language pinned to what the first pass detected (or to
 *   the owner's setting). Short windows are where auto-detection is least reliable, and locking it removes
 *   a whole class of "it translated my sentence" errors;
 * * **level normalised** — the same audio scaled to a healthy peak. Whisper's decoder is genuinely
 *   sensitive to level, and a quiet phone across a room is the normal case here.
 *
 * Everything here is pure: given candidates it returns a ranking and a verdict, so it can be unit-tested
 * without a model, a phone or a network.
 */
internal object SpeechScoring {

    /**
     * Below this, a single decode is not trusted and the queue spends more time on the window.
     * -0.75 is roughly "the model was unsure of several tokens"; healthy Persian/English decodes measured
     * with this app sit around -0.25 to -0.45.
     */
    const val LOW_CONFIDENCE = -0.75

    /** Two decodes closer than this in score, but different in words, are a genuine disagreement. */
    const val TIE_MARGIN = 0.06

    /** Below this text similarity the two best decodes disagree about what was said. */
    const val SAME_MEANING = 0.75

    /** One decode of one window. */
    data class Candidate(
        /** Which pass produced it: `as-recorded`, `language-locked`, `level-normalised`. */
        val pass: String,
        val text: String,
        val language: String?,
        val logprob: Double?,
        val noSpeechProb: Double?,
        /** Repeats the cleaner removed; a decode that repeated itself is a decode that struggled. */
        val repeatsRemoved: Int = 0,
    ) {
        val chars: Int get() = text.length
    }

    /**
     * Higher is better.
     *
     * The no-speech probability is weighted hardest (×1.5): a confident hallucination over silence is the
     * worst outcome for this owner, worse than a shorter, humbler transcript. Repetition is penalised
     * slightly because it correlates with loops even after the cleaner has removed the visible copies.
     */
    fun score(candidate: Candidate): Double {
        val logprob = candidate.logprob ?: -0.9     // unknown confidence is treated as poor, not as perfect
        val noSpeech = candidate.noSpeechProb ?: 0.0
        val repeatPenalty = 0.08 * candidate.repeatsRemoved
        val emptyPenalty = if (candidate.text.isBlank()) 5.0 else 0.0
        return logprob - 1.5 * noSpeech - repeatPenalty - emptyPenalty
    }

    /**
     * How much two decodes say the same thing: character trigram overlap after normalisation.
     *
     * Character trigrams rather than words, because the disagreements that matter here are inside words
     * («چه خاما» vs «چه خبر») and a word-based measure would call those unrelated.
     */
    fun similarity(a: String, b: String): Double {
        val left = trigrams(a)
        val right = trigrams(b)
        if (left.isEmpty() && right.isEmpty()) return 1.0
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val shared = left.intersect(right).size.toDouble()
        val union = left.union(right).size.toDouble()
        return if (union == 0.0) 0.0 else shared / union
    }

    private fun trigrams(text: String): Set<String> {
        val cleaned = TranscriptCleaner.normalize(text).lowercase().filter { it.isLetterOrDigit() || it == ' ' }
        if (cleaned.length < 3) return if (cleaned.isEmpty()) emptySet() else setOf(cleaned)
        val out = HashSet<String>(cleaned.length)
        for (index in 0..cleaned.length - 3) out += cleaned.substring(index, index + 3)
        return out
    }

    data class Verdict(
        val best: Candidate,
        /** Ranked best first, so the UI can offer the alternatives in the order they earned. */
        val ranked: List<Candidate>,
        /** True when the decodes disagree enough that the owner should choose, not the app. */
        val uncertain: Boolean,
        /** Why it is uncertain, in words the screen can print; null when it is not. */
        val reason: String? = null,
    )

    /**
     * Picks a winner and says whether the choice was close.
     *
     * A single candidate is never "uncertain": there is nothing to disagree with, and pretending otherwise
     * would put a question mark on every transcript.
     */
    fun choose(candidates: List<Candidate>): Verdict {
        require(candidates.isNotEmpty()) { "no candidates" }
        val ranked = candidates.sortedByDescending { score(it) }
        val best = ranked.first()
        if (ranked.size == 1) return Verdict(best = best, ranked = ranked, uncertain = false)
        val second = ranked[1]
        val gap = score(best) - score(second)
        val agreement = similarity(best.text, second.text)
        val uncertain = agreement < SAME_MEANING || gap < TIE_MARGIN || best.text.isBlank()
        val reason = when {
            best.text.isBlank() -> "no pass produced text"
            agreement < SAME_MEANING ->
                "the passes disagree (${(agreement * 100).toInt()}% overlap) — best guess shown, pick another if it is wrong"
            gap < TIE_MARGIN -> "the passes scored within ${"%.2f".format(gap)} of each other"
            else -> null
        }
        return Verdict(best = best, ranked = ranked, uncertain = uncertain, reason = reason)
    }

    /** Should this window be decoded again? Only when the first attempt was not convincing. */
    fun needsMorePasses(first: Candidate, thorough: Boolean): Boolean {
        if (thorough) return true
        val scored = score(first)
        return first.text.isBlank() ||
            first.logprob == null ||
            scored < LOW_CONFIDENCE ||
            first.noSpeechProb != null && first.noSpeechProb > 0.4
    }

    /**
     * One pass definition. [lockLanguage] and [normaliseLevel] are the two things this app can change
     * without changing the audio itself; the rest of whisper's knobs move accuracy in unpredictable
     * directions on Persian and were left alone.
     */
    data class Pass(
        val id: String,
        val label: String,
        val lockLanguage: Boolean,
        val normaliseLevel: Boolean,
    ) {
        companion object {
            val AS_RECORDED = Pass("as-recorded", "as recorded", lockLanguage = false, normaliseLevel = false)
            val LANGUAGE_LOCKED = Pass("language-locked", "language locked", lockLanguage = true, normaliseLevel = false)
            val LEVEL_NORMALISED = Pass("level-normalised", "level normalised", lockLanguage = true, normaliseLevel = true)

            /** The extra passes, in the order they are attempted when the first one is not convincing. */
            val ESCALATION: List<Pass> = listOf(LANGUAGE_LOCKED, LEVEL_NORMALISED)
        }
    }

    /**
     * Scales PCM so the loudest sample sits at [peak] of full scale.
     *
     * Only applied when the clip is quiet: amplifying a clip that is already loud would clip it, and
     * clipping is worse for recognition than the quiet.
     */
    fun normalisePcm(pcm: ShortArray, peak: Double = 0.7): ShortArray {
        var loudest = 0
        for (sample in pcm) {
            val magnitude = kotlin.math.abs(sample.toInt())
            if (magnitude > loudest) loudest = magnitude
        }
        if (loudest == 0) return pcm
        val currentPeak = loudest / 32768.0
        if (currentPeak >= peak) return pcm
        val gain = (peak / currentPeak).coerceAtMost(8.0)      // never more than +18 dB
        return ShortArray(pcm.size) { index ->
            (pcm[index] * gain).toInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
