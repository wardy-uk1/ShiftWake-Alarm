package uk.wardy.shiftwake.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.BuildConfig
import uk.wardy.shiftwake.ui.calendar.CalendarScreen
import uk.wardy.shiftwake.ui.calendar.CalendarViewModel
import uk.wardy.shiftwake.ui.holidays.HolidaysScreen
import uk.wardy.shiftwake.ui.holidays.HolidaysViewModel
import uk.wardy.shiftwake.ui.importer.ImportScreen
import uk.wardy.shiftwake.ui.importer.ImportViewModel
import uk.wardy.shiftwake.ui.onboarding.CycleBuilderScreen
import uk.wardy.shiftwake.ui.onboarding.OnboardingFlow
import uk.wardy.shiftwake.ui.onboarding.OnboardingViewModel
import uk.wardy.shiftwake.ui.onboarding.PREF_ONBOARDED
import uk.wardy.shiftwake.ui.onboarding.ShiftTypesScreen
import uk.wardy.shiftwake.ui.pay.PayScreen
import uk.wardy.shiftwake.ui.pay.PaySettingsSection
import uk.wardy.shiftwake.ui.pay.PayViewModel
import uk.wardy.shiftwake.ui.permissions.PermissionsScreen
import uk.wardy.shiftwake.ui.permissions.rememberPermissionStatus
import uk.wardy.shiftwake.ui.settings.AppearanceSetting
import uk.wardy.shiftwake.ui.settings.BackupSection
import uk.wardy.shiftwake.ui.settings.BackupViewModel
import uk.wardy.shiftwake.ui.settings.CheckStatus
import uk.wardy.shiftwake.ui.settings.ClockBackupSwitch
import uk.wardy.shiftwake.ui.settings.SkipHolidaysSwitch
import uk.wardy.shiftwake.ui.settings.UpdateSettingsSection
import uk.wardy.shiftwake.ui.stats.StatsScreen
import uk.wardy.shiftwake.ui.stats.StatsViewModel
import uk.wardy.shiftwake.update.UpdateScreen
import uk.wardy.shiftwake.update.UpdateViewModel

object Routes {
    const val ONBOARDING = "onboarding"
    const val CALENDAR = "calendar"
    const val PERMISSIONS = "permissions"
    const val IMPORT = "import"
    const val PAY = "pay"
    const val STATS = "stats"
    const val SETTINGS = "settings"
    const val UPDATE = "update"
    const val SETTINGS_SHIFT_TYPES = "settings/shiftTypes"
    const val SETTINGS_CYCLE = "settings/cycle"
    const val SETTINGS_HOLIDAYS = "settings/holidays"
}

