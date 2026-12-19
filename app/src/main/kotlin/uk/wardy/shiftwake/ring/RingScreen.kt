package uk.wardy.shiftwake.ring

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.time.format.DateTimeFormatter
import java.util.Locale

object RingFormat {
    val time: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
}

@Composable
fun RingScreen(ui: RingUi, onDismiss: () -> Unit, onSnooze: () -> Unit) {
    ShiftWakeTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(ui.label, color = MaterialTheme.colorScheme.primary, fontSize = 32.sp)
            Text(
                ui.start.format(RingFormat.time),
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 120.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(48.dp))
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(96.dp)) {
                Text("Dismiss", fontSize = 28.sp)
            }
            if (ui.canSnooze) {
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = onSnooze, modifier = Modifier.fillMaxWidth().height(64.dp)) {
                    Text("Snooze ${ui.snoozeMinutes} min", fontSize = 20.sp)
                }
            }
        }
    }
}
