package app.karin.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Karin v2 Dark Theme — calm obsidian surfaces centered on personal memory, not technical chrome.
 */
object KarinPalette {
    val Obsidian = Color(0xFF090B10)
    val Surface = Color(0xFF11151F)
    val SurfaceHigh = Color(0xFF181D2B)
    val Hairline = Color(0xFF232A3C)
    val Accent = Color(0xFF8AA8FF)
    val AccentSoft = Color(0xFF1E2947)
    val PromiseAmber = Color(0xFFF3B86B)
    val VerifiedMint = Color(0xFF56D4A0)
    val Rose = Color(0xFFF07B89)
    val TextPrimary = Color(0xFFF4F6FB)
    val TextSecondary = Color(0xFF9AA4BA)
    val TextMuted = Color(0xFF68738A)
}

private val KarinTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    labelMedium = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
)

@Composable
fun KarinTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = KarinPalette.Accent,
            onPrimary = KarinPalette.Obsidian,
            primaryContainer = KarinPalette.AccentSoft,
            onPrimaryContainer = KarinPalette.TextPrimary,
            secondary = KarinPalette.PromiseAmber,
            onSecondary = KarinPalette.Obsidian,
            tertiary = KarinPalette.VerifiedMint,
            onTertiary = KarinPalette.Obsidian,
            background = KarinPalette.Obsidian,
            onBackground = KarinPalette.TextPrimary,
            surface = KarinPalette.Surface,
            onSurface = KarinPalette.TextPrimary,
            surfaceVariant = KarinPalette.SurfaceHigh,
            onSurfaceVariant = KarinPalette.TextSecondary,
            outline = KarinPalette.Hairline,
            outlineVariant = KarinPalette.Hairline,
            error = KarinPalette.Rose,
            onError = KarinPalette.Obsidian,
            errorContainer = Color(0xFF361B22),
            onErrorContainer = KarinPalette.Rose,
            scrim = Color(0xD9090B10),
        ),
        typography = KarinTypography,
        content = content,
    )
}
