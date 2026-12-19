package uk.wardy.shiftwake.ui.importer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.roster.Candidate
import uk.wardy.shiftwake.core.roster.Confidence
import uk.wardy.shiftwake.ui.ScreenScaffold
import java.time.format.DateTimeFormatter
import java.util.Locale

const val SAVE_IMPORT_TAG = "saveImport"
/** The "check" tag is amber in every theme. */
private val AMBER = Color(0xFFFFB300)
private val DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
private const val SHORT_SCREEN_DP = 480
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

/** The found days: switch each on or off, tap one to change its shift, then save. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(vm: ImportViewModel, onBack: () -> Unit) {
    val rows by vm.rows.collectAsState()
    val types by vm.types.collectAsState()
    val notice by vm.notice.collectAsState()
    val matchedName by vm.matchedName.collectAsState()
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    val error by vm.saveError.collectAsState()
    val saving by vm.saving.collectAsState()
    val count = rows.count { it.include }

    // On short screens (landscape phones) Back and Save share one compact top row so the list gets the height.
    val short = LocalConfiguration.current.screenHeightDp < SHORT_SCREEN_DP
    val saveButton: @Composable (Modifier) -> Unit = { modifier ->
        Button(
            onClick = vm::saveAsync,
            enabled = count > 0 && !saving,
            modifier = modifier.testTag(SAVE_IMPORT_TAG),
        ) { Text(if (count == 1) "Save 1 day" else "Save $count days") }
    }

    ScreenScaffold(title = null, onBack = if (short) null else onBack, scroll = false) {
        if (short) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("Back") }
                Text(
                    "Check these shifts",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
                )
                saveButton(Modifier)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (!short) {
                item {
                    Text(
                        "Check these shifts",
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                    )
                }
            }
            matchedName?.let { item { Text("Shifts for $it", style = MaterialTheme.typography.titleMedium) } }
            notice?.let { item { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            itemsIndexed(rows) { i, row ->
                ReviewItem(row, types, compact = short, onToggle = { vm.toggle(i) }, onEdit = { editing = i })
                HorizontalDivider()
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!short) saveButton(Modifier.fillMaxWidth())
    }

    editing?.let { index ->
        val row = rows.getOrNull(index)
        if (row == null) editing = null else ModalBottomSheet(onDismissRequest = { editing = null }) {
            EditPicker(row.candidate, types) { vm.edit(index, it); editing = null }
        }
    }
}

private fun describe(c: Candidate, types: List<ShiftType>): String {
    val type = types.firstOrNull { it.id == c.shiftTypeId }
    val (start, end) = c.start to c.end
    val times = when {
        start != null && end != null -> "${start.format(TIME)}–${end.format(TIME)}"
        type != null -> "${type.start.format(TIME)}–${type.end.format(TIME)}"
        else -> null
    }
    val name = when (c.kind) {
        OverrideKind.LEAVE -> "Leave"
        OverrideKind.SICK -> "Sick"
        OverrideKind.OFF -> "Day off"
        else -> type?.name ?: "Custom"
    }
    return listOfNotNull(if (c.kind == OverrideKind.OVERTIME) "Overtime" else null, name, times).joinToString(" ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewItem(row: ReviewRow, types: List<ShiftType>, compact: Boolean, onToggle: () -> Unit, onEdit: () -> Unit) {
    val c = row.candidate
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(vertical = if (compact) 6.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(c.date.format(DATE), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Tag(describe(c, types), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                if (c.confidence == Confidence.LOW) Tag("check", AMBER, Color.Black)
                if (row.conflict) Tag("You changed this day", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                if (row.alreadySaved) Tag("Already saved", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                if (row.duplicate) Tag("Duplicate date — check", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        Switch(
            checked = row.include,
            onCheckedChange = { onToggle() },
            modifier = Modifier.semantics { contentDescription = "Include ${c.date.format(DATE)}" },
        )
    }
}

@Composable
private fun Tag(text: String, container: Color, content: Color) {
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(8.dp)) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

/** Change what a found day is: a working shift type (keeping Swap or Overtime), or Leave, Sick or Off. */
@Composable
private fun EditPicker(candidate: Candidate, types: List<ShiftType>, onPick: (Candidate) -> Unit) {
    val keepKind = if (candidate.kind == OverrideKind.OVERTIME) OverrideKind.OVERTIME else OverrideKind.SWAP
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(candidate.date.format(DATE), style = MaterialTheme.typography.titleLarge)
        types.filter { it.isWorking }.forEach { t ->
            OutlinedButton(
                onClick = { onPick(candidate.copy(kind = keepKind, shiftTypeId = t.id, start = null, end = null)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("${t.name}  ${t.start.format(TIME)}–${t.end.format(TIME)}") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, kind) in listOf("Leave" to OverrideKind.LEAVE, "Sick" to OverrideKind.SICK, "Day off" to OverrideKind.OFF)) {
                OutlinedButton(
                    onClick = { onPick(candidate.copy(kind = kind, shiftTypeId = null, start = null, end = null)) },
                    modifier = Modifier.weight(1f),
                ) { Text(label) }
            }
        }
        TextButton(onClick = { onPick(candidate) }, modifier = Modifier.fillMaxWidth()) { Text("Keep as found") }
    }
}
