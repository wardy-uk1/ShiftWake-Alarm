package uk.wardy.shiftwake.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The state of the "Check for updates" button. [FOUND] makes the caller open the Update screen. */
enum class CheckStatus { IDLE, CHECKING, UP_TO_DATE, FAILED, FOUND }

/** The Updates section of Settings. [lastChecked] is already formatted, or null if never. */
@Composable
fun UpdateSettingsSection(
    version: String,
    lastChecked: String?,
    autoCheck: Boolean,
    status: CheckStatus,
    onCheck: () -> Unit,
    onAutoChange: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Updates", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text("Version $version", style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onCheck, enabled = status != CheckStatus.CHECKING, modifier = Modifier.fillMaxWidth()) {
            Text("Check for updates")
        }
        when (status) {
            CheckStatus.CHECKING -> Text("Checking…", style = MaterialTheme.typography.bodyMedium)
            CheckStatus.UP_TO_DATE -> Text("You're up to date", style = MaterialTheme.typography.bodyMedium)
            CheckStatus.FAILED -> Text(
                "Couldn't check — try again later",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            else -> Unit
        }
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = autoCheck, role = Role.Switch, onValueChange = onAutoChange)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Check automatically once a day", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Switch(checked = autoCheck, onCheckedChange = null)
        }
        Text("Last checked: ${lastChecked ?: "never"}", style = MaterialTheme.typography.bodyMedium)
        Text(
            "ShiftWake only goes online to check GitHub for updates. Nothing about you or your rota is sent.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
