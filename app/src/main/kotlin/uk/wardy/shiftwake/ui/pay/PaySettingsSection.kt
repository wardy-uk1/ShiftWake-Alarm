package uk.wardy.shiftwake.ui.pay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.core.pay.OvertimeMode

/**
 * Settings > Pay: hourly rate and overtime. Each field saves as you type once it is valid; an invalid
 * entry shows a message and leaves the saved value as it was. An empty rate means "not set".
 */
@Composable
fun PaySettingsSection(prefs: PayPrefs) {
    val initial = remember { prefs.load() }
    var rate by remember { mutableStateOf(initial.hourlyRatePence?.let(::penceToField).orEmpty()) }
    var mode by remember { mutableStateOf(initial.overtimeMode) }
    var multiplier by remember { mutableStateOf(initial.overtimeMultiplier.stripTrailingZeros().toPlainString().let { if ('.' in it) it else "$it.0" }) }
    var fixed by remember { mutableStateOf(initial.overtimeRatePence?.let(::penceToField).orEmpty()) }

    val rateOk = rate.isBlank() || parsePoundsToPence(rate) != null
    val multiplierOk = parseMultiplier(multiplier) != null
    val fixedOk = fixed.isBlank() || parsePoundsToPence(fixed) != null

    /** Saves whichever fields are valid; invalid ones keep their last saved value. */
    fun save(newMode: OvertimeMode = mode, newRate: String = rate, newMultiplier: String = multiplier, newFixed: String = fixed) {
        val saved = prefs.load()
        prefs.save(
            saved.copy(
                hourlyRatePence = if (newRate.isBlank()) null else parsePoundsToPence(newRate) ?: saved.hourlyRatePence,
                overtimeMode = newMode,
                overtimeMultiplier = parseMultiplier(newMultiplier) ?: saved.overtimeMultiplier,
                overtimeRatePence = if (newFixed.isBlank()) null else parsePoundsToPence(newFixed) ?: saved.overtimeRatePence,
            ),
        )
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Pay", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = rate,
            onValueChange = { rate = it; save(newRate = it) },
            singleLine = true,
            label = { Text("Hourly rate (£)") },
            isError = !rateOk,
            supportingText = { Text(if (rateOk) "Leave empty to hide pay" else "Enter an amount from 0 to 999.99") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Overtime pay", style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup()) {
            ModeRow("Multiplier", mode == OvertimeMode.MULTIPLIER) { mode = OvertimeMode.MULTIPLIER; save(newMode = mode) }
            if (mode == OvertimeMode.MULTIPLIER) {
                OutlinedTextField(
                    value = multiplier,
                    onValueChange = { multiplier = it; save(newMultiplier = it) },
                    singleLine = true,
                    label = { Text("Overtime multiplier (×)") },
                    isError = !multiplierOk,
                    supportingText = { Text(if (multiplierOk) "For example 1.5 for time and a half" else "Enter a number from 1.0 to 3.0") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ModeRow("Fixed £ per hour", mode == OvertimeMode.FIXED) { mode = OvertimeMode.FIXED; save(newMode = mode) }
            if (mode == OvertimeMode.FIXED) {
                OutlinedTextField(
                    value = fixed,
                    onValueChange = { fixed = it; save(newFixed = it) },
                    singleLine = true,
                    label = { Text("Overtime rate (£ per hour)") },
                    isError = !fixedOk,
                    supportingText = { Text(if (fixedOk) "Required for fixed overtime" else "Enter an amount from 0 to 999.99") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ModeRow("Same as normal", mode == OvertimeMode.SAME) { mode = OvertimeMode.SAME; save(newMode = mode) }
        }
        Text(
            "Estimates only — before tax and deductions.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp))
    }
}
