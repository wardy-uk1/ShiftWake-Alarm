package uk.wardy.shiftwake.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.Job
import uk.wardy.shiftwake.ShiftWakeApp

/** Re-plans the alarm after boot, time/time-zone changes, app updates and exact-alarm permission changes. */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED) {
            Log.w(TAG, "Ignored unexpected ${intent.action}")
            return
        }
        handle(context, intent, goAsync())
    }

    internal fun handle(context: Context, intent: Intent, pending: PendingResult?): Job {
        if (intent.action !in HANDLED) {
            Log.w(TAG, "Ignored unexpected ${intent.action}")
            pending?.finish()
            return Job().apply { complete() }
        }
        Log.i(TAG, "Received ${intent.action}")
        val graph = (context.applicationContext as ShiftWakeApp).graph
        // Before first unlock the database is unreadable: restore from the device-protected cache only.
        val job = if (intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            graph.requestRestoreFromCache()
        } else {
            graph.requestReschedule()
        }
        job.invokeOnCompletion { pending?.finish() }
        return job
    }

    private companion object {
        const val TAG = "SystemEventsReceiver"

        /** The manifest's intent-filter actions; anything else (the receiver is exported) is ignored. */
        val HANDLED = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
