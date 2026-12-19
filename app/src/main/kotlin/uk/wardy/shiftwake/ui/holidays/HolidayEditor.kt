package uk.wardy.shiftwake.ui.holidays

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.core.model.Holiday
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

const val MAX_HOLIDAY_NAME = 40
const val MAX_HOLIDAY_DAYS = 366L
private const val MILLIS_PER_DAY = 86_400_000L

private val LONG_DATE = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK)
private val SHORT_DATE = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
private val YEAR_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

/** Number of days in the inclusive range. */
fun holidayDays(start: LocalDate, end: LocalDate): Long = ChronoUnit.DAYS.between(start, end) + 1

/** "19 Dec – 26 Dec" */
fun holidayRange(h: Holiday): String = "${h.start.format(SHORT_DATE)} – ${h.end.format(SHORT_DATE)}"

/** "19 Dec 2026 – 26 Dec 2026" */
fun holidayRangeWithYear(h: Holiday): String = "${h.start.format(YEAR_DATE)} – ${h.end.format(YEAR_DATE)}"

/** What is wrong with the range, or null if it can be saved. */
fun holidayError(start: LocalDate, end: LocalDate): String? = when {
    end.isBefore(start) -> "The end date can't be before the start date"
    holidayDays(start, end) > MAX_HOLIDAY_DAYS -> "A holiday can be up to $MAX_HOLIDAY_DAYS days"
    else -> null
}

/** The Material3 date picker works in UTC milliseconds at midnight; this is the date it means. */
fun epochDayFromPickerMillis(millis: Long): Long = Math.floorDiv(millis, MILLIS_PER_DAY)

/** The picker's UTC-midnight milliseconds for an epoch day. */
fun pickerMillisFromEpochDay(epochDay: Long): Long = epochDay * MILLIS_PER_DAY

private enum class Picking { START, END }

/**
 * Add or edit a holiday: optional name (up to 40 characters) and a start and end date.
 * [initial] is null for a new holiday, which starts as the single day [defaultDate].
 * Everything typed survives rotation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HolidayEditorDialog(
    initial: Holiday?,
    defaultDate: LocalDate,
    onSave: (Holiday) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var startDay by rememberSaveable { mutableLongStateOf((initial?.start ?: defaultDate).toEpochDay()) }
    var endDay by rememberSaveable { mutableLongStateOf((initial?.end ?: defaultDate).toEpochDay()) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    val start = LocalDate.ofEpochDay(startDay)
    val end = LocalDate.ofEpochDay(endDay)
    val error = holidayError(start, end)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Mark holiday" else "Edit holiday") },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(MAX_HOLIDAY_NAME) },
                    singleLine = true,
                    label = { Text("Name (optional)") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(onClick = { picking = Picking.START.name }, modifier = Modifier.fillMaxWidth()) {
                    Text("Start: ${start.format(LONG_DATE)}")
                }
                OutlinedButton(onClick = { picking = Picking.END.name }, modifier = Modifier.fillMaxWidth()) {
                    Text("End: ${end.format(LONG_DATE)}")
                }
                if (error != null) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                } else {
                    val days = holidayDays(start, end)
                    Text(
                        if (days == 1L) "1 day" else "$days days",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = error == null,
                onClick = { onSave(Holiday(initial?.id ?: 0, start, end, name.trim().ifEmpty { null })) },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    picking?.let { which ->
        val isStart = which == Picking.START.name
        val state = rememberDatePickerState(initialSelectedDateMillis = pickerMillisFromEpochDay(if (isStart) startDay else endDay))
        DatePickerDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val day = epochDayFromPickerMillis(ms)
                        if (isStart) {
                            startDay = day
                            // Moving the start past the end drags the end along, so a new holiday stays one valid range.
                            if (endDay < day) endDay = day
                        } else {
                            endDay = day
                        }
                    }
                    picking = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}
