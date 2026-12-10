package app.karin.telegram

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TelegramProtocolTest {

    private fun field(request: String, name: String): String =
        Json.parseToJsonElement(request).jsonObject[name]!!.jsonPrimitive.content

    @Test
    fun `every authorization state maps to a step the ui can ask about`() {
        assertEquals(AuthStep.NEED_PARAMETERS, TelegramAuth.stepOf("authorizationStateWaitTdlibParameters"))
        assertEquals(AuthStep.NEED_PHONE, TelegramAuth.stepOf("authorizationStateWaitPhoneNumber"))
        assertEquals(AuthStep.NEED_CODE, TelegramAuth.stepOf("authorizationStateWaitCode"))
        assertEquals(AuthStep.NEED_PASSWORD, TelegramAuth.stepOf("authorizationStateWaitPassword"))
        assertEquals(AuthStep.READY, TelegramAuth.stepOf("authorizationStateReady"))
        assertEquals(AuthStep.CLOSED, TelegramAuth.stepOf("authorizationStateClosed"))
        assertTrue(AuthState(step = AuthStep.NEED_CODE).prompt!!.contains("code"))
    }

    @Test
    fun `a wrong code does not throw the user back to the phone step`() {
        val waiting = TelegramAuth.reduce(AuthState(), "authorizationStateWaitCode")
        val afterError = TelegramAuth.reduce(waiting, null, error = "PHONE_CODE_INVALID")
        assertEquals(AuthStep.NEED_CODE, afterError.step)
        assertEquals("PHONE_CODE_INVALID", afterError.error)

        val ready = TelegramAuth.reduce(afterError, "authorizationStateReady")
        assertEquals(AuthStep.READY, ready.step)
        assertNull(ready.error, "a successful login clears the previous error")
        assertTrue(ready.isLoggedIn)
    }

    @Test
    fun `tdlib parameters carry the api credentials and the storage paths`() {
        val request = TdRequests.setTdlibParameters(2802662, "hash-value", "/data/db", "/data/files")
        assertEquals("setTdlibParameters", field(request, "@type"))
        assertEquals("2802662", field(request, "api_id"))
        assertEquals("/data/db", field(request, "database_directory"))
        assertEquals("false", field(request, "use_message_database"))
    }

    @Test
    fun `a phone number with symbols cannot break the json`() {
        val request = TdRequests.setPhoneNumber("+98\"912\\")
        assertEquals("+98\"912\\", field(request, "phone_number"))
    }

    @Test
    fun `history requests page backwards from a message id`() {
        val request = TdRequests.getChatHistory(chatId = 42, fromMessageId = 900, limit = 50)
        assertEquals("42", field(request, "chat_id"))
        assertEquals("900", field(request, "from_message_id"))
        assertEquals("50", field(request, "limit"))
    }

    @Test
    fun `a text message update becomes one message with a millisecond timestamp`() {
        val update = """
            {"@type":"updateNewMessage","message":{"id":55,"chat_id":42,"date":1700000000,
            "sender_id":{"@type":"messageSenderUser","user_id":7},
            "content":{"@type":"messageText","text":{"@type":"formattedText","text":"قرارداد NDA را فرستادم"}}}}
        """.trimIndent()
        val message = TelegramMapping.fromUpdate(update)
        assertEquals(55, message?.id)
        assertEquals(42, message?.chatId)
        assertEquals(7, message?.senderId)
        assertEquals(1_700_000_000_000, message?.dateMs)
        assertEquals("قرارداد NDA را فرستادم", message?.text)
    }

    @Test
    fun `a sticker is not memory`() {
        val update = """
            {"@type":"updateNewMessage","message":{"id":56,"chat_id":42,"date":1700000001,
            "content":{"@type":"messageSticker"}}}
        """.trimIndent()
        assertNull(TelegramMapping.fromUpdate(update))
    }

    @Test
    fun `a photo caption is kept when it has text`() {
        val update = """
            {"@type":"updateNewMessage","message":{"id":57,"chat_id":42,"date":1700000002,
            "content":{"@type":"messagePhoto","caption":{"text":"this is the flat"}}}}
        """.trimIndent()
        assertEquals("this is the flat", TelegramMapping.fromUpdate(update)?.text)
    }

    @Test
    fun `a history page maps every message it can and skips the rest`() {
        val page = """
            {"@type":"messages","total_count":3,"messages":[
              {"id":3,"chat_id":9,"date":1700000003,"content":{"@type":"messageText","text":{"text":"c"}}},
              {"id":2,"chat_id":9,"date":1700000002,"content":{"@type":"messageCall"}},
              {"id":1,"chat_id":9,"date":1700000001,"content":{"@type":"messageText","text":{"text":"a"}}}]}
        """.trimIndent()
        val messages = TelegramMapping.fromHistoryPage(page)
        assertEquals(listOf(3L, 1L), messages.map { it.id })
        assertEquals(listOf("c", "a"), messages.map { it.text })
    }

    @Test
    fun `chat types map to the kinds the sync planner understands`() {
        val chat = TelegramMapping.chatFrom(
            """{"id":9,"title":"Work","type":{"@type":"chatTypeSupergroup","supergroup_id":5}}""",
        )
        assertEquals(ChatKind.SUPERGROUP, chat?.kind)
        assertEquals("Work", chat?.title)
        assertEquals(ChatKind.PRIVATE, TelegramMapping.chatKindOf("chatTypePrivate"))
    }
}
