package uk.wardy.shiftwake.ui.holidays

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.ui.ScreenScaffold

const val HOLIDAY_LIST_TAG = "holidayList"

/** Settings -> Holidays: upcoming holidays, then past ones collapsed. Tap to edit; Delete has an Undo. */
@Composable
fun HolidaysScreen(vm: HolidaysViewModel, onBack: () -> Unit) {
    val all by vm.holidays.collectAsState()
    val groups = splitHolidays(all, vm.today)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var pastOpen by rememberSaveable { mutableStateOf(false) }
    // An id of -1 is a new holiday; the dialog survives rotation and is resolved against the live list.
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }

    val delete: (Holiday) -> Unit = { h ->
        vm.delete(h)
        scope.launch {
            // Undo re-saves with the same id, restoring the holiday exactly.
            if (snackbar.showSnackbar("Holiday deleted", actionLabel = "Undo") == SnackbarResult.ActionPerformed) vm.save(h)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        ScreenScaffold(title = "Holidays", onBack = onBack, modifier = Modifier.padding(padding)) {
            Button(onClick = { editing = NEW }, modifier = Modifier.fillMaxWidth()) { Text("Add holiday") }
            Column(Modifier.testTag(HOLIDAY_LIST_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (groups.upcoming.isEmpty()) {
                    Text("No upcoming holidays", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                groups.upcoming.forEach { h ->
                    HolidayRow(h, past = false, onEdit = { editing = h.id }, onDelete = { delete(h) })
                }
                if (groups.past.isNotEmpty()) {
                    TextButton(onClick = { pastOpen = !pastOpen }, modifier = Modifier.semantics { heading() }) {
                        Text("Past (${groups.past.size}) ${if (pastOpen) "▲" else "▼"}")
                    }
                    if (pastOpen) groups.past.forEach { h ->
                        HolidayRow(h, past = true, onEdit = { editing = h.id }, onDelete = { delete(h) })
                    }
                }
            }
        }
    }

    editing?.let { id ->
        val target = all.firstOrNull { it.id == id }
        if (id == NEW || target != null) {
            HolidayEditorDialog(
                initial = target,
                defaultDate = vm.today,
                onSave = { vm.save(it); editing = null },
                onDismiss = { editing = null },
            )
        }
    }
}

private const val NEW = -1L

@Composable
private fun HolidayRow(h: Holiday, past: Boolean, onEdit: () -> Unit, onDelete: () -> Unit) {
    val days = holidayDays(h.start, h.end)
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (past) 0.6f else 1f)
            .clickable(onClickLabel = "Edit holiday", role = Role.Button, onClick = onEdit)
            .padding(PaddingValues(vertical = 4.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(h.name ?: "Holiday", style = MaterialTheme.typography.titleMedium)
            Text(
                "${holidayRangeWithYear(h)} · ${if (days == 1L) "1 day" else "$days days"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onDelete) { Text("Delete") }
    }
}
