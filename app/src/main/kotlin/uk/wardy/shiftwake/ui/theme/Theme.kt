package uk.wardy.shiftwake.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Background = Color(0xFF000000)
val OffWhite = Color(0xFFEDEDED)
val Accent = Color(0xFFFFB300)

/** The "all good" dot on the alarm checks; readable on both the light and the dark background. */
val StatusOk = Color(0xFF43A047)

private val White = Color(0xFFFFFFFF)
private val NearBlack = Color(0xFF111111)
/** Light-theme amber; white text on it has a contrast of at least 4.5:1. */
val LightPrimary = Color(0xFF9E5F00)
private val DarkAmber = LightPrimary

private val DarkColors = darkColorScheme(
    primary = Accent,
    onPrimary = Background,
    primaryContainer = Color(0xFF4A3300),
    onPrimaryContainer = Color(0xFFFFE0A3),
    inversePrimary = DarkAmber,
    secondary = Accent,
    onSecondary = Background,
    secondaryContainer = Color(0xFF2A2A2A),
    onSecondaryContainer = OffWhite,
    tertiary = Accent,
    onTertiary = Background,
    tertiaryContainer = Color(0xFF2A2A2A),
    onTertiaryContainer = OffWhite,
    background = Background,
    onBackground = OffWhite,
    surface = Background,
    onSurface = OffWhite,
    surfaceVariant = Color(0xFF1C1C1C),
    onSurfaceVariant = Color(0xFFB8B8B8),
    surfaceTint = Accent,
    inverseSurface = OffWhite,
    inverseOnSurface = NearBlack,
    error = Color(0xFFFF8A80),
    onError = Background,
    errorContainer = Color(0xFF5C1A14),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8A8A8A),
    outlineVariant = Color(0xFF3A3A3A),
    scrim = Background,
    surfaceBright = Color(0xFF2E2E2E),
    surfaceDim = Background,
    surfaceContainerLowest = Background,
    surfaceContainerLow = Color(0xFF0F0F0F),
    surfaceContainer = Color(0xFF161616),
    surfaceContainerHigh = Color(0xFF1C1C1C),
    surfaceContainerHighest = Color(0xFF242424),
)

private val LightColors = lightColorScheme(
    primary = DarkAmber,
    onPrimary = White,
    primaryContainer = Color(0xFFFFDDB0),
    onPrimaryContainer = Color(0xFF2B1700),
    inversePrimary = Accent,
    secondary = DarkAmber,
    onSecondary = White,
    secondaryContainer = Color(0xFFEAEAEA),
    onSecondaryContainer = NearBlack,
    tertiary = DarkAmber,
    onTertiary = White,
    tertiaryContainer = Color(0xFFEFEFEF),
    onTertiaryContainer = NearBlack,
    background = White,
    onBackground = NearBlack,
    surface = White,
    onSurface = NearBlack,
    surfaceVariant = Color(0xFFF0F0F0),
    onSurfaceVariant = Color(0xFF4A4A4A),
    surfaceTint = DarkAmber,
    inverseSurface = Color(0xFF2E2E2E),
    inverseOnSurface = Color(0xFFF2F2F2),
    error = Color(0xFFB3261E),
    onError = White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFF767676),
    outlineVariant = Color(0xFFCFCFCF),
    scrim = Background,
    surfaceBright = White,
    surfaceDim = Color(0xFFE2E2E2),
    surfaceContainerLowest = White,
    surfaceContainerLow = Color(0xFFF7F7F7),
    surfaceContainer = Color(0xFFF2F2F2),
    surfaceContainerHigh = Color(0xFFECECEC),
    surfaceContainerHighest = Color(0xFFE6E6E6),
)

/** Whether [mode] is dark right now; [ThemeMode.SYSTEM] follows the phone. */
@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** Light, dark, or following the phone ([mode]). The ring screen always passes [ThemeMode.DARK]. */
@Composable
fun ShiftWakeTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isDark(mode)) DarkColors else LightColors, content = content)
}
