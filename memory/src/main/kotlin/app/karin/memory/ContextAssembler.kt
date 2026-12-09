package app.karin.memory

import app.karin.common.UntrustedText
import app.karin.domain.model.MemoryItem
import app.karin.domain.model.TrustClass
import app.karin.domain.port.ContextBlock
import app.karin.domain.port.TrustLabel
import app.karin.domain.port.Turn

/**
 * Builds the retrieval context under a hard token budget (docs/MEMORY_ENGINE.md §5.4).
 *
 * Two properties matter more than ranking quality:
 *  1. retrieved text is always rendered inside a `<data …>` fence, so it cannot impersonate the
 *     system prompt or a previous assistant turn;
 *  2. every block carries the id that answers will cite, so a claim without a source is visible.
 */
public class ContextAssembler(
    private val contextTokenBudget: Int = 2_048,
    private val estimateTokens: (String) -> Int = { text -> text.length / 3 + 1 },
) {

    public data class Hit(
        val id: String,
        val sourceLabel: String,
        val text: String,
        val trust: TrustLabel,
        val score: Double,
    )

    public data class Pack(
        val blocks: List<ContextBlock>,
        val coreLines: List<String>,
        val droppedHits: Int,
        val estimatedTokens: Int,
    ) {
        public val citedIds: Set<String> get() = blocks.map { it.id }.toSet()

        /** Deterministic rendering used both for the prompt and for the stored manifest. */
        public fun render(): String = buildString {
            if (coreLines.isNotEmpty()) {
                appendLine("<core>")
                coreLines.forEach { appendLine(it) }
                appendLine("</core>")
            }
            for (b in blocks) {
                appendLine("""<data id="${b.id}" src="${b.sourceLabel}" trust="${b.trust.name}">""")
                appendLine(b.text)
                appendLine("</data>")
            }
        }
    }

    public fun assemble(
        core: List<MemoryItem>,
        hits: List<Hit>,
        history: List<Turn> = emptyList(),
        reservedForAnswer: Int = 0,
        reservedForSystem: Int = 0,
    ): Pack {
        val budget = (contextTokenBudget - reservedForAnswer - reservedForSystem).coerceAtLeast(0)

        val coreLines = core
            .sortedByDescending { it.confidence }
            .joinToString("\n") { "- ${it.claim}" }
            .let { if (it.isBlank()) emptyList() else it.lines() }
            .fold(mutableListOf<String>()) { acc, line ->
                if (estimateTokens(acc.joinToString("\n") + line) <= CORE_BUDGET) acc.add(line)
                acc
            }

        var used = estimateTokens(coreLines.joinToString("\n"))

        // History is bounded first: recent turns are cheap and keep the dialogue coherent.
        val historyBudget = (budget * 0.2).toInt()
        var historyUsed = 0
        history.takeLast(8).forEach { turn ->
            historyUsed += estimateTokens(turn.text)
        }
        if (historyUsed > historyBudget) historyUsed = historyBudget
        used += historyUsed

        val ordered = hits.sortedWith(
            compareByDescending<Hit> { it.score }
                .thenBy { if (it.trust == TrustLabel.OBSERVED) 0 else 1 },
        )

        val blocks = mutableListOf<ContextBlock>()
        var dropped = 0
        for (hit in ordered) {
            val cost = estimateTokens(hit.text) + 8
            if (used + cost > budget) { dropped++; continue }
            used += cost
            blocks += ContextBlock(
                id = hit.id,
                sourceLabel = hit.sourceLabel,
                // Fencing happens here, once, so no caller can forget it.
                text = UntrustedText.fromIngestionEdge(hit.text).forPrompt(),
                trust = hit.trust,
            )
        }

        return Pack(blocks = blocks, coreLines = coreLines, droppedHits = dropped, estimatedTokens = used)
    }

    public companion object {
        public const val CORE_BUDGET: Int = 200
    }
}
