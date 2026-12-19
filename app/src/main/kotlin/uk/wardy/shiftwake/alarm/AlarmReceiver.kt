package uk.wardy.shiftwake.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import uk.wardy.shiftwake.ShiftWakeApp

/**
 * Entry point for the ALARM_FIRE broadcast. For now it only re-plans; Task 5 replaces [onFire] with
 * starting the ringing service.
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_ALARM_FIRE) return
        onFire(context, intent)
    }

    /** Hook for Task 5: start the ringing service using the intent's shift identity and snooze count. */
    private fun onFire(context: Context, intent: Intent) {
        Log.i(TAG, "Alarm fired: shiftDate=${intent.getLongExtra(AlarmScheduler.EXTRA_SHIFT_DATE, -1)}")
        SystemEventsReceiver.rescheduleAsync(context.applicationContext as ShiftWakeApp, goAsync())
    }

    private companion object {
        const val TAG = "AlarmReceiver"
    }
}
