package app.karin.app.chat

import app.karin.app.telegram.StoredTelegramMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool layer the cloud model talks to (D-100, D-101). No network, no phone, no model: the argument
 * handling, the bounds, the cursor and the helper are the parts a test can pin, and they are the parts that
 * decide whether a model with six tools gets confused.
 */
class CloudToolsTest {

    private var nextId = 1L

    private fun message(text: String, outgoing: Boolean = false, sender: Long? = null, chatId: Long = 7) =
        StoredTelegramMessage(
            id = nextId++, chatId = chatId, senderId = sender, dateMs = 1_700_000_000_000 + nextId,
            text = text, outgoing = outgoing,
        )

    private class FakePort(
        private val chatList: List<TelegramReadPort.ToolChat>,
        private val messages: Map<Long, List<StoredTelegramMessage>>,
    ) : TelegramReadPort {
        override fun chats() = chatList
        override fun stored(chatId: Long) = messages[chatId]?.size ?: 0
        override suspend fun page(
            chatId: Long,
            limit: Int,
            beforeId: Long?,
            fromSelf: Boolean?,
            fromSender: Long?,
            download: Boolean,
        ): List<StoredTelegramMessage> {
            var list = (messages[chatId] ?: emptyList()).sortedBy { it.dateMs }
            if (beforeId != null) list = list.filter { it.id < beforeId }
            if (fromSelf == true) list = list.filter { it.outgoing }
            if (fromSender != null) list = list.filter { it.senderId == fromSender }
            return list.takeLast(limit)
        }

        override fun search(query: String, chatId: Long?, limit: Int) =
            messages.entries.filter { chatId == null || it.key == chatId }
                .flatMap { (id, list) -> list.filter { it.text.contains(query, true) }.map { chatList.first { c -> c.id == id } to it } }
                .sortedByDescending { it.second.dateMs }
                .take(limit)
    }

    private val ali = TelegramReadPort.ToolChat(7, "Ali", "private")
    private val work = TelegramReadPort.ToolChat(9, "Project XHTTP", "supergroup")

    private fun runner(
        chats: List<TelegramReadPort.ToolChat> = listOf(ali, work),
        messages: Map<Long, List<StoredTelegramMessage>> = emptyMap(),
    ) = CloudToolRunner(FakePort(chats, messages)) { emptyList() }

    @Test
    fun `every tool is in the catalogue and every schema has a name and a description`() {
        val schemas = CloudTools.schemas()
        assertEquals(6, schemas.size)
        val names = schemas.map { (it as kotlinx.serialization.json.JsonObject)["function"]!!.let { f -> (f as kotlinx.serialization.json.JsonObject)["name"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content } } }
        assertTrue(names.containsAll(listOf(
            CloudTools.HELP, CloudTools.LIST_CHATS, CloudTools.USER_INFO,
            CloudTools.READ_CHAT, CloudTools.SEARCH_MESSAGES, CloudTools.SEARCH_MEMORY,
        )))
    }

    @Test
    fun `the help text is generated from the same list, so it cannot drift`() = runBlocking {
        val help = runner().run(CloudTools.HELP, null)
        listOf(
            CloudTools.LIST_CHATS, CloudTools.USER_INFO, CloudTools.READ_CHAT,
            CloudTools.SEARCH_MESSAGES, CloudTools.SEARCH_MEMORY,
        ).forEach { assertTrue("missing $it in help", help.contains(it)) }
        assertTrue(help.contains("example"))
    }

    @Test
    fun `help for one tool describes only that tool`() = runBlocking {
        val help = runner().run(CloudTools.HELP, """{"tool":"telegram_read_chat"}""")
        assertTrue(help.contains(CloudTools.READ_CHAT))
        assertTrue(!help.contains(CloudTools.SEARCH_MEMORY))
    }

    @Test
    fun `help for a name that does not exist says so and lists the real ones`() = runBlocking {
        val help = runner().run(CloudTools.HELP, """{"tool":"telegram_forget_everything"}""")
        assertTrue(help.contains("no tool named"))
        assertTrue(help.contains(CloudTools.READ_CHAT))
    }

    @Test
    fun `arguments are parsed from the string the model sends`() {
        val args = CloudTools.parseArguments("""{"chat":"Ali","limit":10}""")!!
        assertEquals("Ali", args["chat"]!!.content)
        assertEquals(10, args["limit"]!!.content.toInt())
        assertNull(CloudTools.parseArguments("{\"chat\": "))
        assertEquals(emptyMap<String, Any>(), CloudTools.parseArguments(""))
    }

    @Test
    fun `a huge limit is clamped, never obeyed`() {
        assertEquals(CloudTools.MAX_MESSAGES, CloudTools.clampLimit(10_000))
        assertEquals(1, CloudTools.clampLimit(0))
        assertEquals(5, CloudTools.clampLimit(5))
        assertEquals(30, CloudTools.clampLimit(null))
        assertEquals(CloudTools.MAX_CHATS_LISTED, CloudTools.clampLimit(1_000, fallback = 30, max = CloudTools.MAX_CHATS_LISTED))
    }

