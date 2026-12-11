package app.karin.app.net

/**
 * The single place that decides whether Karin may touch the network (ADR-0013).
 *
 * The INTERNET permission is declared in the manifest because TDLib needs it, but **no component
 * in this build performs a network call**: there is no Telegram client, no downloader and no HTTP
 * stack linked yet. This object exists so that when TDLib lands (M5) the rule is enforced in one
 * place rather than assumed everywhere:
 *
 * 1. TDLib traffic only, to Telegram's own DC endpoints;
 * 2. model downloads only from the pinned manifest hosts, verified by sha256 before load;
 * 3. nothing else — no analytics, no crash reporting, no remote config, no font/CDN fetches.
 *
 * `scripts/check-invariants.sh` fails the build if the INTERNET permission appears without this
 * file, and `SECURITY_FINDINGS.md` SF-12 records the change from "no permission at all".
 */
object NetworkPolicy {

    enum class Purpose { TELEGRAM_SYNC, MODEL_DOWNLOAD, SPEECH_SERVER, NONE }

    /** Fail-closed: anything not explicitly listed is refused. */
    fun isAllowed(purpose: Purpose): Boolean = when (purpose) {
        Purpose.TELEGRAM_SYNC -> false   // enabled with TDLib in M5
        Purpose.MODEL_DOWNLOAD -> false  // enabled with the downloader in M2
        // The one egress that is on (D-092): recognition on the owner's own server. It is off unless the
        // owner typed the address and the token themselves, so there is no default destination and no
        // third party — the audio goes to a machine the owner controls.
        Purpose.SPEECH_SERVER -> true
        Purpose.NONE -> false
    }

    /**
     * Hosts the app may ever contact, kept here (not in a config file) so a change is a code
     * review, not a settings edit. Empty until the downloader and TDLib exist.
     */
    val allowedHosts: Set<String> = emptySet()
}
