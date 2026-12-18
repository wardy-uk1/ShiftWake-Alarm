package uk.wardy.shiftwake.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Background = Color(0xFF000000)
val OffWhite = Color(0xFFEDEDED)
val Accent = Color(0xFFFFB300)

private val ShiftWakeColors = darkColorScheme(
    primary = Accent,
    onPrimary = Background,
    secondary = Accent,
    background = Background,
    onBackground = OffWhite,
    surface = Background,
    onSurface = OffWhite,
)

/** Dark only: there is deliberately no light theme. */
@Composable
fun ShiftWakeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ShiftWakeColors, content = content)
}
