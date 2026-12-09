package app.karin.common

import kotlin.test.Test
import kotlin.test.assertEquals

class FarsiNormalizerTest {

    @Test
    fun `arabic yeh and kaf map to persian forms`() {
        val arabic = "\u0643\u062A\u0627\u0628"      // كتاب with Arabic kaf
        val persian = "\u06A9\u062A\u0627\u0628"     // کتاب with Persian keheh
        assertEquals(FarsiNormalizer.normalize(persian), FarsiNormalizer.normalize(arabic))
    }

    @Test
    fun `persian and arabic digits normalise to ascii`() {
        assertEquals("1402 12 05", FarsiNormalizer.normalize("\u06F1\u06F4\u06F0\u06F2 \u06F1\u06F2 \u06F0\u06F5"))
        assertEquals("1402", FarsiNormalizer.normalize("\u0661\u0664\u0660\u0662"))
    }

    @Test
    fun `removes zwnj`() {
        // ZWNJ is removed without inserting a space; both index and query side agree.
        assertEquals("\u0645\u06CC\u0631\u0648\u0645", FarsiNormalizer.normalize("\u0645\u06CC\u200C\u0631\u0648\u0645"))
    }

    @Test
    fun `removes diacritics and tatweel`() {
        assertEquals("\u06A9\u062A\u0627\u0628", FarsiNormalizer.normalize("\u06A9\u0650\u062A\u064E\u0627\u0628"))
        assertEquals("\u06A9\u062A\u0627\u0628", FarsiNormalizer.normalize("\u06A9\u0640\u0640\u0640\u062A\u0627\u0628"))
    }

    @Test
    fun `collapses whitespace and lowercases`() {
        assertEquals("hello world", FarsiNormalizer.normalize("  Hello   WORLD  "))
    }

    @Test
    fun `is idempotent`() {
        val once = FarsiNormalizer.normalize("قرارداد را تا اسفند تمدید کردیم")
        assertEquals(once, FarsiNormalizer.normalize(once))
    }
}
