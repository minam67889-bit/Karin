package app.karin.telegram

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * TDLib's JSON request objects, built as data rather than by string concatenation — a phone number or
 * a password must never be able to break the JSON, and the library id/pin must never end up in a log.
 *
 * `@extra` is deliberately not set here: the caller attaches a correlation id so one response can be
 * matched to one request in a stream where several are in flight.
 */
public object TdRequests {

    public fun setTdlibParameters(
        apiId: Int,
        apiHash: String,
        databaseDirectory: String,
        filesDirectory: String,
        useTestDc: Boolean = false,
        systemLanguageCode: String = "fa",
        deviceModel: String = "Karin",
        systemVersion: String = "Android",
        applicationVersion: String = "0.1.0-m1",
    ): String = buildJsonObject {
        put("@type", "setTdlibParameters")
        put("use_test_dc", useTestDc)
        put("database_directory", databaseDirectory)
        put("files_directory", filesDirectory)
        // Deliberately off (audit patch rejected here): TDLib's own databases would keep message text and chat
        // metadata on disk outside our encrypted store, and this patch passed an empty encryption key — a
        // plaintext copy of exactly what D-053 promises is encrypted. Our store replaces them; the cold-start
        // CHAT_NOT_FOUND the audit reported is handled by loading the chat before reading history (D-095).
        put("use_file_database", false)
        put("use_chat_info_database", false)
        put("use_message_database", false)
        put("use_secret_chats", false)
        put("api_id", apiId)
        put("api_hash", apiHash)
        put("system_language_code", systemLanguageCode)
        put("device_model", deviceModel)
        put("system_version", systemVersion)
        put("application_version", applicationVersion)
    }.toString()

    public fun setPhoneNumber(phoneNumber: String): String = buildJsonObject {
        put("@type", "setAuthenticationPhoneNumber")
        put("phone_number", phoneNumber)
        put("settings", buildJsonObject {
            put("@type", "phoneNumberAuthenticationSettings")
            put("allow_flash_call", false)
            put("is_current_phone_number", true)
            put("allow_sms_retriever_api", false)
        })
    }.toString()

    public fun checkCode(code: String): String = buildJsonObject {
        put("@type", "checkAuthenticationCode")
        put("code", code)
    }.toString()

    public fun checkPassword(password: String): String = buildJsonObject {
        put("@type", "checkAuthenticationPassword")
        put("password", password)
    }.toString()

    public fun registerUser(firstName: String): String = buildJsonObject {
        put("@type", "registerUser")
        put("first_name", firstName)
        put("last_name", "")
    }.toString()

    /**
     * Asks TDLib to pull chats from the server into the local chat list. Must be called before
     * [getChats] on a fresh or resumed session; returns 404 once all chats are loaded.
     */
    public fun loadChats(limit: Int = 100): String = buildJsonObject {
        put("@type", "loadChats")
        put("chat_list", buildJsonObject { put("@type", "chatListMain") })
        put("limit", limit.coerceIn(1, 200))
    }.toString()

    /** Returns `{"@type":"chats","chat_ids":[...]}` — the main chat list, newest first. */
    public fun getChats(limit: Int = 100): String = buildJsonObject {
        put("@type", "getChats")
        put("chat_list", buildJsonObject { put("@type", "chatListMain") })
        put("limit", limit.coerceIn(1, 500))
    }.toString()

    /**
     * Asks TDLib to load one chat by id.
     *
     * `getChatHistory` answers 400 CHAT_NOT_FOUND for a chat this client has never *loaded*, even when the id
     * came from our own stored list — which is exactly what happened on the phone: 100 chats, 300 refusals in
     * the first 200 ms of a sync, zero messages (D-098). `getChat` loads it; the history request then succeeds.
     */
    public fun getChat(chatId: Long): String = buildJsonObject {
        put("@type", "getChat")
        put("chat_id", chatId)
    }.toString()

    public fun getChatHistory(chatId: Long, fromMessageId: Long = 0, limit: Int = 100, offset: Int = 0): String =
        buildJsonObject {
            put("@type", "getChatHistory")
            put("chat_id", chatId)
            put("from_message_id", fromMessageId)
            put("offset", offset)
            // TDLib hard-caps getChatHistory at 100 messages per call.
            put("limit", limit.coerceIn(1, 100))
            put("only_local", false)
        }.toString()

    public fun logOut(): String = buildJsonObject { put("@type", "logOut") }.toString()

    public fun close(): String = buildJsonObject { put("@type", "close") }.toString()
}
