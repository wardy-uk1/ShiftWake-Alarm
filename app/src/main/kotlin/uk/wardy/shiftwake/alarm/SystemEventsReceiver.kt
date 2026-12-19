package uk.wardy.shiftwake.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.ShiftWakeApp

/** Re-plans the alarm after boot, time/time-zone changes and app updates (AlarmManager forgets alarms on reboot). */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        handle(context, intent, goAsync())
    }

    internal fun handle(context: Context, intent: Intent, pending: PendingResult?): Job {
        Log.i(TAG, "Received ${intent.action}")
        val app = context.applicationContext as ShiftWakeApp
        if (intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            // Credential-protected storage (the database) is not readable yet: restore from the cache only.
            return scope.launch {
                try {
                    app.graph.scheduler.scheduleFromCache()
                } catch (e: Exception) {
                    Log.e(TAG, "Restore from cache failed", e)
                } finally {
                    pending?.finish()
                }
            }
        }
        return rescheduleAsync(app, pending)
    }

    companion object {
        private const val TAG = "SystemEventsReceiver"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        fun rescheduleAsync(app: ShiftWakeApp, pending: BroadcastReceiver.PendingResult?): Job = scope.launch {
            try {
                app.graph.scheduler.reschedule()
            } catch (e: Exception) {
                Log.e(TAG, "Reschedule failed", e)
            } finally {
                pending?.finish()
            }
        }
    }
}
