package app.karin.app.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pinned-context shape (D-095): what "ask about this message" actually hands the model. Cheap to test,
 * expensive to get wrong — a context block without its neighbours is a riddle, and a block without a stable id
 * cannot be cited.
 */
class TelegramContextTest {

    private fun message(id: Long, text: String, outgoing: Boolean = false, chatId: Long = 42, at: Long = 0) =
        StoredTelegramMessage(id = id, chatId = chatId, dateMs = at, text = text, outgoing = outgoing)

    private val conversation = listOf(
        message(1, "سلام", at = 1_000),
        message(2, "قرارداد را فرستادم", outgoing = true, at = 2_000),
        message(3, "امضا نکردم", at = 3_000),
        message(4, "پس کی امضا می‌کنی؟", at = 4_000),
        message(5, "فردا", at = 5_000),
        message(6, "باشد", at = 6_000),
    )

    @Test
    fun `one message brings its neighbours`() {
        val hits = TelegramContext.around("کار", conversation, anchorId = 3, radius = 2)
        assertEquals(1, hits.size)
        val text = hits.first().text
        assertTrue(text.contains("قرارداد را فرستادم"))
        assertTrue(text.contains("امضا نکردم"))
        assertTrue(text.contains("پس کی امضا می‌کنی؟"))
    }

    @Test
    fun `the window is clamped at the start of the chat`() {
        val text = TelegramContext.around("کار", conversation, anchorId = 1, radius = 2).first().text
        assertTrue(text.contains("سلام"))
        assertTrue(!text.contains("فردا"))
    }

    @Test
    fun `speakers are labelled, outgoing first`() {
        val text = TelegramContext.around("کار", conversation, anchorId = 2, radius = 1).first().text
        val lines = text.trim().lines()
        assertEquals("me: قرارداد را فرستادم", lines[1])
        assertEquals("them: امضا نکردم", lines[2])
    }

    @Test
    fun `an unknown message produces nothing instead of a wrong window`() {
        assertTrue(TelegramContext.around("کار", conversation, anchorId = 999).isEmpty())
    }

    @Test
    fun `the id is stable and mentions the chat`() {
        val first = TelegramContext.around("کار", conversation, anchorId = 3).first().id
        val again = TelegramContext.around("کار", conversation, anchorId = 3).first().id
        assertEquals(first, again)
        // tg:<chat>:<first>-<last> — the whole window, so the same anchor cannot be cited as two things.
        assertTrue(first.startsWith("tg:42:"))
        assertTrue(first.endsWith("-5"))
    }

    @Test
    fun `recent keeps the newest lines, not the oldest`() {
        val text = TelegramContext.recent("کار", conversation, count = 2).first().text
        assertTrue(text.contains("فردا"))
        assertTrue(text.contains("باشد"))
        assertTrue(!text.contains("سلام"))
    }

    @Test
    fun `an empty chat yields no context at all`() {
        assertTrue(TelegramContext.recent("کار", emptyList()).isEmpty())
    }

    @Test
    fun `the label says telegram and the chat title`() {
        assertEquals("telegram:کار", TelegramContext.label("کار"))
    }
}
