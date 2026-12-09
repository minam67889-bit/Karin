package app.karin.agent

/**
 * Compiled-in registry. Disabled-by-default tools are present but not executable until the user
 * grants a capability (`AGENT_SECURITY.md` §2/§3).
 */
public class ToolRegistry(
    specs: List<ToolSpec> = DEFAULT_SPECS,
    private val disabled: Set<ToolName> = setOf(ToolName.SEND_TELEGRAM_MESSAGE),
) {
    private val byName: Map<ToolName, ToolSpec> = specs.associateBy { it.name }

    public fun spec(name: String): ToolSpec? {
        val parsed = runCatching { ToolName.valueOf(name.trim().uppercase()) }.getOrNull() ?: return null
        if (parsed in disabled) return null
        return byName[parsed]
    }

    public fun all(): List<ToolSpec> = byName.values.filterNot { it.name in disabled }
    public fun isDisabled(name: ToolName): Boolean = name in disabled

    public companion object {
        public val DEFAULT_SPECS: List<ToolSpec> = listOf(
            ToolSpec(
                name = ToolName.SEARCH_MEMORY,
                risk = RiskClass.READ_ONLY,
                args = listOf(
                    ArgSpec("query", ArgType.TEXT, required = true, maxLength = 300),
                    ArgSpec("chat_ids", ArgType.ID_LIST, required = false),
                    ArgSpec("limit", ArgType.INT_RANGE, required = false, min = 1, max = 20),
                ),
                description = "Search the user's stored memory and messages. Read-only.",
                defaultGranted = true,
            ),
            ToolSpec(
                name = ToolName.GET_PERSON,
                risk = RiskClass.READ_ONLY,
                args = listOf(ArgSpec("person_ids", ArgType.ID_LIST, required = true, maxItems = 5)),
                description = "Read a person's profile, relationships and open commitments.",
                defaultGranted = true,
            ),
            ToolSpec(
                name = ToolName.GET_TIMELINE,
                risk = RiskClass.READ_ONLY,
                args = listOf(
                    ArgSpec("from_ms", ArgType.INSTANT_MS, required = true),
                    ArgSpec("to_ms", ArgType.INSTANT_MS, required = true),
                ),
                description = "Read timeline entries in a time window.",
                defaultGranted = true,
            ),
            ToolSpec(
                name = ToolName.CREATE_NOTE,
                risk = RiskClass.MUTATING,
                args = listOf(ArgSpec("text", ArgType.TEXT, required = true, maxLength = 1_000)),
                description = "Store a new note in the user's memory. Requires confirmation.",
                defaultGranted = false,
            ),
            ToolSpec(
                name = ToolName.MARK_COMMITMENT_DONE,
                risk = RiskClass.MUTATING,
                args = listOf(
                    ArgSpec("memory_ids", ArgType.ID_LIST, required = true, maxItems = 10),
                    ArgSpec("status", ArgType.ENUM, required = false, enumValues = setOf("DONE", "CANCELLED")),
                ),
                description = "Mark a promise or decision as done or cancelled.",
                defaultGranted = false,
            ),
            ToolSpec(
                name = ToolName.SEND_TELEGRAM_MESSAGE,
                risk = RiskClass.DESTRUCTIVE,
                args = listOf(
                    ArgSpec("chat_ids", ArgType.ID_LIST, required = true, maxItems = 1),
                    ArgSpec("text", ArgType.TEXT, required = true, maxLength = 4_096),
                ),
                description = "Send a Telegram message as the user. Disabled until granted per chat.",
                defaultGranted = false,
            ),
        )
    }
}
