package uk.wardy.shiftwake.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.ui.onboarding.CycleBuilderScreen
import uk.wardy.shiftwake.ui.onboarding.OnboardingFlow
import uk.wardy.shiftwake.ui.onboarding.OnboardingViewModel
import uk.wardy.shiftwake.ui.onboarding.PREF_ONBOARDED
import uk.wardy.shiftwake.ui.onboarding.ShiftTypesScreen
import uk.wardy.shiftwake.ui.permissions.PermissionsBanner
import uk.wardy.shiftwake.ui.permissions.PermissionsScreen
import uk.wardy.shiftwake.ui.permissions.rememberPermissionStatus

object Routes {
    const val ONBOARDING = "onboarding"
    const val CALENDAR = "calendar"
    const val PERMISSIONS = "permissions"
    const val IMPORT = "import"
    const val SETTINGS = "settings"
    const val SETTINGS_SHIFT_TYPES = "settings/shiftTypes"
    const val SETTINGS_CYCLE = "settings/cycle"
}

@Composable
fun ShiftWakeNavHost(graph: AppGraph, modifier: Modifier = Modifier, nav: NavHostController = rememberNavController()) {
    val vm: OnboardingViewModel = viewModel(factory = OnboardingViewModel.factory(graph))
    val start = remember { if (graph.settings.getBoolean(PREF_ONBOARDED, false)) Routes.CALENDAR else Routes.ONBOARDING }
    val back: () -> Unit = { nav.popBackStack() }

    NavHost(nav, startDestination = start, modifier = modifier) {
        composable(Routes.ONBOARDING) {
            OnboardingFlow(vm, onFinished = {
                nav.navigate(Routes.CALENDAR) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
            })
        }
        composable(Routes.CALENDAR) {
            val missing = rememberPermissionStatus().filterValues { !it }.keys
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                PermissionsBanner(missing = missing, onFix = { nav.navigate(Routes.PERMISSIONS) })
                // Task 8 replaces this placeholder with the calendar.
                ScreenScaffold(title = "Calendar", onBack = null) {
                    Text("Coming soon", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { nav.navigate(Routes.IMPORT) }) { Text("Import") }
                        OutlinedButton(onClick = { nav.navigate(Routes.SETTINGS) }) { Text("Settings") }
                    }
                }
            }
        }
        composable(Routes.PERMISSIONS) {
            ScreenScaffold(title = null, onBack = back, scroll = false) { PermissionsScreen() }
        }
        composable(Routes.IMPORT) {
            // Task 10 replaces this placeholder.
            ScreenScaffold(title = "Import", onBack = back) {
                Text("Coming soon", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        composable(Routes.SETTINGS) {
            ScreenScaffold(title = "Settings", onBack = back) {
                Button(onClick = { nav.navigate(Routes.SETTINGS_SHIFT_TYPES) }, modifier = Modifier.fillMaxWidth()) { Text("Shift types") }
                Button(onClick = { nav.navigate(Routes.SETTINGS_CYCLE) }, modifier = Modifier.fillMaxWidth()) { Text("Cycle") }
                Button(onClick = { nav.navigate(Routes.PERMISSIONS) }, modifier = Modifier.fillMaxWidth()) { Text("Permissions") }
            }
        }
        composable(Routes.SETTINGS_SHIFT_TYPES) { ShiftTypesScreen(vm, onBack = back) }
        composable(Routes.SETTINGS_CYCLE) {
            // Each visit starts from the saved cycle, so an unsaved draft never looks saved. The flag keeps
            // the draft across rotation and process death.
            var loaded by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                if (!loaded) {
                    vm.loadSaved().join()
                    loaded = true
                }
            }
            val scope = rememberCoroutineScope()
            CycleBuilderScreen(vm, onBack = back, actionLabel = "Save", onAction = {
                scope.launch { vm.finish().onSuccess { nav.popBackStack() } }
            })
        }
    }
}
