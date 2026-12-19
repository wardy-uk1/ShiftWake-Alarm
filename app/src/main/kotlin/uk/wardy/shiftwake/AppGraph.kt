package uk.wardy.shiftwake

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.UserManager
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.alarm.AlarmScheduler
import uk.wardy.shiftwake.alarm.FireId
import uk.wardy.shiftwake.alarm.NextAlarmNotifier
import uk.wardy.shiftwake.alarm.SnoozeStore
import uk.wardy.shiftwake.backup.BackupRestorer
import uk.wardy.shiftwake.backup.BackupWriter
import uk.wardy.shiftwake.backup.ClockBackupExecutor
import uk.wardy.shiftwake.backup.ClockBackupStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.importer.ColumnMapStore
import uk.wardy.shiftwake.importer.DataStoreColumnMaps
import uk.wardy.shiftwake.importer.ImportSources
import uk.wardy.shiftwake.data.ShiftWakeDb
import uk.wardy.shiftwake.ui.onboarding.SoundStore
import uk.wardy.shiftwake.ui.pay.PayPrefs
import uk.wardy.shiftwake.ui.theme.ThemeMode
import uk.wardy.shiftwake.update.Downloader
import uk.wardy.shiftwake.update.HttpGet
import uk.wardy.shiftwake.update.UpdateChecker
import uk.wardy.shiftwake.update.UpdateManager
import uk.wardy.shiftwake.update.UpdateNotifier
import uk.wardy.shiftwake.update.UpdateScheduler
import uk.wardy.shiftwake.update.UpdateStore
import uk.wardy.shiftwake.update.UrlConnectionHttpGet
import uk.wardy.shiftwake.widget.GlanceWidgetUpdater
import uk.wardy.shiftwake.widget.MidnightReceiver
import uk.wardy.shiftwake.widget.WidgetUpdater
import java.io.File
import java.time.Clock
import java.time.ZoneId

/** The "settings" preference for no alarms on holiday days. */
const val PREF_SKIP_HOLIDAYS = "skip_alarms_on_holidays"

/** The "settings" preference holding the Appearance choice (system, light or dark). */
const val PREF_THEME_MODE = "theme_mode"

