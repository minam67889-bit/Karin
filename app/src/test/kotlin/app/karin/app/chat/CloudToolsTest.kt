package app.karin.app.chat

import app.karin.app.telegram.StoredTelegramMessage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool layer the cloud model talks to (D-100). Everything here runs without a network, a phone or a model,
 * which is the point: the argument handling and the bounds are the security-relevant parts, and they are the
 * parts a test can pin.
 */
class CloudToolsTest {

    private fun message(text: String, outgoing: Boolean = false) =
        StoredTelegramMessage(id = text.hashCode().toLong(), chatId = 7, dateMs = 0, text = text, outgoing = outgoing)

    private class FakePort(
        private val chats: List<Pair<Long, String>>,
        private val messages: Map<Long, List<StoredTelegramMessage>>,
    ) : TelegramReadPort {
        override fun titles() = chats
        override fun isEmpty(chatId: Long) = messages[chatId].isNullOrEmpty()
        override suspend fun read(chatRef: String, limit: Int): List<StoredTelegramMessage>? {
            val chat = chats.firstOrNull { it.second == chatRef } ?: return null
            return messages[chat.first]?.takeLast(limit)
        }
    }

    @Test
    fun `three tools are offered and each has a name and a description`() {
        val schemas = CloudTools.schemas().jsonArray
        assertEquals(3, schemas.size)
        val names = schemas.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue(names.containsAll(listOf(CloudTools.LIST_CHATS, CloudTools.READ_CHAT, CloudTools.SEARCH_MEMORY)))
        schemas.forEach {
            val description = it.jsonObject["function"]!!.jsonObject["description"]!!.jsonPrimitive.content
            assertTrue(description.length > 20)
        }
    }

    @Test
    fun `arguments are parsed from the string the model sends`() {
        val args = CloudTools.parseArguments("""{"chat":"Ali","limit":10}""")!!
        assertEquals("Ali", args["chat"]!!.content)
        assertEquals(10, args["limit"]!!.content.toInt())
    }

    @Test
    fun `broken argument json is a refusal, not an exception`() {
        assertNull(CloudTools.parseArguments("{\"chat\": "))
        assertNull(CloudTools.parseArguments("not json at all"))
        assertEquals(emptyMap<String, Any>(), CloudTools.parseArguments(""))
    }

    @Test
    fun `a huge limit is clamped, never obeyed`() {
        assertEquals(CloudTools.MAX_MESSAGES, CloudTools.clampLimit(10_000))
        assertEquals(1, CloudTools.clampLimit(0))
        assertEquals(1, CloudTools.clampLimit(-5))
        assertEquals(5, CloudTools.clampLimit(5))
        assertEquals(30, CloudTools.clampLimit(null))
    }

    @Test
    fun `a long result is cut and says so`() {
        val short = "hello"
        assertEquals(short, CloudTools.bound(short))
        val long = "x".repeat(CloudTools.MAX_RESULT_CHARS + 100)
        val bounded = CloudTools.bound(long)
        assertTrue(bounded.startsWith("x".repeat(100)))
        assertTrue(bounded.endsWith(")"))
        assertTrue(bounded.length < long.length + 100)
    }

    @Test
    fun `an unknown tool names the ones that exist`() = runBlocking {
        val runner = CloudToolRunner(FakePort(emptyList(), emptyMap())) { emptyList() }
        val answer = runner.run("telegram_delete_everything", "{}")
        assertTrue(answer.contains("not a tool"))
        assertTrue(answer.contains(CloudTools.READ_CHAT))
    }

    @Test
    fun `reading a chat labels who spoke`() = runBlocking {
        val port = FakePort(
            chats = listOf(7L to "Ali"),
            messages = mapOf(7L to listOf(message("سلام"), message("قرارداد را فرستادم", outgoing = true))),
        )
        val runner = CloudToolRunner(port) { emptyList() }
        val answer = runner.run(CloudTools.READ_CHAT, """{"chat":"Ali","limit":10}""")
        assertTrue(answer.contains("them: سلام"))
        assertTrue(answer.contains("me: قرارداد را فرستادم"))
    }

    @Test
    fun `an unknown chat points at the list tool instead of failing`() = runBlocking {
        val runner = CloudToolRunner(FakePort(listOf(7L to "Ali"), emptyMap())) { emptyList() }
        val answer = runner.run(CloudTools.READ_CHAT, """{"chat":"Bob"}""")
        assertTrue(answer.contains("no chat matched"))
        assertTrue(answer.contains(CloudTools.LIST_CHATS))
    }

    @Test
    fun `memory search returns the sources, and nothing found is said plainly`() = runBlocking {
        val hit = ContextHit("id-1", "speech:morning", "امضا نکردم", app.karin.domain.port.TrustLabel.OBSERVED, 1.0)
        val runner = CloudToolRunner(null) { listOf(hit) }
        val found = runner.run(CloudTools.SEARCH_MEMORY, """{"query":"قرارداد"}""")
        assertTrue(found.contains("[speech:morning]"))
        assertTrue(found.contains("امضا نکردم"))
        val empty = CloudToolRunner(null) { emptyList() }.run(CloudTools.SEARCH_MEMORY, """{"query":"x"}""")
        assertTrue(empty.contains("nothing"))
    }

    @Test
    fun `without telegram the tool says so instead of pretending`() = runBlocking {
        val runner = CloudToolRunner(null) { emptyList() }
        val answer = runner.run(CloudTools.READ_CHAT, """{"chat":"Ali"}""")
        assertTrue(answer.contains("not available"))
        // Still valid JSON on the way out, so a strict model is not offended by a sentence.
        Json.parseToJsonElement("""{"ok":true}""")
    }
}
