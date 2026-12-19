package uk.wardy.shiftwake.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import uk.wardy.shiftwake.ring.RingService
import uk.wardy.shiftwake.ShiftWakeApp

/**
 * Entry point for the ALARM_FIRE broadcast (direct-boot aware, so a cache-restored alarm can fire
 * before first unlock). On fire it starts the ringing service and re-plans.
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_ALARM_FIRE) return
        val pending = goAsync()
        onFire(context, intent).invokeOnCompletion { pending?.finish() }
    }

    /**
     * Clears the snooze if this alarm is that snooze (before rescheduling, or the past snooze would be
     * re-registered), starts the ringing service, then re-plans.
     */
    internal fun onFire(context: Context, intent: Intent): Job {
        val graph = (context.applicationContext as ShiftWakeApp).graph
        val dateDay = intent.getLongExtra(AlarmScheduler.EXTRA_SHIFT_DATE, -1)
        val startSecond = intent.getIntExtra(AlarmScheduler.EXTRA_SHIFT_START_SECOND, -1)
        val count = intent.getIntExtra(AlarmScheduler.EXTRA_SNOOZE_COUNT, 0)
        Log.i(TAG, "Alarm fired: shiftDate=$dateDay")

        graph.snoozes.get()?.let {
            if (it.shiftDate.toEpochDay() == dateDay && it.shiftStart.toSecondOfDay() == startSecond) {
                graph.snoozes.clear()
            }
        }
        // Read the label now: the reschedule below replaces the cache entry with the next alarm.
        val label = PlannedCache(context).load()
            ?.takeIf { it.shiftDate.toEpochDay() == dateDay && it.shiftStart.toSecondOfDay() == startSecond }
            ?.label
        try {
            ContextCompat.startForegroundService(
                context, RingService.startIntent(context, dateDay, startSecond, count, label),
            )
        } catch (e: Exception) {
            Log.e(TAG, "Could not start ringing service", e)
        }
        return graph.requestReschedule(afterFire = true)
    }

    private companion object {
        const val TAG = "AlarmReceiver"
    }
}
