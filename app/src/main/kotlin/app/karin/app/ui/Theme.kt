package app.karin.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * The app's one palette (D-097).
 *
 * Until now every screen drew on Compose's default dark scheme — the Material purple — while the Telegram tab
 * carried its own blue. Two languages in one app read as two apps. This is the colour set the Telegram screen
 * was already using, promoted to the whole product: a deep ink page, slightly lighter panels, one accent for
 * anything the owner can act on, and a muted grey for explanation text that is allowed to be quiet.
 */
private val Ink = Color(0xFF0E1621)
private val Panel = Color(0xFF17212B)
private val PanelHigh = Color(0xFF1D2733)
private val Accent = Color(0xFF64B5EF)
private val Text = Color(0xFFEDF1F5)
private val Muted = Color(0xFF7D8E9E)
private val Line = Color(0xFF24303D)
private val Bad = Color(0xFFE17076)

@Composable
fun KarinTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Ink,
            primaryContainer = PanelHigh,
            onPrimaryContainer = Text,
            secondary = Accent,
            onSecondary = Ink,
            tertiary = Color(0xFF7BC862),
            onTertiary = Ink,
            background = Ink,
            onBackground = Text,
            surface = Panel,
            onSurface = Text,
            surfaceVariant = PanelHigh,
            onSurfaceVariant = Muted,
            outline = Line,
            outlineVariant = Line,
            error = Bad,
            onError = Ink,
            errorContainer = Color(0xFF3A1D22),
            onErrorContainer = Bad,
            scrim = Color(0xCC0E1621),
        ),
        content = content,
    )
}
