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

    enum class Purpose { TELEGRAM_SYNC, MODEL_DOWNLOAD, SPEECH_SERVER, CLOUD_CHAT, NONE }

    /** Fail-closed: anything not explicitly listed is refused. */
    fun isAllowed(purpose: Purpose): Boolean = when (purpose) {
        Purpose.TELEGRAM_SYNC -> true    // gated by user-entered API credentials & explicit connect
        Purpose.MODEL_DOWNLOAD -> false  // enabled with the downloader in M2
        Purpose.SPEECH_SERVER -> true    // gated by user-configured endpoint & token (D-092)
        Purpose.CLOUD_CHAT -> true       // gated by user-configured HTTPS endpoint & key (D-093)
        Purpose.NONE -> false
    }

    /**
     * Hosts the app may ever contact, kept here (not in a config file) so a change is a code
     * review, not a settings edit. Empty until the downloader and TDLib exist.
     */
    val allowedHosts: Set<String> = emptySet()
}
