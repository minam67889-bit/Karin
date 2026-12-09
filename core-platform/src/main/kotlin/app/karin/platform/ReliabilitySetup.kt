package app.karin.platform

import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * Huawei/EMUI power management kills background work unless the user opts the app out. Pretending
 * otherwise produces "the app is broken" reviews, so the product states the requirement and
 * checks it (`SYSTEM_ARCHITECTURE.md` §10, KNOWN_LIMITATIONS L-09).
 */
class ReliabilitySetup(private val context: Context) {

    data class Status(
        val ignoringBatteryOptimizations: Boolean,
        val foregroundServiceAllowed: Boolean,
        val needsUserAction: Boolean,
        val guidance: List<String>,
    )

    fun check(): Status {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoring = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        val guidance = buildList {
            if (!ignoring) add("Allow Karin to run in the background (battery optimisation exemption).")
            add("Enable Auto-launch for Karin in Huawei settings (App launch → Manage manually).")
            add("Keep Karin's recording notification visible while a session is active.")
        }
        return Status(
            ignoringBatteryOptimizations = ignoring,
            foregroundServiceAllowed = true,
            needsUserAction = !ignoring,
            guidance = guidance,
        )
    }

    /** API-31-safe foreground-service type string for the recording service. */
    fun recordingServiceTypes(): String =
        if (Build.VERSION.SDK_INT >= 30) "microphone" else ""
}
