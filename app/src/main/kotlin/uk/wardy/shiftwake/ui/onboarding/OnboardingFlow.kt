package uk.wardy.shiftwake.ui.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import uk.wardy.shiftwake.ui.ScreenScaffold
import uk.wardy.shiftwake.ui.permissions.PermissionsScreen
import uk.wardy.shiftwake.ui.settings.BackupViewModel
import uk.wardy.shiftwake.ui.settings.RestoreDialogs
import uk.wardy.shiftwake.ui.settings.rememberRestorePicker

private const val STEP_WELCOME = 0
private const val STEP_TYPES = 1
private const val STEP_CYCLE = 2
private const val STEP_PERMISSIONS = 3
private const val STEP_DONE = 4

/**
 * First run: a welcome page (set up, or restore a backup), then shift types, cycle, permissions and a
 * done screen with the next alarm. A restore that says setup was finished goes straight to [onFinished];
 * otherwise setup carries on with what was restored.
 */
@Composable
fun OnboardingFlow(vm: OnboardingViewModel, backupVm: BackupViewModel, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    var step by rememberSaveable { mutableIntStateOf(STEP_WELCOME) }
    BackHandler(enabled = step in STEP_TYPES..STEP_PERMISSIONS) { step -= 1 }
    val restored by backupVm.restoredCount.collectAsState()
    var seen by rememberSaveable { mutableIntStateOf(restored) }
    LaunchedEffect(restored) {
        if (restored > seen) {
            seen = restored
            if (vm.isOnboarded()) {
                onFinished()
            } else {
                vm.loadSaved().join()
                step = STEP_TYPES
            }
        }
    }

    when (step) {
        STEP_WELCOME -> WelcomeStep(backupVm, onSetUp = { step = STEP_TYPES }, modifier = modifier)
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
private fun WelcomeStep(backupVm: BackupViewModel, onSetUp: () -> Unit, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(backupVm) { backupVm.messages.collect { snackbar.showSnackbar(it) } }
    val ui by backupVm.ui.collectAsState()
    val pickRestore = rememberRestorePicker(backupVm)
    Box(modifier.fillMaxSize()) {
        ScreenScaffold(title = "ShiftWake Alarm", onBack = null) {
            Text("Shift alarms that follow your rota", style = MaterialTheme.typography.titleMedium)
            Button(onClick = onSetUp, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) { Text("Set up") }
            OutlinedButton(onClick = pickRestore, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Restore from a backup")
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing))
    }
    RestoreDialogs(backupVm)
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
