package app.karin.app.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Decode it three ways and keep the best" is only better than one decode if the scoring is honest, so the
 * rules are pinned here (D-094). Pure Kotlin: no model, no Android.
 */
class SpeechScoringTest {

    private fun candidate(
        text: String,
        logprob: Double?,
        noSpeech: Double? = 0.05,
        pass: String = "as-recorded",
        repeats: Int = 0,
    ) = SpeechScoring.Candidate(
        pass = pass,
        text = text,
        language = "fa",
        logprob = logprob,
        noSpeechProb = noSpeech,
        repeatsRemoved = repeats,
    )

    @Test
    fun `the confident decode wins`() {
        val good = candidate("چه خبر", logprob = -0.30, pass = "language-locked")
        val bad = candidate("چه خاما", logprob = -0.95, pass = "as-recorded")
        assertEquals(good, SpeechScoring.choose(listOf(bad, good)).best)
    }

    @Test
    fun `a confident hallucination loses to a humbler true answer`() {
        // High no-speech probability is the hallucination signal; it must outweigh a better logprob.
        val hallucination = candidate("ممنون از تماشای این ویدیو", logprob = -0.20, noSpeech = 0.9)
        val speech = candidate("سلام خوبی", logprob = -0.60, noSpeech = 0.05)
        assertEquals(speech, SpeechScoring.choose(listOf(hallucination, speech)).best)
    }

    @Test
    fun `repetition counts against a decode`() {
        val looping = candidate("how are you how are you", logprob = -0.35, repeats = 3)
        val clean = candidate("how are you", logprob = -0.40, repeats = 0)
        assertEquals(clean, SpeechScoring.choose(listOf(looping, clean)).best)
    }

    @Test
    fun `a single candidate is never uncertain`() {
        val verdict = SpeechScoring.choose(listOf(candidate("سلام", logprob = -0.9, noSpeech = 0.8)))
        assertFalse(verdict.uncertain)
        assertEquals(null, verdict.reason)
    }

    @Test
    fun `two different texts at similar scores are uncertain`() {
        val a = candidate("چه خبر", logprob = -0.50, pass = "as-recorded")
        val b = candidate("چه خاما", logprob = -0.52, pass = "language-locked")
        val verdict = SpeechScoring.choose(listOf(a, b))
        assertTrue(verdict.uncertain)
        assertTrue(verdict.reason!!.contains("disagree") || verdict.reason!!.contains("scored"))
    }

    @Test
    fun `identical texts with a clear winner are not uncertain`() {
        val a = candidate("سلام خوبی", logprob = -0.30, pass = "as-recorded")
        val b = candidate("سلام خوبی", logprob = -0.85, pass = "level-normalised")
        val verdict = SpeechScoring.choose(listOf(a, b))
        assertFalse(verdict.uncertain)
    }

    @Test
    fun `similarity sees through punctuation and ZWNJ`() {
        assertTrue(SpeechScoring.similarity("سلام، خوبی؟", "سلام خوبی") > 0.9)
        assertTrue(SpeechScoring.similarity("چه خبر", "چه خاما") < 0.75)
    }

    @Test
    fun `an unsure first decode escalates, a confident one does not`() {
        assertFalse(SpeechScoring.needsMorePasses(candidate("سلام خوبی", logprob = -0.30), thorough = false))
        assertTrue(SpeechScoring.needsMorePasses(candidate("سلام", logprob = -0.95), thorough = false))
        assertTrue(SpeechScoring.needsMorePasses(candidate("سلام", logprob = -0.20, noSpeech = 0.7), thorough = false))
        assertTrue(SpeechScoring.needsMorePasses(candidate("سلام خوبی", logprob = -0.30), thorough = true))
    }

    @Test
    fun `empty text is a failure, whatever the score says`() {
        val verdict = SpeechScoring.choose(
            listOf(candidate("", logprob = -0.1), candidate("سلام", logprob = -0.8)),
        )
        assertEquals("سلام", verdict.best.text)
    }

    @Test
    fun `quiet audio is lifted and loud audio is left alone`() {
        val quiet = ShortArray(100) { 300 }
        val lifted = SpeechScoring.normalisePcm(quiet)
        assertTrue(lifted.maxOrNull()!! > quiet.maxOrNull()!!)
        val loud = ShortArray(100) { 30_000 }
        assertEquals(loud.toList(), SpeechScoring.normalisePcm(loud).toList())
    }

    @Test
    fun `silence is never amplified`() {
        val silence = ShortArray(100)
        assertEquals(silence.toList(), SpeechScoring.normalisePcm(silence).toList())
    }
}
