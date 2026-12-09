package app.karin.common

/**
 * Typed failures. Every layer returns these instead of throwing across boundaries so the UI can
 * map a failure to an actionable message (`SYSTEM_ARCHITECTURE.md` §11).
 */
public sealed class KarinError(
    public val code: String,
    public val message: String,
    public val cause: Throwable? = null,
) {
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

    public enum class UserAction { UNLOCK, GRANT_PERMISSION, FREE_STORAGE, SIGN_IN_TELEGRAM, DOWNLOAD_MODEL, FIX_CLOCK }

    override fun toString(): String = "${this::class.simpleName}($code): $message"
}
