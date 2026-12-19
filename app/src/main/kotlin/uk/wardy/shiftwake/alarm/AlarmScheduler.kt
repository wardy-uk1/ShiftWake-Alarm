package uk.wardy.shiftwake.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import uk.wardy.shiftwake.MainActivity
import uk.wardy.shiftwake.core.alarm.nextAlarm
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.widget.WidgetUpdater
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Keeps exactly one alarm registered with AlarmManager: the earlier of the pending snooze and the next
 * shift alarm. A single request code means every [reschedule] replaces the previous registration.
 */
class AlarmScheduler(
    private val context: Context,
    private val repo: RotaRepository,
    private val snoozes: SnoozeStore,
    private val clock: Clock,
    private val zone: ZoneId,
    private val notifier: NextAlarmNotifier? = null,
    private val cache: PlannedCache = PlannedCache(context),
    private val widget: WidgetUpdater = WidgetUpdater.None,
    /** Whether holiday days have no alarms; read on every reschedule. Must be cheap and safe before unlock. */
    private val skipHolidays: () -> Boolean = { true },
) {
    private val mutex = Mutex()
    // Seeded from the cache (unfired entries only) so a cold start shows the last registered alarm.
    private val _registered = MutableStateFlow<CachedAlarm?>(cache.load()?.takeIf { !it.fired })
    private val _settled = MutableStateFlow(false)

    /** False until the first reschedule or cache restore has finished in this process. */
    val settled: StateFlow<Boolean> = _settled.asStateFlow()

    /** The alarm currently registered with AlarmManager (null if none); updated by every registration or clear. */
    val registered: StateFlow<CachedAlarm?> = _registered.asStateFlow()
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    /**
     * Registers the earliest of the pending snooze, an unfired alarm missed within the last two hours,
     * and the next shift alarm (cancelling if there is none), caches exactly what was registered and
     * returns it. If exact alarms are not permitted nothing is registered, the cache is cleared and a
     * prominent "Alarms are OFF" notification is shown. Calls are serialised.
     */
    suspend fun reschedule(): CachedAlarm? = mutex.withLock {
        val now = clock.instant()
        val resolver = repo.currentResolver()
        val skip = try {
            skipHolidays()
        } catch (e: Exception) {
            true // prefs unreadable (before first unlock): the safe default
        }
        val planned = nextAlarm(resolver, now.atZone(zone), zone, skipHolidays = skip)
        val soon = now.plusSeconds(MISSED_SNOOZE_DELAY_SECONDS)

        val candidates = buildList {
            // A snooze already in the past (phone was off) still rings, almost immediately.
            snoozes.get()?.let { s ->
                val name = resolver.resolveDay(s.shiftDate).shifts
                    .firstOrNull { it.start == s.shiftStart }?.type?.name ?: "Shift"
                add(CachedAlarm(maxOf(s.at, soon), s.shiftDate, s.shiftStart, s.snoozeCount, name))
            }
            // An alarm that was due within the last two hours but never fired (phone off) still rings.
            // A catch-up already registered keeps its trigger time, so back-to-back reschedules agree.
            cache.load()?.let { c ->
                val nowHoliday = skip && resolver.resolveDay(c.shiftDate).holiday != null
                if (!nowHoliday && !c.fired && !c.originalTriggerAt.isAfter(now) && c.originalTriggerAt.isAfter(now.minus(MISSED_WINDOW))) {
                    add(c.copy(triggerAt = if (c.triggerAt.isAfter(now)) c.triggerAt else soon))
                }
            }
            planned?.let {
                add(CachedAlarm(it.triggerAt.toInstant(), it.shift.date, it.shift.start, 0, it.shift.type.name))
            }
        }
        val chosen = candidates.minByOrNull { it.triggerAt }

        var result: CachedAlarm? = null
        if (chosen == null) {
            cancel()
            notifier?.clearAlarmProblem()
        } else if (canScheduleExact() && register(chosen)) {
            result = chosen
            notifier?.clearAlarmProblem()
        } else {
            Log.e(TAG, "Exact alarms not permitted; alarm NOT scheduled")
            cancel()
            notifier?.showAlarmProblem()
        }
        cache.save(result)
        _registered.value = result
        notifier?.show(result)
        _settled.value = true
        widget.update()
        result
    }

    /**
     * Registers [snooze] and caches it as the planned alarm without any database access, so snoozing works
     * before first unlock. Serialised with [reschedule].
     */
    suspend fun registerSnooze(snooze: Snooze, label: String) {
        mutex.withLock {
            val alarm = CachedAlarm(snooze.at, snooze.shiftDate, snooze.shiftStart, snooze.snoozeCount, label)
            if (canScheduleExact() && register(alarm)) {
                cache.save(alarm)
                _registered.value = alarm
                notifier?.show(alarm)
                _settled.value = true
                widget.update()
            }
        }
    }

    /** Marks the cached alarm as fired so no later reschedule treats it as missed. */
    suspend fun markFired() = mutex.withLock {
        cache.load()?.let { cache.save(it.copy(fired = true)) }
        // A fired alarm is no longer held by AlarmManager, so it must not linger as "registered" (or on the widget).
        _registered.value = null
        widget.update()
    }

    /**
     * Restores the cached alarm without touching the database (used before first unlock after boot).
     * A cached alarm that passed within the last two hours rings in 5 seconds unless it already fired;
     * older ones are ignored.
     */
    fun scheduleFromCache() {
        var restored: CachedAlarm? = null
        try {
            restored = restoreFromCache()
        } finally {
            _registered.value = restored
            _settled.value = true
            widget.update()
        }
    }

    /** Registers the cached alarm if still relevant; returns what was actually registered (null if nothing). */
    private fun restoreFromCache(): CachedAlarm? {
        val cached = cache.load() ?: return null
        val now = clock.instant()
        val at = when {
            cached.triggerAt.isAfter(now) -> cached.triggerAt
            !cached.fired && cached.originalTriggerAt.isAfter(now.minus(MISSED_WINDOW)) ->
                now.plusSeconds(MISSED_SNOOZE_DELAY_SECONDS)
            else -> return null
        }
        val alarm = cached.copy(triggerAt = at)
        return alarm.takeIf { register(it) }
    }

    private fun register(alarm: CachedAlarm): Boolean {
        val fire = fireIntent(alarm.shiftDate, alarm.shiftStart, alarm.snoozeCount)
        val show = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        try {
            alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.triggerAt.toEpochMilli(), show), fire)
            Log.i(TAG, "Alarm set for ${alarm.triggerAt} (shift ${alarm.shiftDate} ${alarm.shiftStart}, snooze ${alarm.snoozeCount})")
            return true
        } catch (e: SecurityException) {
            Log.e(TAG, "setAlarmClock refused", e)
            return false
        }
    }

    private fun cancel() {
        alarmManager.cancel(fireIntent(LocalDate.ofEpochDay(0), LocalTime.MIDNIGHT, 0))
        Log.i(TAG, "No upcoming alarm; cancelled")
    }

    private fun fireIntent(shiftDate: LocalDate, shiftStart: LocalTime, snoozeCount: Int): PendingIntent {
        val intent = Intent(ACTION_ALARM_FIRE)
            .setComponent(ComponentName(context, AlarmReceiver::class.java))
            .putExtra(EXTRA_SHIFT_DATE, shiftDate.toEpochDay())
            .putExtra(EXTRA_SHIFT_START_SECOND, shiftStart.toSecondOfDay())
            .putExtra(EXTRA_SNOOZE_COUNT, snoozeCount)
        return PendingIntent.getBroadcast(
            context, REQUEST_CODE, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_ALARM_FIRE = "uk.wardy.shiftwake.ALARM_FIRE"
        const val EXTRA_SHIFT_DATE = "shiftDate"
        const val EXTRA_SHIFT_START_SECOND = "shiftStartSecond"
        const val EXTRA_SNOOZE_COUNT = "snoozeCount"
        private const val REQUEST_CODE = 1
        private const val MISSED_SNOOZE_DELAY_SECONDS = 5L
        private val MISSED_WINDOW = Duration.ofHours(2)
        private const val TAG = "AlarmScheduler"
    }
}
