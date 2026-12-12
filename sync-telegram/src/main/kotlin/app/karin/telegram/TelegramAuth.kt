package app.karin.telegram

/**
 * The TDLib authorization handshake as a pure reducer (docs/TELEGRAM_INTEGRATION.md §3).
 *
 * Kept free of TDLib, coroutines and Android so the one thing that must never be wrong — "are we
 * logged in, and what does the user have to type next?" — is unit-tested. TDLib reports auth as a
 * stream of `updateAuthorizationState` objects; this turns that stream into a step the UI can render.
 */
public enum class AuthStep {
    NEED_PARAMETERS,
    NEED_PHONE,
    NEED_CODE,
    NEED_PASSWORD,
    NEED_REGISTRATION,
    READY,
    CLOSED,
    OTHER,
}

public data class AuthState(
    val step: AuthStep = AuthStep.NEED_PARAMETERS,
    val error: String? = null,
) {
    public val isLoggedIn: Boolean get() = step == AuthStep.READY

    /** What the UI should ask for right now, or null when there is nothing to type. */
    public val prompt: String?
        get() = when (step) {
            AuthStep.NEED_PHONE -> "phone number, international format (+98912…)"
            AuthStep.NEED_CODE -> "the login code Telegram sent you"
            AuthStep.NEED_PASSWORD -> "your two-step verification password"
            AuthStep.NEED_REGISTRATION -> "first name to register this account"
            else -> null
        }
}

public object TelegramAuth {

    public fun stepOf(authorizationState: String): AuthStep = when (authorizationState) {
        "authorizationStateWaitTdlibParameters" -> AuthStep.NEED_PARAMETERS
        "authorizationStateWaitPhoneNumber" -> AuthStep.NEED_PHONE
        "authorizationStateWaitCode" -> AuthStep.NEED_CODE
        "authorizationStateWaitPassword" -> AuthStep.NEED_PASSWORD
        "authorizationStateWaitRegistration" -> AuthStep.NEED_REGISTRATION
        "authorizationStateReady" -> AuthStep.READY
        "authorizationStateLoggingOut", "authorizationStateClosing", "authorizationStateClosed" -> AuthStep.CLOSED
        else -> AuthStep.OTHER
    }

    /**
     * Applies one update. An error does **not** move the step: TDLib keeps waiting for the same input
     * after a wrong code, and moving the UI backwards would make the user re-enter a phone number
     * that was already accepted.
     */
    public fun reduce(current: AuthState, authorizationState: String?, error: String? = null): AuthState {
        val step = authorizationState?.let { stepOf(it) } ?: current.step
        // Clear any previous error whenever TDLib advances to a new step (not only READY),
        // so a corrected phone number does not leave a stale error banner on the code screen.
        val clearedError = if (step != current.step || step == AuthStep.READY) null else current.error
        return AuthState(step = step, error = error ?: clearedError)
    }
}
