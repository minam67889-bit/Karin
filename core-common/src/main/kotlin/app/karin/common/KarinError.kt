package app.karin.common

/**
 * Typed failures. Every layer returns these instead of throwing across boundaries so the UI can
 * map a failure to an actionable message (`SYSTEM_ARCHITECTURE.md` §11).
 *
 * It is an `Exception` so it can travel inside `Result.failure(...)` without being wrapped — a
 * wrapper would hide the `code` that retry and UI logic branch on.
 */
public sealed class KarinError(
    public val code: String,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /** Retry later, no user action required. */
    public class Transient(code: String, message: String, cause: Throwable? = null) :
        KarinError(code, message, cause)

    /** Will not succeed on retry; a bug or an unsupported condition. */
    public class Permanent(code: String, message: String, cause: Throwable? = null) :
        KarinError(code, message, cause)

    /** The user must do something (unlock, grant, free space, sign in). */
    public class NeedsUserAction(
        code: String,
        message: String,
        public val action: UserAction,
        cause: Throwable? = null,
    ) : KarinError(code, message, cause)

    public enum class UserAction {
        UNLOCK, GRANT_PERMISSION, FREE_STORAGE, SIGN_IN_TELEGRAM, DOWNLOAD_MODEL, FIX_CLOCK,
    }

    override fun toString(): String = "${this::class.simpleName}($code): $message"
}
