package uk.wardy.shiftwake.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.Job
import uk.wardy.shiftwake.ShiftWakeApp

/**
 * Entry point for the ALARM_FIRE broadcast (direct-boot aware, so a cache-restored alarm can fire
 * before first unlock). For now it only re-plans; Task 5 extends [onFire] to start the ringing service.
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_ALARM_FIRE) return
        val pending = goAsync()
        onFire(context, intent).invokeOnCompletion { pending?.finish() }
    }

    /** Hook for Task 5: start the ringing service using the intent's shift identity and snooze count. */
    internal fun onFire(context: Context, intent: Intent): Job {
        Log.i(TAG, "Alarm fired: shiftDate=${intent.getLongExtra(AlarmScheduler.EXTRA_SHIFT_DATE, -1)}")
        val graph = (context.applicationContext as ShiftWakeApp).graph
        return graph.requestReschedule(afterFire = true)
    }

    private companion object {
        const val TAG = "AlarmReceiver"
    }
}
