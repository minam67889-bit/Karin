package app.karin.engine.llm

/**
 * Generates a GBNF grammar for tool-call output (docs/AI_RUNTIME.md §4).
 *
 * Why generate instead of prompting: with a 3B model, "please answer in JSON" fails several
 * percent of the time, and every failure is a broken user action. A grammar makes invalid output
 * *impossible* rather than unlikely.
 */
public object SchemaToGbnf {

    public data class ToolArg(val name: String, val type: Type, val enumValues: List<String> = emptyList()) {
        public enum class Type { STRING, ENUM }
    }

    public data class Tool(val name: String, val args: List<ToolArg>)

    private const val MAX_STRING_CHARS = 400

    /**
     * Envelope: `{"tool": "<name>", "args": {"<arg>": "<value>", ...}}`
     * Unknown tools and unknown argument names are not representable in the grammar.
     */
    public fun forTools(tools: List<Tool>): String {
        require(tools.isNotEmpty()) { "at least one tool is required" }
        val names = tools.map { it.name }
        val sb = StringBuilder()

        sb.appendLine("root ::= \"{\" ws \"\\\"tool\\\"\" ws \":\" ws tool-name ws \",\" ws \"\\\"args\\\"\" ws \":\" ws args ws \"}\"")
        sb.appendLine("tool-name ::= " + names.joinToString(" | ") { quote(it) })
        sb.appendLine("args ::= " + tools.joinToString(" | ") { t -> argsFor(t) })
        sb.appendLine("ws ::= [ \\t\\n]*")
        sb.appendLine("string ::= \"\\\"\" char$LIMIT \"\\\"\"")
        // Printable ASCII minus quote/backslash, plus a conservative Arabic/Persian block.
        sb.appendLine("char ::= [^\"\\\\\\x00-\\x1F]")
        return sb.toString().trimEnd()
    }

    private fun argsFor(tool: Tool): String {
        if (tool.args.isEmpty()) return "\"{\" ws \"}\""
        val parts = tool.args.map { arg ->
            val valueRule = when (arg.type) {
                ToolArg.Type.ENUM -> arg.enumValues.joinToString(" | ") { quote(it) }
                ToolArg.Type.STRING -> "string"
            }
            "ws " + quote(arg.name) + " ws \":\" ws " + valueRule
        }
        return "\"{\" ws " + parts.first() + parts.drop(1).joinToString("") { " ws \",\" " + it } + " ws \"}\""
    }

    /** JSON string literal for a fixed identifier (tool/arg names are compile-time constants). */
    private fun quote(s: String): String = "\"\\\"" + s.replace("\"", "") + "\\\"\""

    private const val LIMIT = "{1,$MAX_STRING_CHARS}"
}
