package uk.wardy.shiftwake.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.ui.ScreenScaffold

/** What's new in the latest release, with Download & install / Not now. Stateless: the view model feeds [state]. */
@Composable
fun UpdateScreen(
    state: UpdateUiState,
    onInstall: () -> Unit,
    onNotNow: () -> Unit,
    onOpenInstallSettings: () -> Unit,
    onBack: () -> Unit,
) {
    ScreenScaffold(title = "Update", onBack = onBack) {
        Text("Version ${state.current}", style = MaterialTheme.typography.titleMedium)
        val release = state.release
        when {
            state.loading -> Text("Checking…", style = MaterialTheme.typography.bodyLarge)
            release == null -> Text(state.message ?: "You're up to date", style = MaterialTheme.typography.bodyLarge)
            else -> {
                Text("Latest: ${release.version}", style = MaterialTheme.typography.titleMedium)
                Text("What's new", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(
                    release.notes.ifBlank { "No release notes." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.progress?.let { p ->
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    Text("Downloading… ${(p * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                }
                if (state.needsInstallPermission) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Android needs your OK before ShiftWake can install its own updates. " +
                                "Allow it for ShiftWake in settings, then come back.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedButton(onClick = onOpenInstallSettings, modifier = Modifier.fillMaxWidth()) { Text("Open settings") }
                    }
                }
                state.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                Button(onClick = onInstall, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Download & install") }
                OutlinedButton(onClick = onNotNow, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Not now") }
            }
        }
        if (release == null && !state.loading) {
            Text(
                "ShiftWake only goes online to check GitHub for updates. Nothing about you or your rota is sent.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
