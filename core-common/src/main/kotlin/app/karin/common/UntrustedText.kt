package app.karin.common

/**
 * Text that came from outside the app (a Telegram message, a transcript, an import).
 *
 * Why a type and not a convention: `MODULE_BOUNDARIES.md` §4 and ADR-0010 require that
 * ingested content can never be passed where an *instruction* is expected. Prompt-building
 * APIs take `String` for system roles; they will not accept this type, so the mistake is a
 * compile error rather than a code-review finding.
 *
 * Construction is deliberately awkward: only [fromIngestionEdge] may build one, and it must
 * be called at the boundary where data enters (sync, ASR, import).
 */
@JvmInline
public value class UntrustedText internal constructor(private val raw: String) {

    /** True when the content contains characters commonly used to fake role/markup boundaries. */
    public val hasBoundaryMarkers: Boolean
        get() = raw.contains("<system", ignoreCase = true) ||
            raw.contains("</data", ignoreCase = true) ||
            raw.contains("<|im_start|>", ignoreCase = true) ||
            raw.contains("```system", ignoreCase = true)

    public val length: Int get() = raw.length

    /**
     * Renders the text for prompt inclusion inside a data fence. Angle brackets and fence
     * markers are neutralised so the text cannot close the surrounding block.
     */
    public fun forPrompt(): String = buildString(raw.length + 16) {
        for (ch in raw) {
            when (ch) {
                '<' -> append('\u2039')   // ‹
                '>' -> append('\u203A')   // ›
                '`' -> append('\u02CB')   // ˋ
                else -> append(ch)
            }
        }
    }

    /** For display in the UI — unmodified. Never use this to build a prompt. */
    public fun forDisplay(): String = raw

    override fun toString(): String = "UntrustedText(len=$length)"

    public companion object {
        /** The only sanctioned construction path: call it where data enters the app. */
        public fun fromIngestionEdge(raw: String): UntrustedText = UntrustedText(raw)
    }
}
