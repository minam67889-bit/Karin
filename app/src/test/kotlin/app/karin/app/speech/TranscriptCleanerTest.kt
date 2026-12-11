package app.karin.app.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The owner's exact complaint, as tests (D-093): «how are you» said once, written six times.
 * Pure Kotlin, no Android imports, so it runs in the plain JVM unit tests.
 */
class TranscriptCleanerTest {

    @Test
    fun `six copies of one sentence become one`() {
        val phrase = "how are you"
        val text = List(6) { phrase }.joinToString(" ")
        val cleaned = TranscriptCleaner.clean(text)
        assertEquals("how are you", cleaned.text)
        assertTrue("removals must be counted", cleaned.removed >= 1)
    }

    @Test
    fun `normal sentence is untouched`() {
        val cleaned = TranscriptCleaner.clean("I am fine, thank you. And you?")
        assertEquals("I am fine, thank you. And you?", cleaned.text)
        assertEquals(0, cleaned.removed)
    }

    @Test
    fun `consecutive duplicate sentence is removed once`() {
        val cleaned = TranscriptCleaner.clean("hello there. hello there.")
        assertEquals("hello there.", cleaned.text)
        assertEquals(1, cleaned.removed)
    }

    @Test
    fun `persian emphasis survives`() {
        assertEquals("خیلی خیلی خوب بود", TranscriptCleaner.clean("خیلی خیلی خوب بود").text)
    }

    @Test
    fun `non adjacent repetition is kept`() {
        val text = "I said no. Then I thought about it. I said no."
        assertEquals(text, TranscriptCleaner.clean(text).text)
    }

    @Test
    fun `duplicate segments are dropped and counted`() {
        val (kept, removed) = TranscriptCleaner.dropSegmentRepeats(listOf("how are you", "how are you", "fine"))
        assertEquals(listOf("how are you", "fine"), kept)
        assertEquals(1, removed)
    }

    @Test
    fun `arabic letters become persian`() {
        assertEquals("کتاب علی", TranscriptCleaner.normalize("كتاب علي"))
    }

    @Test
    fun `arabic digits become ascii`() {
        assertEquals("ساعت 4 است", TranscriptCleaner.normalize("ساعت ٤ است"))
    }

    @Test
    fun `blank input stays blank`() {
        assertEquals("", TranscriptCleaner.clean("   ").text)
    }
}