@Composable
fun ShiftWakeNavHost(
    graph: AppGraph,
    modifier: Modifier = Modifier,
    nav: NavHostController = rememberNavController(),
    /** Set when the "update available" notification was tapped; [onOpenUpdateHandled] is called once it has been acted on. */
    openUpdate: Boolean = false,
    onOpenUpdateHandled: () -> Unit = {},
) {
    val vm: OnboardingViewModel = viewModel(factory = OnboardingViewModel.factory(graph))
    val start = remember { if (graph.settings.getBoolean(PREF_ONBOARDED, false)) Routes.CALENDAR else Routes.ONBOARDING }
    val back: () -> Unit = { nav.popBackStack() }
    LaunchedEffect(openUpdate) {
        if (openUpdate) {
            if (graph.settings.getBoolean(PREF_ONBOARDED, false)) nav.navigate(Routes.UPDATE) { launchSingleTop = true }
            onOpenUpdateHandled()
        }
    }

    NavHost(nav, startDestination = start, modifier = modifier) {
        composable(Routes.ONBOARDING) {
            val backupVm: BackupViewModel = viewModel(factory = BackupViewModel.factory(graph, LocalContext.current))
            OnboardingFlow(vm, backupVm, onFinished = {
                nav.navigate(Routes.CALENDAR) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
            })
        }
        composable(Routes.CALENDAR) {
            val missing = rememberPermissionStatus().filterValues { !it }.keys
            val calendarVm: CalendarViewModel = viewModel(factory = CalendarViewModel.factory(graph))
            CalendarScreen(
                calendarVm, missing,
                onFix = { nav.navigate(Routes.PERMISSIONS) },
                onImport = { nav.navigate(Routes.IMPORT) },
                onPay = { nav.navigate(Routes.PAY) },
                onSettings = { nav.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.PERMISSIONS) {
            ScreenScaffold(title = null, onBack = back, scroll = false) { PermissionsScreen() }
        }
        composable(Routes.IMPORT) {
            val importVm: ImportViewModel = viewModel(factory = ImportViewModel.factory(graph))
            ImportScreen(importVm, onBack = back, onDone = back)
        }
        composable(Routes.PAY) {
            val payVm: PayViewModel = viewModel(factory = PayViewModel.factory(graph))
            PayScreen(payVm, onBack = back, onSettings = { nav.navigate(Routes.SETTINGS) }, onStats = { nav.navigate(Routes.STATS) })
        }
        composable(Routes.STATS) {
            val statsVm: StatsViewModel = viewModel(factory = StatsViewModel.factory(graph))
            StatsScreen(statsVm, onBack = back, onSettings = { nav.navigate(Routes.SETTINGS) })
        }
        composable(Routes.SETTINGS) {
            val snackbar = remember { SnackbarHostState() }
            val backupVm: BackupViewModel = viewModel(factory = BackupViewModel.factory(graph, LocalContext.current))
            Box(Modifier.fillMaxSize()) {
                ScreenScaffold(title = "Settings", onBack = back) {
                    RosterNameField(graph.settings)
                    val themeMode by graph.themeModeFlow.collectAsState(graph.themeMode())
                    AppearanceSetting(themeMode) { graph.setThemeMode(it) }
                    Button(onClick = { nav.navigate(Routes.SETTINGS_SHIFT_TYPES) }, modifier = Modifier.fillMaxWidth()) { Text("Shift types") }
                    Button(onClick = { nav.navigate(Routes.SETTINGS_CYCLE) }, modifier = Modifier.fillMaxWidth()) { Text("Cycle") }
                    // Driven by the stored settings, so the screen follows a restore made while it is open.
                    val skipHolidays by graph.skipHolidaysFlow.collectAsState(graph.skipHolidays())
                    SkipHolidaysSwitch(skipHolidays) { graph.setSkipHolidays(it) }
                    val backup by graph.clockBackupStore.enabledFlow.collectAsState(graph.clockBackup.enabled())
                    val unsupported by graph.clockBackupStore.unsupportedFlow.collectAsState(graph.clockBackup.unsupported())
                    ClockBackupSwitch(backup, unsupported) { graph.clockBackup.setEnabled(it) }
                    PaySettingsSection(graph.payPrefs)
                    Button(onClick = { nav.navigate(Routes.PAY) }, modifier = Modifier.fillMaxWidth()) { Text("Hours & pay") }
                    Button(onClick = { nav.navigate(Routes.STATS) }, modifier = Modifier.fillMaxWidth()) { Text("Stats") }
                    Button(onClick = { nav.navigate(Routes.SETTINGS_HOLIDAYS) }, modifier = Modifier.fillMaxWidth()) { Text("Holidays") }
                    Button(onClick = { nav.navigate(Routes.PERMISSIONS) }, modifier = Modifier.fillMaxWidth()) { Text("Permissions") }
                    UpdatesSettings(graph, nav)
                    BackupSection(backupVm, snackbar)
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing))
            }
        }
        composable(Routes.UPDATE) {
            val context = LocalContext.current
            val updateVm: UpdateViewModel = viewModel(factory = UpdateViewModel.factory(graph, context))
            LaunchedEffect(updateVm) { updateVm.load() }
            val owner = LocalLifecycleOwner.current
            DisposableEffect(owner, updateVm) {
                val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) updateVm.onResumed() }
                owner.lifecycle.addObserver(observer)
                onDispose { owner.lifecycle.removeObserver(observer) }
            }
            val state by updateVm.ui.collectAsState()
            UpdateScreen(
                state,
                onInstall = { updateVm.install() },
                onNotNow = { updateVm.notNow(); back() },
                onOpenInstallSettings = {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                    )
                },
                onBack = back,
            )
        }
        composable(Routes.SETTINGS_HOLIDAYS) {
            val holidaysVm: HolidaysViewModel = viewModel(factory = HolidaysViewModel.factory(graph))
            HolidaysScreen(holidaysVm, onBack = back)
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

private val LAST_CHECKED_FORMAT = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.UK)

/** The Updates section of Settings; a check that finds a newer version opens the Update screen. */
@Composable
private fun UpdatesSettings(graph: AppGraph, nav: NavHostController) {
    val updateVm: UpdateViewModel = viewModel(factory = UpdateViewModel.factory(graph, LocalContext.current))
    val status by updateVm.checkStatus.collectAsState()
    LaunchedEffect(status) {
        if (status == CheckStatus.FOUND) {
            updateVm.statusHandled()
            nav.navigate(Routes.UPDATE)
        }
    }
    val autoCheck by graph.updateStore.autoCheckFlow.collectAsState(graph.updateStore.autoCheck)
    val lastCheck by graph.updateStore.lastCheckFlow.collectAsState(graph.updateStore.lastCheckMs)
    val lastChecked = lastCheck.takeIf { it > 0 }?.let { LAST_CHECKED_FORMAT.format(Instant.ofEpochMilli(it).atZone(graph.zone)) }
    UpdateSettingsSection(
        version = BuildConfig.VERSION_NAME,
        lastChecked = lastChecked,
        autoCheck = autoCheck,
        status = status,
        onCheck = { updateVm.checkNow() },
        onAutoChange = { graph.setUpdateAutoCheck(it) },
    )
}
