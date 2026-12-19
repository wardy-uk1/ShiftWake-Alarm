package uk.wardy.shiftwake.ui.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import uk.wardy.shiftwake.ui.ScreenScaffold
import uk.wardy.shiftwake.ui.permissions.PermissionsScreen

private const val STEP_TYPES = 0
private const val STEP_CYCLE = 1
private const val STEP_PERMISSIONS = 2
private const val STEP_DONE = 3

/** First run: shift types, cycle, permissions, then a done screen with the next alarm. */
@Composable
fun OnboardingFlow(vm: OnboardingViewModel, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    var step by rememberSaveable { mutableIntStateOf(STEP_TYPES) }
    BackHandler(enabled = step in STEP_CYCLE..STEP_PERMISSIONS) { step -= 1 }

    when (step) {
        STEP_TYPES -> ShiftTypesScreen(vm, onBack = null, modifier = modifier, onNext = { step = STEP_CYCLE })
        STEP_CYCLE -> CycleBuilderScreen(
            vm, onBack = { step = STEP_TYPES }, actionLabel = "Next: alarm checks",
            onAction = { step = STEP_PERMISSIONS }, modifier = modifier,
        )
        STEP_PERMISSIONS -> PermissionsStep(
            onBack = { step = STEP_CYCLE },
            vm = vm,
            onNext = { step = STEP_DONE },
            modifier = modifier,
        )
        else -> DoneStep(vm, onFinished, modifier)
    }
}

@Composable
private fun PermissionsStep(vm: OnboardingViewModel, onBack: () -> Unit, onNext: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val error by vm.error.collectAsState()
    var asked by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!asked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            asked = true
            request.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    ScreenScaffold(title = null, onBack = onBack, modifier = modifier, scroll = false) {
        Box(Modifier.weight(1f)) { PermissionsScreen() }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        // Saves the cycle first; the flow only moves on once that worked.
        Button(onClick = { scope.launch { vm.finish().onSuccess { onNext() } } }, modifier = Modifier.fillMaxWidth()) { Text("Next") }
    }
}

@Composable
private fun DoneStep(vm: OnboardingViewModel, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val next by vm.nextAlarm.collectAsState()
    LaunchedEffect(Unit) { if (next == null) vm.refreshNextAlarm() }
    ScreenScaffold(title = "You're all set", onBack = null, modifier = modifier) {
        Text("Next alarm", style = MaterialTheme.typography.titleMedium)
        Text(next ?: "Working it out…", style = MaterialTheme.typography.headlineSmall)
        Button(onClick = onFinished, modifier = Modifier.fillMaxWidth()) { Text("Open calendar") }
    }
}
