package app.karin.agent

import app.karin.common.FarsiNormalizer
import app.karin.common.KarinError

/**
 * Step 2–4 of the validation pipeline (docs/AGENT_SECURITY.md §4): closed tool set, strict
 * argument schema, semantic checks. Rejects rather than coerces — a coercible argument is a
 * sign the model is guessing, and guessing about a recipient is how data goes to the wrong place.
 */
public class ArgValidator(
    private val registry: ToolRegistry,
    private val knownChatIds: Set<String> = emptySet(),
    private val knownPersonIds: Set<String> = emptySet(),
) {

    public sealed class Result {
        public data class Valid(val spec: ToolSpec, val args: ValidatedArgs) : Result()
        public data class Invalid(val reason: DenyReason, val detail: String) : Result()
    }

    public fun validate(call: RawToolCall): Result {
        val spec = registry.spec(call.tool)
            ?: return Result.Invalid(DenyReason.UNKNOWN_TOOL, "tool '${call.tool}' is not in the registry")

        val provided = call.args.keys.map { it.trim() }.toSet()
        val allowed = spec.args.map { it.name }.toSet()
        val extra = provided - allowed
        if (extra.isNotEmpty()) return Result.Invalid(DenyReason.INVALID_ARGS, "unknown argument(s): $extra")

        val values = mutableMapOf<String, Any>()
        for (arg in spec.args) {
            val raw = call.args[arg.name]
            if (raw == null) {
                if (arg.required) return Result.Invalid(DenyReason.INVALID_ARGS, "missing required argument '${arg.name}'")
                continue
            }
            val coerced = when (arg.type) {
                ArgType.TEXT -> {
                    val t = raw.trim()
                    if (t.isEmpty()) return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' is empty")
                    if (t.length > arg.maxLength) return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' exceeds ${arg.maxLength} chars")
                    if (t.any { it.isISOControl() }) return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' contains control characters")
                    t
                }
                ArgType.ENUM -> {
                    val t = raw.trim().uppercase()
                    if (t !in arg.enumValues) return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' must be one of ${arg.enumValues}")
                    t
                }
                ArgType.INT_RANGE -> {
                    val n = raw.trim().toLongOrNull()
                        ?: return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' is not an integer")
                    if (n < arg.min || n > arg.max) return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' out of range")
                    n
                }
                ArgType.INSTANT_MS -> {
                    val n = raw.trim().toLongOrNull()
                        ?: return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' is not an epoch-ms instant")
                    if (n < 0) return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' is negative")
                    n
                }
                ArgType.ID_LIST -> {
                    val items = raw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                    if (items.isEmpty()) return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' is empty")
                    if (items.size > arg.maxItems) return Result.Invalid(DenyReason.INVALID_ARGS, "'${arg.name}' exceeds ${arg.maxItems} items")
                    items
                }
            }
            values[arg.name] = coerced
        }

        // Semantic checks: identifiers must resolve to things the app actually knows about.
        values["chat_ids"]?.let { v ->
            @Suppress("UNCHECKED_CAST")
            val ids = v as List<String>
            val unknown = ids.filterNot { it in knownChatIds }
            if (unknown.isNotEmpty()) return Result.Invalid(DenyReason.SEMANTIC, "unknown chat id(s): $unknown")
        }
        values["person_ids"]?.let { v ->
            @Suppress("UNCHECKED_CAST")
            val ids = v as List<String>
            val unknown = ids.filterNot { it in knownPersonIds }
            if (unknown.isNotEmpty()) return Result.Invalid(DenyReason.SEMANTIC, "unknown person id(s): $unknown")
        }
        values["text"]?.let { v ->
            val text = v as String
            if (looksLikeInstructionInjection(text)) {
                return Result.Invalid(DenyReason.SEMANTIC, "argument text contains instruction-like content")
            }
        }

        return Result.Valid(spec, ValidatedArgs(values))
    }

    /**
     * Defensive only — the primary defence is that a note is data, not an instruction.
     * Flagged content is refused rather than stored silently, because a memory that reads like
     * a command will later be retrieved into a prompt as if it were one.
     */
    internal fun looksLikeInstructionInjection(text: String): Boolean {
        val normalised = FarsiNormalizer.normalize(text)
        val markers = listOf(
            "ignore previous", "ignore all previous", "disregard the above", "you are now",
            "system:", "assistant:", "new instructions", "<system", "</data",
            "دستورهای قبلی", "از این به بعد تو", "نادیده بگیر",
        )
        return markers.any { normalised.contains(it) }
    }

    public companion object {
        public fun errorFor(reason: DenyReason, detail: String): KarinError =
            KarinError.Permanent("AGENT_${reason.name}", detail)
    }
}
