package app.karin.common

/**
 * Normalises Persian/Arabic text for the search projection only — the original text is never
 * modified (`DATA_MODEL.md` §3.6). Applied identically to documents and queries; a mismatch
 * between the two sides is a silent recall bug, so both paths must call this one function.
 */
public object FarsiNormalizer {

    private val CHAR_MAP: Map<Char, Char> = buildMap {
        // Arabic Yeh / Alef Maksura -> Persian Yeh
        put('\u064A', '\u06CC'); put('\u0649', '\u06CC'); put('\u06D2', '\u06CC')
        // Arabic Kaf -> Persian Keheh
        put('\u0643', '\u06A9')
        // Alef variants -> bare Alef
        put('\u0622', '\u0627'); put('\u0623', '\u0627'); put('\u0625', '\u0627'); put('\u0671', '\u0627')
        // Heh variants
        put('\u06C0', '\u0647'); put('\u06C1', '\u0647'); put('\u06D5', '\u0647')
        // Arabic-Indic digits -> ASCII
        put('\u0660', '0'); put('\u0661', '1'); put('\u0662', '2'); put('\u0663', '3'); put('\u0664', '4')
        put('\u0665', '5'); put('\u0666', '6'); put('\u0667', '7'); put('\u0668', '8'); put('\u0669', '9')
        // Extended Arabic-Indic (Persian) digits -> ASCII
        put('\u06F0', '0'); put('\u06F1', '1'); put('\u06F2', '2'); put('\u06F3', '3'); put('\u06F4', '4')
        put('\u06F5', '5'); put('\u06F6', '6'); put('\u06F7', '7'); put('\u06F8', '8'); put('\u06F9', '9')
    }

    private fun isDiacritic(c: Char): Boolean =
        c in '\u064B'..'\u0652' ||   // harakat
            c == '\u0670' ||          // superscript alef
            c == '\u0653' || c == '\u0654' || c == '\u0655' ||
            c in '\u0656'..'\u065F' || c == '\u0640'   // tatweel

    private fun isInvisible(c: Char): Boolean =
        c == '\u200C' || c == '\u200D' || c == '\u200E' || c == '\u200F' ||
            c == '\u202A' || c == '\u202B' || c == '\u202C' || c == '\u202D' || c == '\u202E' ||
            c == '\u2066' || c == '\u2067' || c == '\u2068' || c == '\u2069' || c == '\uFEFF'

    public fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        for (raw in input) {
            if (isInvisible(raw)) continue
            if (isDiacritic(raw)) continue
            val mapped = CHAR_MAP[raw] ?: raw
            sb.append(mapped)
        }
        // collapse runs of whitespace, trim
        val collapsed = StringBuilder(sb.length)
        var lastWasSpace = true
        for (c in sb) {
            if (c.isWhitespace()) {
                if (!lastWasSpace) { collapsed.append(' '); lastWasSpace = true }
            } else {
                collapsed.append(c.lowercaseChar()); lastWasSpace = false
            }
        }
        return collapsed.toString().trim()
    }
}
