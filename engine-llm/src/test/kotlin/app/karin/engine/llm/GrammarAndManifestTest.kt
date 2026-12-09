package app.karin.engine.llm

import app.karin.domain.port.ModelDescriptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GrammarAndManifestTest {

    private val grammar = SchemaToGbnf.forTools(
        listOf(
            SchemaToGbnf.Tool("SEARCH_MEMORY", listOf(
                SchemaToGbnf.ToolArg("query", SchemaToGbnf.ToolArg.Type.STRING),
                SchemaToGbnf.ToolArg("limit", SchemaToGbnf.ToolArg.Type.ENUM, listOf("5", "10")),
            )),
            SchemaToGbnf.Tool("CREATE_NOTE", listOf(
                SchemaToGbnf.ToolArg("text", SchemaToGbnf.ToolArg.Type.STRING),
            )),
        ),
    )

    @Test
    fun `grammar enumerates exactly the registered tools`() {
        assertTrue(grammar.contains("SEARCH_MEMORY"))
        assertTrue(grammar.contains("CREATE_NOTE"))
        assertFalse(grammar.contains("SEND_TELEGRAM_MESSAGE"))
    }

    @Test
    fun `grammar forbids unknown arguments`() {
        assertTrue(grammar.contains("query"))
        assertFalse(grammar.contains("callback_url"))
    }

    @Test
    fun `string rule excludes quotes and control characters`() {
        assertTrue(grammar.contains("char ::= [^"))
        assertTrue(grammar.contains("x00-\\x1F"))
    }

    @Test
    fun `empty tool list is a programming error`() {
        val failed = runCatching { SchemaToGbnf.forTools(emptyList()) }.isFailure
        assertTrue(failed)
    }

    // ── manifest ──────────────────────────────────────────────────────────────

    private val goodManifest = """
        {"version":1,"models":[{"id":"qwen3-4b","role":"CHAT","display_name":"Qwen3 4B","sha256":"${"a".repeat(64)}","size_bytes":2490000000,"params_b":4.0,"quant":"Q4_K_M","ctx_max":8192,"license_id":"Apache-2.0","min_ram_gb":11}]}
    """.trimIndent()

    @Test
    fun `verified manifest loads`() {
        val reg = ModelRegistry(goodManifest, { _, _ -> true }, "c2ln")
        val out = reg.load()
        assertTrue(out is ModelRegistry.LoadResult.Ok)
        assertEquals(1, (out as ModelRegistry.LoadResult.Ok).models.size)
        assertEquals(ModelDescriptor.Role.CHAT, out.models.first().role)
    }

    @Test
    fun `unsigned or tampered manifest is rejected`() {
        val bad = ModelRegistry(goodManifest, { _, _ -> false }, "c2ln")
        assertTrue(bad.load() is ModelRegistry.LoadResult.Rejected)

        val notBase64 = ModelRegistry(goodManifest, { _, _ -> true }, "!!!not-base64!!!")
        assertTrue(notBase64.load() is ModelRegistry.LoadResult.Rejected)
    }

    @Test
    fun `hardware fit refuses models above the device tier`() {
        val big = ModelDescriptor("big", ModelDescriptor.Role.CHAT, "Big", "b".repeat(64), 4_000_000_000, 4.0, "Q4", 8192, "x", 11)
        val small = big.copy(id = "small", paramsB = 3.0)
        assertTrue(HardwareFit.fits(big, totalRamGb = 12))
        assertTrue(HardwareFit.fits(small, totalRamGb = 8))
        assertFalse(HardwareFit.fits(big, totalRamGb = 6))
        assertEquals(4_096, HardwareFit.recommendedContext(big, 12))
    }
}
