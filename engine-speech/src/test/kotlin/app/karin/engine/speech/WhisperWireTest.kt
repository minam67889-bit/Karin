package app.karin.engine.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wire format between the decoder and the app (D-098). This test exists because the previous format failed
 * on the phone with a parse error inside valid JSON; the replacement is only worth anything if it is pinned by
 * tests that run without a model, a device or a decoder.
 */
class WhisperWireTest {

    private val twoSegments = buildString {
        append("lang\ten\n")
        append("0\t150\t-0.195400\t0.000000\t I'm going to go.,\n")
        append("150\t240\t-0.705500\t0.010000\t This is a test.\n")
    }

    @Test
    fun `the lines format yields both segments`() {
        val transcript = WhisperWire.parse(twoSegments, 16_000)
        assertEquals("en", transcript.language)
        assertEquals(2, transcript.segments.size)
        assertEquals("I'm going to go.,", transcript.segments[0].text)
        assertEquals(0L, transcript.segments[0].range.startMs)
        assertEquals(1_500L, transcript.segments[0].range.endMs)
        assertEquals(-0.1954, transcript.segments[0].logprob!!, 1e-6)
        assertEquals(0.01, transcript.segments[1].noSpeechProb!!, 1e-6)
    }

    @Test
    fun `a comma, an apostrophe and Persian letters need no escaping`() {
        val raw = "lang\tfa\n0\t100\t-0.300000\t0.000000\tسلام، خوبی؟ «باشد»\n"
        val transcript = WhisperWire.parse(raw, 16_000)
        assertEquals("fa", transcript.language)
        assertEquals("سلام، خوبی؟ «باشد»", transcript.segments.single().text)
    }

    @Test
    fun `a tab inside the text does not shift the columns`() {
        // The text is the last column, so everything after the fourth tab belongs to it.
        val raw = "lang\ten\n0\t100\t-0.2\t0.0\tone\ttwo\n"
        assertEquals("one\ttwo", WhisperWire.parse(raw, 16_000).segments.single().text)
    }

    @Test
    fun `a broken record is skipped, not fatal`() {
        val raw = "lang\ten\nnot-a-record\n0\t100\t-0.2\t0.0\tkept\n"
        assertEquals(1, WhisperWire.parse(raw, 16_000).segments.size)
    }

    @Test
    fun `nan and inf read as unknown instead of as a number`() {
        val raw = "lang\ten\n0\t100\tnan\tinf\ttext\n"
        val segment = WhisperWire.parse(raw, 16_000).segments.single()
        assertNull(segment.logprob)
        assertNull(segment.noSpeechProb)
    }

    @Test
    fun `an unknown language is null, not the string question mark`() {
        assertNull(WhisperWire.parse("lang\t?\n", 16_000).language)
    }

    @Test
    fun `the old json payload still opens`() {
        val raw = """{"lang":"en","segments":[{"t0":0,"t1":150,"text":" I'm going to go.,",""" +
            """"logprob":-0.1954,"nspeech":0.0000}]}"""
        val transcript = WhisperWire.parse(raw, 16_000)
        assertEquals("en", transcript.language)
        assertEquals("I'm going to go.,", transcript.segments.single().text)
        assertEquals(-0.1954, transcript.segments.single().logprob!!, 1e-6)
    }

    @Test
    fun `garbage yields an empty transcript rather than an exception`() {
        val transcript = WhisperWire.parse("}{ not a payload", 16_000)
        assertTrue(transcript.segments.isEmpty())
        assertNull(transcript.language)
    }
}
