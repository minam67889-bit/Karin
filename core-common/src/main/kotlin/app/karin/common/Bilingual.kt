package app.karin.common

/**
 * Bilingual (Persian ⇄ English) text handling for a life-log whose owner mixes both languages in
 * one sentence and one recording (D-062).
 *
 * Design rules this file exists to enforce:
 * * **Never guess a language from a tag.** The script that dominates the letters decides; a
 *   sentence with no dominant script is *mixed*, not "unknown, default to English".
 * * **One fold for both sides.** Everything that participates in retrieval goes through
 *   [FarsiNormalizer.normalize] first, so a Persian document and its Latin query cannot diverge.
 * * **Code-switching is normal.** "قرارداد NDA با Acme" must stay searchable as three terms, not be
 *   rejected as malformed input.
 */
public enum class TextScript { PERSIAN, LATIN, MIXED, OTHER, EMPTY }

public object Bilingual {

    private fun isPersianLetter(cp: Int): Boolean =
        cp in 0x0600..0x06FF ||   // Arabic (includes Persian letters)
            cp in 0x0750..0x077F ||   // Arabic Supplement
            cp in 0x08A0..0x08FF ||   // Arabic Extended-A
            cp in 0xFB50..0xFDFF ||   // Arabic Presentation Forms-A
            cp in 0xFE70..0xFEFF      // Arabic Presentation Forms-B

    private fun isLatinLetter(cp: Int): Boolean = Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN

    /** Letter counts of each script, ignoring digits, punctuation and emoji. */
    private fun countScripts(text: String): Pair<Int, Int> {
        var persian = 0
        var latin = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            when {
                isPersianLetter(cp) -> persian++
                isLatinLetter(cp) && Character.isLetter(cp) -> latin++
            }
            i += Character.charCount(cp)
        }
        return persian to latin
    }

    /** Dominant script of the letters in [text]. */
    public fun scriptOf(text: String): TextScript {
        val (persian, latin) = countScripts(text)
        val total = persian + latin
        if (total == 0) return TextScript.EMPTY   // digits and punctuation carry no language
        val share = persian.toDouble() / total
        return when {
            share >= MIXED_THRESHOLD -> TextScript.PERSIAN
            share <= 1.0 - MIXED_THRESHOLD -> TextScript.LATIN
            else -> TextScript.MIXED
        }
    }

    /**
     * True when neither language clearly dominates, i.e. the sentence code-switches. Both languages
     * must contribute at least two letters, otherwise "OK سلام" (a one-word interjection) is not a
     * code-switch, it is a Persian sentence.
     */
    public fun isCodeSwitched(text: String): Boolean {
        val (persian, latin) = countScripts(text)
        return persian >= 2 && latin >= 2 && scriptOf(text) == TextScript.MIXED
    }

    /**
     * BCP-47 hint handed to the speech or extraction model, or `null` when the segment mixes both
     * languages and a single tag would throw information away.
     */
    public fun languageHint(text: String): String? = when (scriptOf(text)) {
        TextScript.PERSIAN -> "fa"
        TextScript.LATIN -> "en"
        else -> null
    }

    /**
     * Retrieval tokens: folded with [FarsiNormalizer], split on everything that is not a letter or
     * digit (so "NDA،" and "NDA." collide as intended), single characters dropped, order-free dedupe.
     */
    public fun searchTokens(text: String, minLength: Int = 2, limit: Int = 12): List<String> {
        val folded = FarsiNormalizer.normalize(text)
        if (folded.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.length >= minLength) out.add(current.toString())
            current.setLength(0)
        }
        var i = 0
        while (i < folded.length) {
            val cp = folded.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) current.appendCodePoint(cp) else flush()
            i += Character.charCount(cp)
        }
        flush()
        return out.take(limit)
    }

    /** 80% of the letters must come from one script before we call the text monolingual. */
    public const val MIXED_THRESHOLD: Double = 0.8
}
