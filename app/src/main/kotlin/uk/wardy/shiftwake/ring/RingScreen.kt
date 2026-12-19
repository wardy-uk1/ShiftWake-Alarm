package uk.wardy.shiftwake.ring

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import uk.wardy.shiftwake.ui.theme.ThemeMode
import uk.wardy.shiftwake.ui.windowWidthClass
import java.time.format.DateTimeFormatter
import java.util.Locale

object RingFormat {
    val time: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
}

const val RING_ROOT_TAG = "ringRoot"
private const val SHORT_SCREEN_DP = 400
private val MAX_BUTTON_WIDTH = 480.dp

/**
 * The ringing screen. Always dark (the Appearance setting does not apply). The time font follows the window
 * width (96/120/160sp, 72sp on a short landscape screen); Expanded landscape puts the time left and the
 * buttons right; anything that does not fit scrolls.
 */
@Composable
fun RingScreen(ui: RingUi, onDismiss: () -> Unit, onSnooze: () -> Unit) {
    ShiftWakeTheme(ThemeMode.DARK) {
        val config = LocalConfiguration.current
        val width = windowWidthClass()
        val fontScale = LocalDensity.current.fontScale
        val short = config.screenHeightDp <= SHORT_SCREEN_DP
        val baseSize = when {
            short -> 72
            width == WindowWidthSizeClass.Compact -> 96
            width == WindowWidthSizeClass.Medium -> 120
            else -> 160
        }
        val twoPane = width == WindowWidthSizeClass.Expanded && config.screenWidthDp > config.screenHeightDp
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .testTag(RING_ROOT_TAG)
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            val minHeight = maxHeight
            // The time stays on one line: shrink it until five digits fit the pane (about 0.62em each, scaled by font size).
            val paneWidth = if (twoPane) (maxWidth - 48.dp - 48.dp) / 2 else maxWidth - 48.dp
            val fit = paneWidth.value / 3.1f / fontScale
            val timeSize = minOf(baseSize.toFloat(), fit).sp
            if (twoPane) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = minHeight)
                        .padding(24.dp),
                    horizontalArrangement = Arrangement.spacedBy(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { TimeBlock(ui, timeSize) }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Buttons(ui, short, onDismiss, onSnooze) }
                }
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = minHeight)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    TimeBlock(ui, timeSize)
                    Spacer(Modifier.height(if (short) 16.dp else 48.dp))
                    Buttons(ui, short, onDismiss, onSnooze)
                }
            }
        }
    }
}

@Composable
private fun TimeBlock(ui: RingUi, timeSize: androidx.compose.ui.unit.TextUnit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(ui.label, color = MaterialTheme.colorScheme.primary, fontSize = 32.sp)
        Text(
            ui.start.format(RingFormat.time),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = timeSize,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun Buttons(ui: RingUi, short: Boolean, onDismiss: () -> Unit, onSnooze: () -> Unit) {
    Column(Modifier.widthIn(max = MAX_BUTTON_WIDTH).fillMaxWidth()) {
        Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = if (short) 56.dp else 96.dp)) {
            Text("Dismiss", fontSize = 28.sp)
        }
        if (ui.canSnooze) {
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = onSnooze, modifier = Modifier.fillMaxWidth().heightIn(min = if (short) 56.dp else 64.dp)) {
                Text("Snooze ${ui.snoozeMinutes} min", fontSize = 20.sp)
            }
        }
    }
}