/** Manual dependency graph; one instance is held by [ShiftWakeApp]. */
class AppGraph(
    private val context: Context,
    val clock: Clock = Clock.systemUTC(),
    val zone: ZoneId = ZoneId.of("Europe/London"),
    /** Overridable for tests; defaults to the real full-screen-intent permission. */
    private val fullScreenAllowedOverride: (() -> Boolean)? = null,
) {
    val db: ShiftWakeDb by lazy { ShiftWakeDb.create(context) }
    val repository: RotaRepository by lazy { RotaRepository(db) }
    /** Plain (credential-protected) prefs; the UI only runs after unlock. Holds the `onboarded` flag. */
    val settings: SharedPreferences by lazy { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    /** The pay settings (hourly rate and overtime) in [settings]. */
    val payPrefs: PayPrefs by lazy { PayPrefs(settings) }
    /** The "No alarms on holidays" setting (default on; on if the prefs cannot be read yet). */
    fun skipHolidays(): Boolean = try {
        settings.getBoolean(PREF_SKIP_HOLIDAYS, true)
    } catch (e: Exception) {
        true
    }

    /** Saves the "No alarms on holidays" setting and re-plans the alarm (and widget) straight away. */
    fun setSkipHolidays(value: Boolean): Job {
        settings.edit().putBoolean(PREF_SKIP_HOLIDAYS, value).apply()
        return requestReschedule()
    }

    /** Emits the "No alarms on holidays" setting now and after every change. */
    val skipHolidaysFlow: Flow<Boolean> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == PREF_SKIP_HOLIDAYS) trySend(skipHolidays())
        }
        trySend(skipHolidays())
        settings.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { settings.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /** The Appearance setting (default: follow the phone). */
    fun themeMode(): ThemeMode = try {
        ThemeMode.fromStored(settings.getString(PREF_THEME_MODE, null))
    } catch (e: Exception) {
        ThemeMode.SYSTEM
    }

    fun setThemeMode(mode: ThemeMode) {
        settings.edit().putString(PREF_THEME_MODE, mode.stored).apply()
    }

    /** Emits the Appearance setting now and after every change. */
    val themeModeFlow: Flow<ThemeMode> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == PREF_THEME_MODE) trySend(themeMode())
        }
        trySend(themeMode())
        settings.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { settings.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val importSources: ImportSources by lazy { ImportSources(context) }
    val columnMaps: ColumnMapStore by lazy {
        DataStoreColumnMaps(PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("import_columns") })
    }
    val sounds: SoundStore by lazy { SoundStore(context) }
    val snoozes: SnoozeStore by lazy { SnoozeStore(context) }
    val widgetUpdater: WidgetUpdater by lazy { GlanceWidgetUpdater(context) }
    private val notifier: NextAlarmNotifier by lazy { NextAlarmNotifier(context, zone) }
    val clockBackupStore: ClockBackupStore by lazy { ClockBackupStore(context) }
    /** The built-in Clock app backup alarm (rings 2 minutes after ShiftWake, only if ShiftWake couldn't). */
    val clockBackup: ClockBackupExecutor by lazy {
        ClockBackupExecutor(
            context, clockBackupStore, notifier, { scheduler.registered.value }, clock, zone,
            fullScreenAllowed = fullScreenAllowedOverride ?: ::fullScreenIntentAllowed,
        )
    }
    val backupWriter: BackupWriter by lazy {
        BackupWriter(db, sounds, settings, clockBackupStore, appVersionName(), clock)
    }

    /** After a restore it re-plans the alarm, then brings the Clock-app backup alarm into line. */
    val backupRestorer: BackupRestorer by lazy {
        BackupRestorer(db, sounds, settings, clockBackupStore, afterRestore = {
            requestReschedule().join()
            clockBackup.syncForeground()
            updateScheduler.sync(updateStore.autoCheck)
        })
    }

    // Updates: GitHub is the only thing the app ever talks to (see update/).
    val updateStore: UpdateStore by lazy { UpdateStore(settings) }
    /** The network for update checks; tests replace it. */
    @Volatile
    var updateHttp: HttpGet = UrlConnectionHttpGet()
    val updates: UpdateManager by lazy {
        UpdateManager(updateStore, UpdateChecker({ url, headers -> updateHttp.get(url, headers) }, BuildConfig.VERSION_NAME), UpdateNotifier(context), clock)
    }
    val updateScheduler: UpdateScheduler by lazy { UpdateScheduler(context) }
    val updatesDir: File get() = File(context.cacheDir, "updates")

    /** Saves the "Check automatically once a day" setting and queues or cancels the daily check. */
    fun setUpdateAutoCheck(value: Boolean) {
        updateStore.autoCheck = value
        updateScheduler.sync(value)
    }

    private fun appVersionName(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    } catch (e: Exception) {
        null
    } ?: "unknown"

    val scheduler: AlarmScheduler by lazy {
        AlarmScheduler(context, repository, snoozes, clock, zone, notifier, widget = widgetUpdater, skipHolidays = ::skipHolidays)
    }

    /** Before first unlock the database is expected to be unreadable, so a failed reschedule is not a fault. */
    private fun userUnlocked(): Boolean = try {
        context.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true
    } catch (e: Exception) {
        true
    }

    private fun fullScreenIntentAllowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
        context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Arms the midnight widget refresh, reschedules once now and again after every rota change. Call once from Application.onCreate. */
    fun start() {
        MidnightReceiver.arm(context, clock, zone)
        requestReschedule()
        appScope.launch { repository.changes.collect { requestReschedule() } }
        appScope.launch { sweepSounds() }
        appScope.launch(Dispatchers.IO) { startUpdates() }
    }

    /** Clears old downloaded APKs and queues the daily update check (skipped before first unlock). */
    private fun startUpdates() {
        if (!userUnlocked()) return
        try {
            Downloader.cleanOld(updatesDir)
            updateScheduler.sync(updateStore.autoCheck)
        } catch (e: Exception) {
            Log.w(TAG, "Update start-up skipped", e)
        }
    }

    /**
     * The single entry point for re-planning the alarm (the scheduler serialises concurrent calls).
     * If the database is unreadable (before first unlock) it falls back to the cached alarm.
     * [afterFire] first marks the alarm that just fired so it is not treated as missed. If re-planning after a
     * fire fails once the phone is unlocked and the cache restores nothing, a loud notification says so.
     */
    fun requestReschedule(afterFire: FireId? = null): Job = guarded {
        try {
            if (afterFire != null) scheduler.markFired(afterFire)
            scheduler.reschedule()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Reschedule failed; falling back to cache", e)
            val restored = scheduler.scheduleFromCache()
            if (afterFire != null && restored == null && userUnlocked()) {
                Log.e(TAG, "No next alarm could be set after a fire")
                notifier.showAlarmProblem(rescheduleFailed = true)
            }
        }
        try {
            clockBackup.syncBackground()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Backup sync failed", e)
        }
    }

    /** Deletes copied sound files no shift type uses. Skipped while the database is unreadable (before unlock). */
    private suspend fun sweepSounds() {
        try {
            val used = repository.observeShiftTypes().first().mapNotNull { it.ringtoneUri }.toSet()
            sounds.sweepUnused(used)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sound sweep skipped", e)
        }
    }

    /** Locked boot: no database access, only the device-protected cache. */
    fun requestRestoreFromCache(): Job = guarded { scheduler.scheduleFromCache() }

    private fun guarded(block: suspend () -> Unit): Job = appScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Alarm request failed", e)
        }
    }

    private companion object {
        const val TAG = "AppGraph"
    }
}
