package app.karin.memory

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The wire contract between the LLM and the memory engine (docs/MEMORY_ENGINE.md §3.2).
 * Decoding is strict: unknown keys are an error, because an unexpected key means the model
 * (or a prompt-injection payload) is trying to widen the contract.
 */
@Serializable
public data class ExtractionBatch(
    val items: List<ExtractedItem> = emptyList(),
    val skipped: List<SkippedSource> = emptyList(),
)

@Serializable
public data class ExtractedItem(
    val kind: String,
    val claim: String,
    val subject: String? = null,
    @SerialName("occurred_at") val occurredAt: String? = null,
    @SerialName("occurred_precision") val occurredPrecision: String? = null,
    val confidence: Double = 0.5,
    val evidence: List<Evidence> = emptyList(),
    val commitment: ExtractedCommitment? = null,
    val people: List<String> = emptyList(),
)

@Serializable
public data class Evidence(
    val source: String,
    val quote: String,
)

@Serializable
public data class ExtractedCommitment(
    val direction: String? = null,
    @SerialName("due_at") val dueAt: String? = null,
    val status: String? = null,
)

@Serializable
public data class SkippedSource(val source: String, val reason: String)

public object ExtractionCodec {
    public val json: Json = Json {
        ignoreUnknownKeys = false
        isLenient = false
        encodeDefaults = true
        explicitNulls = false
    }

    public fun decode(raw: String): Result<ExtractionBatch> =
        runCatching { json.decodeFromString(ExtractionBatch.serializer(), raw) }

    /**
     * GBNF grammar for llama.cpp constrained decoding (docs/AI_RUNTIME.md §4).
     * Hand-maintained; [ExtractionGrammarTest] asserts it accepts the golden fixtures.
     * Kept as a string because the grammar is a contract, not generated code.
     */
    public val GBNF: String = """
        root        ::= "{" ws "\"items\"" ws ":" ws array ws "," ws "\"skipped\"" ws ":" ws array ws "}"
        array       ::= "[" ws (object (ws "," ws object)*)? ws "]"
        object      ::= "{" ws fields ws "}"
        fields      ::= "\"kind\":" ws kind ws "," ws "\"claim\":" ws string
                        (ws "," ws "\"confidence\":" ws number)?
                        (ws "," ws "\"evidence\":" ws evidence-array)?
        evidence-array ::= "[" ws (evidence (ws "," ws evidence)*)? ws "]"
        evidence    ::= "{" ws "\"source\":" ws string ws "," ws "\"quote\":" ws string ws "}"
        kind        ::= "\"FACT\"" | "\"PREFERENCE\"" | "\"EVENT\"" | "\"DECISION\"" | "\"PROMISE\"" | "\"TOPIC\""
        number      ::= ("0" | "1") ("." digit+)?
        digit       ::= [0-9]
        string      ::= "\"" ([^"\\] | "\\" ["\\/bfnrtu])* "\""
        ws          ::= [ \t\n]*
    """.trimIndent()
}