    @Test
    fun `an unknown tool answers with the help text instead of a dead end`() = runBlocking {
        val answer = runner().run("telegram_delete_everything", "{}")
        assertTrue(answer.contains("not a tool"))
        assertTrue(answer.contains(CloudTools.READ_CHAT))
    }

    @Test
    fun `reading a chat labels who spoke and carries ids for paging`() = runBlocking {
        val port = runner(
            messages = mapOf(7L to listOf(message("سلام"), message("قرارداد را فرستادم", outgoing = true))),
        )
        val answer = port.run(CloudTools.READ_CHAT, """{"chat":"Ali","limit":10}""")
        assertTrue(answer.contains("them: سلام"))
        assertTrue(answer.contains("me: قرارداد را فرستادم"))
        assertTrue(answer.contains("[id "))
    }

    @Test
    fun `from me keeps only the owner's own lines`() = runBlocking {
        val runner = runner(
            messages = mapOf(7L to listOf(message("سلام"), message("من هستم", outgoing = true), message("باشه"))),
        )
        val answer = runner.run(CloudTools.READ_CHAT, """{"chat":"Ali","from":"me"}""")
        assertTrue(answer.contains("me: من هستم"))
        assertTrue(!answer.contains("them: سلام"))
        assertTrue(answer.contains("only the owner's"))
    }

    @Test
    fun `a long chat is cut from the old end and hands back a cursor`() = runBlocking {
        val many = (1..40).map { message("پیام شماره $it ".repeat(20)) }
        val runner = runner(messages = mapOf(7L to many))
        val answer = runner.run(CloudTools.READ_CHAT, """{"chat":"Ali","limit":40}""")
        assertTrue(answer.length <= CloudTools.MAX_RESULT_CHARS + 400)
        assertTrue(answer.contains("before="))
        // The newest line survives; the oldest is the one that went.
        assertTrue(answer.contains("پیام شماره 40"))
    }

    @Test
    fun `paging with before returns older messages`() = runBlocking {
        val many = (1..10).map { message("line $it") }
        val runner = runner(messages = mapOf(7L to many))
        val firstPage = runner.run(CloudTools.READ_CHAT, """{"chat":"Ali","limit":3}""")
        val oldestShown = Regex("""\[id (\d+)]""").findAll(firstPage).last().groupValues[1]
        val older = runner.run(CloudTools.READ_CHAT, """{"chat":"Ali","limit":3,"before":$oldestShown}""")
        assertTrue(older.contains("line 7"))
        assertTrue(!older.contains("line 10"))
    }

    @Test
    fun `user info describes who writes in a group`() = runBlocking {
        val group = listOf(
            message("سلام", sender = 111, chatId = 9),
            message("درود", sender = 222, chatId = 9),
            message("خوبم", sender = 111, chatId = 9),
        )
        val runner = runner(messages = mapOf(9L to group))
        val info = runner.run(CloudTools.USER_INFO, """{"chat":"Project XHTTP"}""")
        assertTrue(info.contains("Project XHTTP"))
        assertTrue(info.contains("111 × 2"))
        assertTrue(info.contains("from:<sender id>"))
    }

    @Test
    fun `message search finds a line in a named chat`() = runBlocking {
        val runner = runner(messages = mapOf(7L to listOf(message("قرارداد امضا شد"))))
        val found = runner.run(CloudTools.SEARCH_MESSAGES, """{"query":"قرارداد","chat":"Ali"}""")
        assertTrue(found.contains("[Ali]"))
        assertTrue(found.contains("قرارداد امضا شد"))
        val nothing = runner.run(CloudTools.SEARCH_MESSAGES, """{"query":"ناموجود"}""")
        assertTrue(nothing.contains("no stored message"))
    }

    @Test
    fun `an unknown chat points at the list tool instead of failing`() = runBlocking {
        val answer = runner().run(CloudTools.READ_CHAT, """{"chat":"Bob"}""")
        assertTrue(answer.contains("no chat matched"))
        assertTrue(answer.contains(CloudTools.LIST_CHATS))
    }

    @Test
    fun `memory search returns sources, and nothing found is said plainly`() = runBlocking {
        val hit = ContextHit("id-1", "speech:morning", "امضا نکردم", app.karin.domain.port.TrustLabel.OBSERVED, 1.0)
        val found = CloudToolRunner(null) { listOf(hit) }.run(CloudTools.SEARCH_MEMORY, """{"query":"قرارداد"}""")
        assertTrue(found.contains("[speech:morning]"))
        val empty = CloudToolRunner(null) { emptyList() }.run(CloudTools.SEARCH_MEMORY, """{"query":"x"}""")
        assertTrue(empty.contains("nothing"))
    }

    @Test
    fun `without telegram the tool says so instead of pretending`() = runBlocking {
        val answer = CloudToolRunner(null) { emptyList() }.run(CloudTools.READ_CHAT, """{"chat":"Ali"}""")
        assertTrue(answer.contains("not available"))
    }
}
