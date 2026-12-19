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
) {
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    /**
     * Registers the earlier of the pending snooze and the next shift alarm (cancelling if there is none),
     * caches exactly what was registered, and returns it.
     */
    suspend fun reschedule(): CachedAlarm? {
        val now = clock.instant()
        val resolver = repo.currentResolver()
        val planned = nextAlarm(resolver, now.atZone(zone), zone)
        val snooze = snoozes.get()
        // A snooze already in the past (phone was off) still rings, almost immediately.
        val snoozeAt = snooze?.let { maxOf(it.at, now.plusSeconds(MISSED_SNOOZE_DELAY_SECONDS)) }
        val plannedAt = planned?.triggerAt?.toInstant()

        val chosen = when {
            snooze != null && snoozeAt != null && (plannedAt == null || snoozeAt <= plannedAt) -> {
                val name = resolver.resolveDay(snooze.shiftDate).shifts
                    .firstOrNull { it.start == snooze.shiftStart }?.type?.name ?: "Shift"
                CachedAlarm(snoozeAt, snooze.shiftDate, snooze.shiftStart, snooze.snoozeCount, name)
            }
            planned != null ->
                CachedAlarm(plannedAt!!, planned.shift.date, planned.shift.start, 0, planned.shift.type.name)
            else -> null
        }
        if (chosen != null) register(chosen) else cancel()
        cache.save(chosen)
        notifier?.show(chosen)
        return chosen
    }

    /**
     * Restores the cached alarm without touching the database (used before first unlock after boot).
     * A cached alarm that passed within the last two hours rings in 5 seconds; older ones are ignored.
     */
    fun scheduleFromCache() {
        val cached = cache.load() ?: return
        val now = clock.instant()
        val at = when {
            cached.triggerAt.isAfter(now) -> cached.triggerAt
            cached.triggerAt.isAfter(now.minus(MISSED_WINDOW)) -> now.plusSeconds(MISSED_SNOOZE_DELAY_SECONDS)
            else -> return
        }
        register(cached.copy(triggerAt = at))
    }

    private fun register(alarm: CachedAlarm) {
        val fire = fireIntent(alarm.shiftDate, alarm.shiftStart, alarm.snoozeCount)
        val show = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        try {
            alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.triggerAt.toEpochMilli(), show), fire)
            Log.i(TAG, "Alarm set for ${alarm.triggerAt} (shift ${alarm.shiftDate} ${alarm.shiftStart}, snooze ${alarm.snoozeCount})")
        } catch (e: SecurityException) {
            Log.e(TAG, "Exact alarms not permitted; alarm NOT scheduled", e)
        }
    }

    private fun cancel() {
        alarmManager.cancel(fireIntent(LocalDate.EPOCH, LocalTime.MIDNIGHT, 0))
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
