package app.karin.agent

/**
 * Step 5 of the pipeline. Deny by default; a grant is a record, not a suggestion: the scope it
 * carries is applied structurally to the tool's own query, and it must not be expired or revoked.
 */
public class CapabilityGate(private val clockMs: () -> Long) {

    public sealed class Decision {
        public data object Allowed : Decision()
        public data class Denied(val reason: DenyReason, val detail: String) : Decision()
        public data class NeedsGrant(val detail: String) : Decision()
    }

    public fun check(spec: ToolSpec, args: ValidatedArgs, grants: List<CapabilityGrant>, requestedChatIds: List<String>): Decision {
        val now = clockMs()
        val candidates = grants.filter {
            it.tool == spec.name && it.revokedAtMs == null && (it.expiresAtMs == null || it.expiresAtMs > now)
        }
        if (candidates.isEmpty()) {
            val expiredOnly = grants.any { it.tool == spec.name && it.revokedAtMs == null && it.expiresAtMs != null && it.expiresAtMs <= now }
            return if (expiredOnly) {
                Decision.NeedsGrant("grant for ${spec.name} has expired")
            } else {
                Decision.NeedsGrant("no active grant for ${spec.name}")
            }
        }

        for (chatId in requestedChatIds) {
            val scoped = candidates.any { it.allChats || chatId in it.chatIds }
            if (!scoped) return Decision.Denied(DenyReason.SCOPE_VIOLATION, "chat $chatId is outside every grant for ${spec.name}")
        }

        args.let {
            val requestedLimit = if (it.has("limit")) it.int("limit").toInt() else 10
            val maxAllowed = candidates.maxOf { it.maxItems }
            if (requestedLimit > maxAllowed) return Decision.Denied(DenyReason.SCOPE_VIOLATION, "limit exceeds granted max ($maxAllowed)")
        }

        return Decision.Allowed
    }

    /** Effective scope for a read tool: the intersection of the grant with the request. */
    public fun effectiveChatIds(grants: List<CapabilityGrant>, tool: ToolName, requested: List<String>): Set<String> {
        val active = grants.filter {
            it.tool == tool && it.revokedAtMs == null && (it.expiresAtMs == null || it.expiresAtMs > clockMs())
        }
        if (active.any { it.allChats }) return requested.toSet()
        val allowed = active.flatMap { it.chatIds }.toSet()
        return if (requested.isEmpty()) allowed else requested.filter { it in allowed }.toSet()
    }
}
