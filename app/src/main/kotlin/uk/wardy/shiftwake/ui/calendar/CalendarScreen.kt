package uk.wardy.shiftwake.ui.calendar

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.ui.AdaptiveColumn
import uk.wardy.shiftwake.ui.holidays.HolidayEditorDialog
import uk.wardy.shiftwake.ui.permissions.Perm
import uk.wardy.shiftwake.ui.permissions.PermissionsBanner
import uk.wardy.shiftwake.ui.windowWidthClass
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MONTH_TITLE = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
private const val SWIPE_THRESHOLD_PX = 100f

/**
 * The main screen. Expanded width is two-pane (month grid left, day panel right); Compact and Medium show
 * the day in a bottom sheet. All state lives in [vm], so rotation keeps the month and the open day.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalendarScreen(
    vm: CalendarViewModel,
    missing: Set<Perm>,
    onFix: () -> Unit,
    onImport: () -> Unit,
    onPay: () -> Unit,
    onSettings: () -> Unit,
) {
    val month by vm.month.collectAsState()
    val header by vm.header.collectAsState()
    val selected by vm.selected.collectAsState()
    val panel by vm.panel.collectAsState()
    val types by vm.types.collectAsState()
    val holidays by vm.holidays.collectAsState()
    // "new:<epochDay>" for a new holiday starting that day, "edit:<id>" for an existing one; survives rotation.
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    val onMarkHoliday: (java.time.LocalDate) -> Unit = { editor = "new:${it.toEpochDay()}" }
    val onEditHoliday: (uk.wardy.shiftwake.core.model.Holiday) -> Unit = { editor = "edit:${it.id}" }
    // "<epochDay>" of the day whose note is being edited; the typed text is saved by the dialog itself.
    var noteEditor by rememberSaveable { mutableStateOf<Long?>(null) }
    val onEditNote: (java.time.LocalDate) -> Unit = { noteEditor = it.toEpochDay() }
    val expanded = windowWidthClass() == WindowWidthSizeClass.Expanded
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val onDeleteHoliday: (uk.wardy.shiftwake.core.model.Holiday) -> Unit = { h ->
        vm.deleteHoliday(h.id)
        // The bottom sheet would cover the snackbar, so close it first.
        if (!expanded) vm.select(null)
        scope.launch {
            // Undo re-saves with the same id, restoring the holiday exactly.
            if (snackbar.showSnackbar("Holiday deleted", actionLabel = "Undo") == SnackbarResult.ActionPerformed) vm.saveHoliday(h)
        }
    }

    val onDeleteNote: (java.time.LocalDate, String) -> Unit = { date, text ->
        vm.deleteNote(date)
        if (!expanded) vm.select(null)
        scope.launch {
            // Undo saves the same text back.
            if (snackbar.showSnackbar("Note deleted", actionLabel = "Undo") == SnackbarResult.ActionPerformed) vm.saveNote(date, text)
        }
    }

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        PermissionsBanner(missing = missing, onFix = onFix)
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { onMarkHoliday(selected ?: vm.today) }) { Text("Add holiday") }
            TextButton(onClick = onImport) { Text("Import roster") }
            TextButton(onClick = onPay) { Text("Hours & pay") }
            TextButton(onClick = onSettings) { Text("Settings") }
        }
        if (expanded) {
            Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(3f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MonthPane(vm, month, header, selected ?: vm.today)
                }
                DayPanel(panel, types, vm, Modifier.weight(2f).padding(bottom = 16.dp), onEditHoliday, onMarkHoliday, onDeleteHoliday, onEditNote, onDeleteNote)
            }
        } else {
            AdaptiveColumn(scroll = true) { MonthPane(vm, month, header, selected) }
            // The panel flow can lag the tap by a frame; wait until it describes the tapped day.
            if (selected != null && panel.date == selected) DaySheet(panel, types, vm, onDismiss = { vm.select(null) }, onEditHoliday = onEditHoliday, onMarkHoliday = onMarkHoliday, onDeleteHoliday = onDeleteHoliday, onEditNote = onEditNote, onDeleteNote = onDeleteNote)
        }
    }
    SnackbarHost(
        snackbar,
        Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing),
    )
    }

    noteEditor?.let { epochDay ->
        val date = java.time.LocalDate.ofEpochDay(epochDay)
        NoteEditorDialog(
            date = date,
            initial = if (panel.date == date) panel.note.orEmpty() else "",
            onSave = { vm.saveNote(date, it); noteEditor = null },
            onDismiss = { noteEditor = null },
        )
    }

    editor?.let { key ->
        val kind = key.substringBefore(':')
        val arg = key.substringAfter(':').toLong()
        val existing = if (kind == "edit") holidays.firstOrNull { it.id == arg } else null
        if (kind == "new" || existing != null) {
            HolidayEditorDialog(
                initial = existing,
                defaultDate = if (kind == "new") java.time.LocalDate.ofEpochDay(arg) else vm.today,
                onSave = { vm.saveHoliday(it); editor = null },
                onDismiss = { editor = null },
            )
        }
    }
}

@Composable
private fun MonthPane(vm: CalendarViewModel, month: MonthUi, header: String, selected: java.time.LocalDate?) {
    Text(header, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = vm::prevMonth, enabled = month.canGoPrev) { Text("‹ Prev") }
        Text(
            month.month.format(MONTH_TITLE),
            modifier = Modifier.weight(1f).semantics { heading() },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleLarge,
        )
        TextButton(onClick = vm::nextMonth, enabled = month.canGoNext) { Text("Next ›") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        OutlinedButton(onClick = vm::goToToday) { Text("Today") }
    }
    MonthGrid(
        month, selected, onDay = vm::select,
        modifier = Modifier.pointerInput(Unit) {
            var drag = 0f
            detectHorizontalDragGestures(
                onDragStart = { drag = 0f },
                onDragEnd = {
                    if (drag <= -SWIPE_THRESHOLD_PX) vm.nextMonth() else if (drag >= SWIPE_THRESHOLD_PX) vm.prevMonth()
                },
                onHorizontalDrag = { _, amount -> drag += amount },
            )
        },
    )
}
