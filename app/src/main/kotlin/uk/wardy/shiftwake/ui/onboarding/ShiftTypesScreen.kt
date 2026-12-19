package uk.wardy.shiftwake.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.ui.ScreenScaffold
import uk.wardy.shiftwake.ui.calendar.chipTextColor

private const val NOT_EDITING = Long.MIN_VALUE
private const val NEW_TYPE = 0L

/**
 * The shift types list; tapping a row opens [ShiftTypeEditor]. [onNext] adds a continue button
 * (first-run); without it this is the Settings screen.
 */
@Composable
fun ShiftTypesScreen(
    vm: OnboardingViewModel,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onNext: (() -> Unit)? = null,
) {
    val types by vm.types.collectAsState()
    var editing by rememberSaveable { mutableLongStateOf(NOT_EDITING) }
    val scope = rememberCoroutineScope()
    // Every way out of the editor goes through here so unsaved imported sounds are cleaned up.
    fun leaveEditor() {
        editing = NOT_EDITING
        scope.launch { vm.discardDraftSounds() }
    }
    var swept by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!swept) {
            swept = true
            vm.sweepSounds()
        }
    }
    val editingType = if (editing == NOT_EDITING) null else types.firstOrNull { it.id == editing } ?: blankShiftType()

    if (editingType != null) {
        BackHandler { leaveEditor() }
        ScreenScaffold(
            title = if (editing == NEW_TYPE) "New shift type" else "Edit ${editingType.name}",
            onBack = { leaveEditor() },
            modifier = modifier,
        ) {
            ShiftTypeEditor(initial = editingType, vm = vm, onClose = { leaveEditor() })
        }
        return
    }

    ScreenScaffold(title = "Shift types", onBack = onBack, modifier = modifier) {
        if (onNext != null) {
            Text("Check each shift's times and alarm. Tap one to change it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        types.forEach { type -> ShiftTypeRow(type, onClick = { editing = type.id }) }
        OutlinedButton(onClick = { editing = NEW_TYPE }, modifier = Modifier.fillMaxWidth()) { Text("Add shift type") }
        if (onNext != null) {
            Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text("Next: build your cycle") }
        }
    }
}

@Composable
private fun ShiftTypeRow(type: ShiftType, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CodeBadge(type)
        Text(type.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text(
            if (type.isWorking) "${type.start}–${type.end}" else "No shift",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A coloured square carrying the short code. */
@Composable
fun CodeBadge(type: ShiftType, modifier: Modifier = Modifier) {
    Box(
        modifier.size(40.dp).background(Color(type.colorArgb), RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) { Text(type.shortCode, color = chipTextColor(type.colorArgb), style = MaterialTheme.typography.titleSmall) }
}
