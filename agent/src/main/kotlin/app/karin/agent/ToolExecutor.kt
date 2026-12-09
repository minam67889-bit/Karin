package app.karin.agent

import app.karin.common.Ulid
import java.security.MessageDigest

/**
 * The only component with authority (ADR-0010). The model proposes; this decides.
 *
 * Ordering here is the security property: validate → check registry-disabled state → capability →
 * rate limit → confirmation. Nothing reaches a tool implementation without passing all of them,
 * and every attempt produces exactly one audit row.
 */
public class ToolExecutor(
    private val registry: ToolRegistry,
    private val validator: ArgValidator,
    private val gate: CapabilityGate,
    private val audit: AuditSink,
    private val clockMs: () -> Long,
    private val tools: Map<ToolName, Tool>,
    private val agentEnabled: Boolean = true,
    private val confirmationProvider: ConfirmationProvider = ConfirmationProvider.AutoDeny,
    private val limits: Limits = Limits(),
) {

    public data class Limits(
        val proposalsPerTurn: Int = 3,
        val proposalsPer10Min: Int = 20,
        val consecutiveDenialsToTrip: Int = 3,
        val destructiveMinIntervalMs: Long = 30_000,
    )

    private data class Window(val startMs: Long, val count: Int)
    private var window: Window = Window(0, 0)
    private var consecutiveDenials = 0
    private var lastDestructiveAtMs: Long = 0
    private var circuitOpen = false

    public fun circuitIsOpen(): Boolean = circuitOpen

    public suspend fun propose(
        call: RawToolCall,
        grants: List<CapabilityGrant>,
        turnProposalIndex: Int,
    ): ProposalOutcome {
        val now = clockMs()
        val auditId = Ulid.at(now)
        val digest = sha256(canonical(call))

        suspend fun deny(
            reason: DenyReason,
            detail: String,
            decision: AuditEntry.Decision = AuditEntry.Decision.DENY,
        ): ProposalOutcome.Denied {
            consecutiveDenials++
            if (consecutiveDenials >= limits.consecutiveDenialsToTrip) circuitOpen = true
            return ProposalOutcome.Denied(reason, auditId).also {
                record(auditId, call, null, digest, detail, null, decision, reason, null, now)
            }
        }

        if (!agentEnabled) return deny(DenyReason.AGENT_DISABLED, "agent disabled by user")
        if (circuitOpen) return deny(DenyReason.CIRCUIT_OPEN, "too many consecutive denials")
        if (turnProposalIndex >= limits.proposalsPerTurn) return deny(DenyReason.RATE_LIMITED, "per-turn proposal limit")

        window = if (now - window.startMs > 600_000) Window(now, 1) else Window(window.startMs, window.count + 1)
        if (window.count > limits.proposalsPer10Min) return deny(DenyReason.RATE_LIMITED, "per-10-minute proposal limit")

        when (val validated = validator.validate(call)) {
            is ArgValidator.Result.Invalid -> {
                // Unknown tool and bad args are DENY with their own reason, not "no capability".
                return deny(validated.reason, validated.detail)
            }
            is ArgValidator.Result.Valid -> {
                val spec = validated.spec
                val requestedChats = if (validated.args.has("chat_ids")) validated.args.ids("chat_ids") else emptyList()

                when (val decision = gate.check(spec, validated.args, grants, requestedChats)) {
                    is CapabilityGate.Decision.Denied -> return deny(decision.reason, decision.detail)
                    is CapabilityGate.Decision.NeedsGrant ->
                        // Counts toward the circuit breaker: repeated attempts without a grant are
                        // the same "model keeps pushing" signal as any other denial.
                        return deny(DenyReason.NO_CAPABILITY, decision.detail)
                    CapabilityGate.Decision.Allowed -> Unit
                }

                if (spec.risk == RiskClass.DESTRUCTIVE && now - lastDestructiveAtMs < limits.destructiveMinIntervalMs) {
                    return deny(DenyReason.RATE_LIMITED, "destructive actions are rate limited")
                }

                val preview = previewFor(spec, validated.args)
                val needsConfirmation = spec.risk != RiskClass.READ_ONLY
                val confirmed = if (needsConfirmation) confirmationProvider.confirm(preview) else true

                if (!confirmed) {
                    record(auditId, call, spec, digest, preview.headline, null, AuditEntry.Decision.CONFIRM_DENIED, DenyReason.NO_CAPABILITY, null, now)
                    return ProposalOutcome.Denied(DenyReason.NO_CAPABILITY, auditId)
                }

                val tool = tools[spec.name] ?: return deny(DenyReason.UNKNOWN_TOOL, "no implementation registered")
                val result = runCatching { tool.execute(validated.args) }
                    .getOrElse { ToolResult.Failed("TOOL_EXCEPTION", it.message ?: "tool threw") }

                consecutiveDenials = 0
                if (spec.risk == RiskClass.DESTRUCTIVE) lastDestructiveAtMs = now
                record(
                    auditId, call, spec, digest, preview.headline, null,
                    if (needsConfirmation) AuditEntry.Decision.CONFIRM_GRANTED else AuditEntry.Decision.ALLOW,
                    null, (result as? ToolResult.Ok)?.summary, now,
                )
                return ProposalOutcome.Executed(result, auditId)
            }
        }
    }

    private suspend fun record(
        auditId: String, call: RawToolCall, spec: ToolSpec?, digest: String, preview: String,
        capabilityId: String?, decision: AuditEntry.Decision, denyReason: DenyReason?, result: String?, now: Long,
    ) {
        audit.record(
            AuditEntry(
                id = auditId, atMs = now, tool = call.tool, risk = spec?.risk,
                argsDigest = digest, redactedPreview = preview.take(160),
                capabilityId = capabilityId, decision = decision,
                denyReason = denyReason, resultSummary = result,
            ),
        )
    }

    private fun previewFor(spec: ToolSpec, args: ValidatedArgs): ConfirmationPreview = when (spec.name) {
        ToolName.SEND_TELEGRAM_MESSAGE -> ConfirmationPreview(
            tool = spec.name, risk = spec.risk,
            headline = "Send a Telegram message as you",
            detailLines = listOf(
                "Recipient: ${args.ids("chat_ids").joinToString()}",
                "Text: ${args.text("text").take(500)}",
            ),
            exactEffect = "The message is delivered immediately and cannot be unsent.",
        )
        ToolName.CREATE_NOTE -> ConfirmationPreview(
            tool = spec.name, risk = spec.risk,
            headline = "Add a note to your memory",
            detailLines = listOf("Text: ${args.text("text").take(500)}"),
            exactEffect = "Creates one memory item marked as user-asserted.",
        )
        else -> ConfirmationPreview(
            tool = spec.name, risk = spec.risk,
            headline = "Run ${spec.name}",
            detailLines = args.keys().sorted(),
            exactEffect = "Changes local data.",
        )
    }

    private fun canonical(call: RawToolCall): String =
        call.tool + "|" + call.args.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

public interface Tool {
    public suspend fun execute(args: ValidatedArgs): ToolResult
}

public fun interface ConfirmationProvider {
    public fun confirm(preview: ConfirmationPreview): Boolean

    public companion object {
        /** Default is refusal: a missing UI must never mean "yes". */
        public val AutoDeny: ConfirmationProvider = ConfirmationProvider { false }
    }
}
