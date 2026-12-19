package uk.wardy.shiftwake

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.alarm.AlarmScheduler
import uk.wardy.shiftwake.alarm.NextAlarmNotifier
import uk.wardy.shiftwake.alarm.SnoozeStore
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import java.time.Clock
import java.time.ZoneId

/** Manual dependency graph; one instance is held by [ShiftWakeApp]. */
class AppGraph(private val context: Context) {
    val clock: Clock = Clock.systemUTC()
    val zone: ZoneId = ZoneId.of("Europe/London")

    val db: ShiftWakeDb by lazy { ShiftWakeDb.create(context) }
    val repository: RotaRepository by lazy { RotaRepository(db) }
    val snoozes: SnoozeStore by lazy { SnoozeStore(context) }
    val scheduler: AlarmScheduler by lazy {
        AlarmScheduler(context, repository, snoozes, clock, zone, NextAlarmNotifier(context))
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Reschedules once now and again after every rota change. Call once from Application.onCreate. */
    fun start() {
        appScope.launch { safeReschedule() }
        appScope.launch { repository.changes.collect { safeReschedule() } }
    }

    private suspend fun safeReschedule() {
        try {
            scheduler.reschedule()
        } catch (e: Exception) {
            Log.e("AppGraph", "Reschedule failed", e)
        }
    }
}
