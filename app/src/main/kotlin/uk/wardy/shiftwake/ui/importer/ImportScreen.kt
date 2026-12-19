package uk.wardy.shiftwake.ui.importer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import uk.wardy.shiftwake.importer.IMPORT_MIME_TYPES
import uk.wardy.shiftwake.ui.ScreenScaffold

const val CHOOSE_FILE_TAG = "chooseFile"

/** The whole import flow: choose a file, (CSV/XLSX) pick columns, review, save. */
@Composable
fun ImportScreen(vm: ImportViewModel, onBack: () -> Unit, onDone: () -> Unit) {
    val state by vm.state.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.load(uri)
    }
    val back: () -> Unit = if (state is ImportUi.Idle || state is ImportUi.Saved) onBack else vm::reset

    when (val s = state) {
        is ImportUi.Idle -> ScreenScaffold(title = "Import roster", onBack = back) {
            Text(
                "Pick your roster as a PDF, a screenshot or a spreadsheet (CSV or Excel). " +
                    "You'll check what was found before anything is saved.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { picker.launch(IMPORT_MIME_TYPES) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).testTag(CHOOSE_FILE_TAG),
            ) { Text("Choose file", style = MaterialTheme.typography.titleLarge) }
        }
        is ImportUi.Loading -> ScreenScaffold(title = "Import roster", onBack = back) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator()
                Text("Reading your roster…")
            }
        }
        is ImportUi.Failed -> ScreenScaffold(title = "Import roster", onBack = back) {
            Text(s.message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
            Button(onClick = { vm.reset() }, modifier = Modifier.fillMaxWidth()) { Text("Try another file") }
        }
        is ImportUi.Mapping -> ColumnMapScreen(s, vm, onBack = back)
        is ImportUi.Review -> ReviewScreen(vm, onBack = back)
        is ImportUi.Saved -> {
            LaunchedEffect(s) {
                delay(1_200)
                onDone()
            }
            ScreenScaffold(title = null, onBack = null) {
                Text(
                    if (s.count == 1) "Saved 1 day" else "Saved ${s.count} days",
                    style = MaterialTheme.typography.headlineMedium,
                )
                Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Back to calendar") }
            }
        }
    }
}
