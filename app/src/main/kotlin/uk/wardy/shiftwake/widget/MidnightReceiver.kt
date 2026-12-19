package uk.wardy.shiftwake.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.Job
import uk.wardy.shiftwake.ShiftWakeApp
import java.time.Clock
import java.time.LocalTime
import java.time.ZoneId

/**
 * Fires shortly after local midnight so the widget's "Tomorrow" line rolls over. It re-plans the alarm
 * (which also redraws the widget) and re-arms itself for the next 00:01.
 */
class MidnightReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        handle(context, goAsync())
    }

    internal fun handle(context: Context, pending: PendingResult?): Job {
        val graph = (context.applicationContext as ShiftWakeApp).graph
        arm(context, graph.clock, graph.zone)
        val job = graph.requestReschedule()
        job.invokeOnCompletion { pending?.finish() }
        return job
    }

    companion object {
        private const val REQUEST_CODE = 2
        private const val TAG = "MidnightReceiver"

        /** Registers one inexact alarm for the next 00:01 in [zone], replacing any earlier one. */
        fun arm(context: Context, clock: Clock, zone: ZoneId) {
            val now = clock.instant().atZone(zone)
            val next = now.toLocalDate().plusDays(1).atTime(LocalTime.of(0, 1)).atZone(zone)
            val intent = Intent(context, MidnightReceiver::class.java).setComponent(ComponentName(context, MidnightReceiver::class.java))
            val pending = PendingIntent.getBroadcast(
                context, REQUEST_CODE, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                .set(AlarmManager.RTC, next.toInstant().toEpochMilli(), pending)
            Log.i(TAG, "Midnight refresh armed for $next")
        }
    }
}
