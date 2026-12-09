package app.karin.agent

import app.karin.common.KarinClock
import app.karin.common.Ulid

/**
 * The closed tool set (docs/AGENT_SECURITY.md §2). Adding a tool is an ADR plus red-team
 * fixtures — never a configuration toggle, and never something loaded from a URL or a file.
 */
public enum class ToolName {
    SEARCH_MEMORY,
    GET_PERSON,
    GET_TIMELINE,
    CREATE_NOTE,
    MARK_COMMITMENT_DONE,
    SEND_TELEGRAM_MESSAGE,
}

public enum class RiskClass {
    READ_ONLY,
    MUTATING,
    EGRESS,

    /** Irreversible or reaches another human. Confirm with a typed/long-press gate. */
    DESTRUCTIVE,
}

public enum class ArgType { TEXT, ENUM, INT_RANGE, ID_LIST, INSTANT_MS }

public data class ArgSpec(
    val name: String,
    val type: ArgType,
    val required: Boolean,
    val maxLength: Int = 200,
    val enumValues: Set<String> = emptySet(),
    val min: Long = 0,
    val max: Long = Long.MAX_VALUE,
    val maxItems: Int = 20,
)

public data class ToolSpec(
    val name: ToolName,
    val risk: RiskClass,
    val args: List<ArgSpec>,
    val description: String,
    val defaultGranted: Boolean,
)

/**
 * A validated, typed argument value. The only way to build one is [ArgValidator]; there is no
 * path from raw model text to a tool parameter without passing through typed reconstruction.
 */
public class ValidatedArgs internal constructor(
    private val values: Map<String, Any>,
) {
    public fun text(name: String): String {
        val raw = values[name]
        return raw as? String ?: throw IllegalArgumentException("arg '$name' is not text")
    }

    public fun int(name: String): Long {
        val raw = values[name]
        return raw as? Long ?: throw IllegalArgumentException("arg '$name' is not an int")
    }

    public fun ids(name: String): List<String> {
        val raw = values[name]
        if (raw !is List<*>) throw IllegalArgumentException("arg '$name' is not an id list")
        val out = ArrayList<String>(raw.size)
        for (element in raw) if (element is String) out.add(element)
        return out
    }

    public fun has(name: String): Boolean = values.containsKey(name)
    public fun keys(): Set<String> = values.keys
    override fun toString(): String = "ValidatedArgs(${values.keys})"
}

/** A raw tool call exactly as the model emitted it — untrusted until validated. */
public data class RawToolCall(val tool: String, val args: Map<String, String>)

public sealed class ProposalOutcome {
    public data class Denied(val reason: DenyReason, val auditId: String) : ProposalOutcome()
    public data class NeedsConfirmation(val preview: ConfirmationPreview, val auditId: String) : ProposalOutcome()
    public data class Executed(val result: ToolResult, val auditId: String) : ProposalOutcome()
}

public enum class DenyReason {
    UNKNOWN_TOOL, INVALID_ARGS, SEMANTIC, NO_CAPABILITY, AGENT_DISABLED,
    RATE_LIMITED, CIRCUIT_OPEN, SCOPE_VIOLATION, TOOL_DISABLED,
}

/** Everything the user needs to judge an action, and nothing else. */
public data class ConfirmationPreview(
    val tool: ToolName,
    val risk: RiskClass,
    val headline: String,
    val detailLines: List<String>,
    val exactEffect: String,
)

public sealed class ToolResult {
    public data class Ok(val summary: String, val itemCount: Int = 0) : ToolResult()
    public data class Failed(val code: String, val message: String) : ToolResult()
}

public data class CapabilityGrant(
    val id: String,
    val tool: ToolName,
    val chatIds: Set<String> = emptySet(),
    val personIds: Set<String> = emptySet(),
    val allChats: Boolean = false,
    val maxItems: Int = 10,
    val grantedAtMs: Long,
    val expiresAtMs: Long?,
    val revokedAtMs: Long? = null,
    val grantedVia: String,
)

public data class AuditEntry(
    val id: String,
    val atMs: Long,
    val tool: String,
    val risk: RiskClass?,
    val argsDigest: String,
    val redactedPreview: String,
    val capabilityId: String?,
    val decision: Decision,
    val denyReason: DenyReason? = null,
    val resultSummary: String? = null,
) {
    public enum class Decision { ALLOW, DENY, CONFIRM_GRANTED, CONFIRM_DENIED }
}

/** Append-only sink. Production implementation writes to `tool_audit` (DATA_MODEL §3.7). */
public interface AuditSink {
    public suspend fun record(entry: AuditEntry)
    public suspend fun recent(limit: Int): List<AuditEntry>
}

public class InMemoryAuditSink(private val clock: KarinClock) : AuditSink {
    private val entries = ArrayDeque<AuditEntry>()
    override suspend fun record(entry: AuditEntry) {
        entries.addFirst(entry)
        while (entries.size > 5_000) entries.removeLast()
    }

    override suspend fun recent(limit: Int): List<AuditEntry> = entries.take(limit)

    public fun newId(): String = Ulid.at(clock.nowMillis())
}
