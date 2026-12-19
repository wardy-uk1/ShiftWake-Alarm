package uk.wardy.shiftwake.ui.importer

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.importer.ColumnDraft
import uk.wardy.shiftwake.ui.ScreenScaffold

/** CSV/XLSX only: shows the first rows and lets the user say which column is the date, times or label. */
@Composable
fun ColumnMapScreen(state: ImportUi.Mapping, vm: ImportViewModel, onBack: () -> Unit) {
    ScreenScaffold(title = "Which column is which?", onBack = onBack) {
        Text(
            "Pick the Date column, then either Start and End times or a Shift label.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Preview(state.preview, state.columnCount)
        ColumnPicker("Date", state.draft.date, state, optional = false) { vm.setColumn(ColumnRole.DATE, it) }
        ColumnPicker("Start", state.draft.start, state, optional = true) { vm.setColumn(ColumnRole.START, it) }
        ColumnPicker("End", state.draft.end, state, optional = true) { vm.setColumn(ColumnRole.END, it) }
        ColumnPicker("Shift label", state.draft.label, state, optional = true) { vm.setColumn(ColumnRole.LABEL, it) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = vm::confirmMapping,
            enabled = state.draft.valid,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Find shifts") }
    }
}

@Composable
private fun Preview(rows: List<List<String>>, columns: Int) {
    Column(
        Modifier.horizontalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(columns) { Text("Col ${it + 1}", Modifier.width(96.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) }
        }
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(columns) {
                    Text(row.getOrElse(it) { "" }, Modifier.width(96.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ColumnPicker(
    role: String,
    selected: Int?,
    state: ImportUi.Mapping,
    optional: Boolean,
    onPick: (Int?) -> Unit,
) {
    var open by rememberSaveable(role) { mutableStateOf(false) }
    val header = state.preview.firstOrNull().orEmpty()
    fun name(i: Int) = "Col ${i + 1}" + header.getOrNull(i)?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
    Column {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$role: ${selected?.let { name(it) } ?: "None"}", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (optional) DropdownMenuItem(text = { Text("None") }, onClick = { onPick(null); open = false })
            repeat(state.columnCount) { i ->
                DropdownMenuItem(text = { Text(name(i)) }, onClick = { onPick(i); open = false }, modifier = Modifier.padding(0.dp))
            }
        }
    }
}
