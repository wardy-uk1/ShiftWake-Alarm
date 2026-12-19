package uk.wardy.shiftwake.ui.calendar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.ui.holidays.holidayRange
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

const val DAY_PANEL_TAG = "dayPanel"
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

private enum class Pick { CHANGE, OVERTIME }

/** Compact and Medium screens: the day panel in a bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DaySheet(
    detail: DayDetail,
    types: List<ShiftType>,
    vm: CalendarViewModel,
    onDismiss: () -> Unit,
    onEditHoliday: (Holiday) -> Unit = {},
    onMarkHoliday: (LocalDate) -> Unit = {},
    onDeleteHoliday: (Holiday) -> Unit = {},
    onEditNote: (LocalDate) -> Unit = {},
    onDeleteNote: (LocalDate, String) -> Unit = { _, _ -> },
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        DayPanel(
            detail, types, vm, Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp),
            onEditHoliday, onMarkHoliday, onDeleteHoliday, onEditNote, onDeleteNote,
        )
    }
}

/** The day's shifts, where they came from, and the editing actions. Also the right-hand pane on Expanded. */
@Composable
fun DayPanel(
    detail: DayDetail,
    types: List<ShiftType>,
    vm: CalendarViewModel,
    modifier: Modifier = Modifier,
    onEditHoliday: (Holiday) -> Unit = {},
    onMarkHoliday: (LocalDate) -> Unit = {},
    onDeleteHoliday: (Holiday) -> Unit = {},
    onEditNote: (LocalDate) -> Unit = {},
    onDeleteNote: (LocalDate, String) -> Unit = { _, _ -> },
) {
    var pick by rememberSaveable(detail.date) { mutableStateOf<String?>(null) }
    val working = types.filter { it.isWorking }
    val date = detail.date

    Column(
        modifier.testTag(DAY_PANEL_TAG).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(detail.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        if (detail.shifts.isEmpty()) {
            Text(
                when (detail.status) {
                    OverrideKind.LEAVE -> "On leave"
                    OverrideKind.SICK -> "Sick"
                    OverrideKind.OFF -> "Day off"
                    null -> if (detail.cycleRest) "Day off (from your cycle)" else "No shift"
                    else -> "No shift"
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        detail.shifts.forEach {
            val times = "${it.start.format(TIME)}–${it.end.format(TIME)}"
            Text(
                (if (it.overtime) "Overtime: " else "") + "${it.name}  $times",
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        detail.holiday?.let { h ->
            Text(
                "Holiday: ${h.name ?: "Holiday"} (${holidayRange(h)})",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.tertiary,
            )
            if (detail.holidayNoAlarm) Text("No alarm — holiday", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onEditHoliday(h) }, modifier = Modifier.weight(1f)) { Text("Edit") }
                OutlinedButton(onClick = { onDeleteHoliday(h) }, modifier = Modifier.weight(1f)) { Text("Delete") }
            }
        }
        Text(detail.source, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (detail.skipped) Text("Alarm skipped", color = MaterialTheme.colorScheme.primary)

        val note = detail.note
        if (note == null) {
            OutlinedButton(onClick = { onEditNote(date) }, modifier = Modifier.fillMaxWidth()) { Text("Add note") }
        } else {
            Text(note, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.secondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onEditNote(date) }, modifier = Modifier.weight(1f)) { Text("Edit note") }
                OutlinedButton(onClick = { onDeleteNote(date, note) }, modifier = Modifier.weight(1f)) { Text("Delete note") }
            }
        }

        when (val p = pick) {
            null -> Actions(
                detail, vm, onChange = { pick = Pick.CHANGE.name }, onOvertime = { pick = Pick.OVERTIME.name },
                onMarkHoliday = { onMarkHoliday(date) },
            )
            else -> {
                Text(
                    if (p == Pick.CHANGE.name) "Change shift to" else "Add overtime shift",
                    style = MaterialTheme.typography.titleMedium,
                )
                working.forEach { t ->
                    OutlinedButton(
                        onClick = {
                            if (p == Pick.CHANGE.name) vm.swap(date, t.id) else vm.addOvertime(date, t.id)
                            pick = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("${t.name}  ${t.start.format(TIME)}–${t.end.format(TIME)}") }
                }
                TextButton(onClick = { pick = null }) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun Actions(
    detail: DayDetail,
    vm: CalendarViewModel,
    onChange: () -> Unit,
    onOvertime: () -> Unit,
    onMarkHoliday: () -> Unit,
) {
    val date = detail.date
    Button(onClick = onChange, modifier = Modifier.fillMaxWidth()) { Text("Change shift") }
    OutlinedButton(onClick = onOvertime, modifier = Modifier.fillMaxWidth()) { Text("Add overtime") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.markLeave(date) }, modifier = Modifier.weight(1f)) { Text("Mark leave") }
        OutlinedButton(onClick = { vm.markSick(date) }, modifier = Modifier.weight(1f)) { Text("Mark sick") }
    }
    OutlinedButton(onClick = { vm.markOff(date) }, modifier = Modifier.fillMaxWidth()) { Text("Mark day off") }
    if (detail.holiday == null) {
        OutlinedButton(onClick = onMarkHoliday, modifier = Modifier.fillMaxWidth()) { Text("Mark holiday…") }
    }
    if (detail.shifts.isNotEmpty() || detail.skipped) {
        OutlinedButton(onClick = { vm.toggleSkip(date) }, modifier = Modifier.fillMaxWidth()) {
            Text(if (detail.skipped) "Unskip alarm" else "Skip alarm")
        }
    }
    if (detail.overridden) {
        TextButton(onClick = { vm.resetToCycle(date) }, modifier = Modifier.fillMaxWidth()) { Text("Reset to cycle") }
    }
}
