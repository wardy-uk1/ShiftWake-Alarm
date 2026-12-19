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
     * First marks the alarm fired in the cache, synchronously (so a start-up reschedule racing this fire can't
     * re-register it as a missed alarm), and ignores a duplicate fire of an alarm that already rang. Then clears
     * the snooze if this alarm is that snooze (before rescheduling, or the past snooze would be re-registered),
     * starts the ringing service and re-plans.
     */
    internal fun onFire(context: Context, intent: Intent): Job {
        val graph = (context.applicationContext as ShiftWakeApp).graph
        val dateDay = intent.getLongExtra(AlarmScheduler.EXTRA_SHIFT_DATE, -1)
        val startSecond = intent.getIntExtra(AlarmScheduler.EXTRA_SHIFT_START_SECOND, -1)
        val count = intent.getIntExtra(AlarmScheduler.EXTRA_SNOOZE_COUNT, 0)
        val id = FireId(dateDay, startSecond, count)
        Log.i(TAG, "Alarm fired: shiftDate=$dateDay")

        // A corrupt cache must never stop the alarm ringing: on any failure, ring anyway.
        val claim = try {
            graph.scheduler.claimFire(id)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't read the alarm cache; ringing anyway", e)
            AlarmScheduler.FireClaim(duplicate = false, label = null)
        }
        if (claim.duplicate) {
            Log.w(TAG, "This alarm already rang; not ringing again")
            return graph.requestReschedule()
        }
        runCatching { graph.snoozes.get() }.getOrNull()?.let {
            if (it.shiftDate.toEpochDay() == dateDay && it.shiftStart.toSecondOfDay() == startSecond) {
                graph.snoozes.clear()
            }
        }
        try {
            ContextCompat.startForegroundService(
                context, RingService.startIntent(context, dateDay, startSecond, count, claim.label),
            )
        } catch (e: Exception) {
            Log.e(TAG, "Could not start ringing service", e)
        }
        return graph.requestReschedule(afterFire = id)
    }

    private companion object {
        const val TAG = "AlarmReceiver"
    }
}
