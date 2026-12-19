package uk.wardy.shiftwake.ui.onboarding

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.core.model.ResolvedDay
import uk.wardy.shiftwake.ui.ScreenScaffold
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DayFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

/**
 * Builds the repeating pattern: tap a type to add a day, long-press a day to remove it.
 * [actionLabel] is "Next" in first-run and "Save" from Settings; [onAction] runs when the pattern is valid.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun CycleBuilderScreen(
    vm: OnboardingViewModel,
    onBack: (() -> Unit)?,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val types by vm.types.collectAsState()
    val pattern by vm.pattern.collectAsState()
    val anchor by vm.anchor.collectAsState()
    val error by vm.error.collectAsState()
    val day = vm.dayOfCycle(pattern, anchor)
    val byId = types.associateBy { it.id }

    ScreenScaffold(title = "Your cycle", onBack = onBack, modifier = modifier) {
        Text("Tap shift types in the order your rota repeats. Long-press a day to remove it.", color = MaterialTheme.colorScheme.onSurfaceVariant)

        Text("Add a day", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            types.forEach { t ->
                Row(
                    Modifier.combinedClickable(onClick = { vm.append(t.id) }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CodeBadge(t)
                    Text(t.name)
                }
            }
        }

        Text("Your pattern (${pattern.size} of $MAX_PATTERN_DAYS days)", style = MaterialTheme.typography.titleMedium)
        if (pattern.isEmpty()) {
            Text("Nothing added yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pattern.forEachIndexed { i, id ->
                    val t = byId[id] ?: return@forEachIndexed
                    Row(
                        Modifier
                            .combinedClickable(onClick = {}, onLongClick = { vm.removeAt(i) })
                            .semantics {
                                customActions = listOf(CustomAccessibilityAction("Remove day ${i + 1}") { vm.removeAt(i); true })
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("${i + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        CodeBadge(t)
                    }
                }
            }
        }

        if (pattern.isNotEmpty()) {
            Stepper(
                label = "Today is day", value = day, range = 1..pattern.size, step = 1,
                display = { "$it of ${pattern.size}" }, onChange = vm::setDayOfCycle,
            )
            Text("Next 14 days", style = MaterialTheme.typography.titleMedium)
            vm.preview(types, pattern, anchor).forEach { PreviewRow(it) }
        } else {
            Text("Add at least one day to continue.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = onAction, enabled = pattern.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(actionLabel) }
    }
}

@Composable
private fun PreviewRow(day: ResolvedDay) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(day.date.format(DayFormat), Modifier.weight(1f))
        val shift = day.shifts.firstOrNull()
        if (shift == null) {
            Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            CodeBadge(shift.type)
            Text("${shift.start}–${shift.end}")
        }
    }
}
