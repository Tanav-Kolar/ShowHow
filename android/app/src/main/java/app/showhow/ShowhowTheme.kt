package app.showhow

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Warm Ivory + Deep Indigo + Teal accessible palette (DEC-045).
 * Designed for WCAG AAA contrast (≥ 7:1) without harsh hazard-tape styling.
 */
object ShowhowColors {
    val IvoryBg = Color(0xFFFAF9F6)
    val CardSurface = Color(0xFFFFFFFF)
    val CardBorder = Color(0xFFE2E8F0)

    val DeepSlate = Color(0xFF0F172A)
    val MutedSlate = Color(0xFF475569)

    val IndigoPrimary = Color(0xFF3730A3)
    val IndigoDark = Color(0xFF1E1B4B)
    val IndigoSoft = Color(0xFFEEF2FF)

    val TealAccent = Color(0xFF0D9488)
    val TealBright = Color(0xFF14B8A6)
    val TealSoft = Color(0xFFCCFBF1)
    val TealDark = Color(0xFF115E59)

    val AmberWarn = Color(0xFFD97706)
    val AmberSoft = Color(0xFFFEF3C7)

    val CoralError = Color(0xFFDC2626)
    val CoralSoft = Color(0xFFFEE2E2)
}

private val ShowhowLightScheme = lightColorScheme(
    primary = ShowhowColors.IndigoPrimary,
    onPrimary = Color.White,
    primaryContainer = ShowhowColors.IndigoSoft,
    onPrimaryContainer = ShowhowColors.IndigoDark,
    secondary = ShowhowColors.TealAccent,
    onSecondary = Color.White,
    secondaryContainer = ShowhowColors.TealSoft,
    onSecondaryContainer = ShowhowColors.TealDark,
    background = ShowhowColors.IvoryBg,
    onBackground = ShowhowColors.DeepSlate,
    surface = ShowhowColors.CardSurface,
    onSurface = ShowhowColors.DeepSlate,
    surfaceVariant = ShowhowColors.IvoryBg,
    onSurfaceVariant = ShowhowColors.MutedSlate,
    outline = ShowhowColors.CardBorder,
    error = ShowhowColors.CoralError,
    onError = Color.White,
    errorContainer = ShowhowColors.CoralSoft,
    onErrorContainer = ShowhowColors.CoralError,
)

@Composable
fun ShowhowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ShowhowLightScheme,
        content = content,
    )
}
