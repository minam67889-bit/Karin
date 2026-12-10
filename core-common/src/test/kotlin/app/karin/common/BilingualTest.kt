package app.karin.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BilingualTest {

    @Test
    fun `pure persian and pure english are recognised`() {
        assertEquals(TextScript.PERSIAN, Bilingual.scriptOf("سلام، خوبی؟"))
        assertEquals(TextScript.LATIN, Bilingual.scriptOf("hello, how are you?"))
        assertEquals("fa", Bilingual.languageHint("قرارداد را فرستادم"))
        assertEquals("en", Bilingual.languageHint("I sent the contract"))
    }

    @Test
    fun `digits and punctuation do not vote`() {
        assertEquals(TextScript.EMPTY, Bilingual.scriptOf("1234 ... !!  ?"))
        assertEquals(TextScript.PERSIAN, Bilingual.scriptOf("1402 12 05 ساعت 9"))
    }

    @Test
    fun `a mixed sentence is detected as code-switched and gets no single language tag`() {
        val s = "قرارداد NDA را با Acme امضا کردم"
        assertTrue(Bilingual.isCodeSwitched(s))
        assertNull(Bilingual.languageHint(s))
        assertEquals(TextScript.MIXED, Bilingual.scriptOf(s))
    }

    @Test
    fun `a short interjection tips the segment into mixed, which is honest about the uncertainty`() {
        assertFalse(Bilingual.isCodeSwitched("باشه"))
        assertEquals(TextScript.MIXED, Bilingual.scriptOf("باشه OK"))
        assertNull(Bilingual.languageHint("باشه OK"))
        assertEquals(TextScript.PERSIAN, Bilingual.scriptOf("باشه حتما"))
    }

    @Test
    fun `tokens survive persian punctuation and latin case folding`() {
        assertEquals(listOf("سلام", "دنیا"), Bilingual.searchTokens("سلام، دنیا!"))
        assertEquals(listOf("nda", "acme"), Bilingual.searchTokens("NDA، Acme"))
        assertTrue(Bilingual.searchTokens("a b c") == emptyList<String>(), "single characters carry no signal")
    }

    @Test
    fun `arabic presentation of a persian word yields the same tokens`() {
        val arabic = Bilingual.searchTokens("كتاب من")
        val persian = Bilingual.searchTokens("کتاب من")
        assertEquals(persian, arabic)
    }

    @Test
    fun `token limit keeps the first terms and stays stable`() {
        val many = (1..20).joinToString(" ") { "term$it" }
        assertEquals(12, Bilingual.searchTokens(many).size)
        assertEquals(Bilingual.searchTokens(many), Bilingual.searchTokens(many))
    }
}
