package uk.wardy.shiftwake.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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

    /** Re-arms, re-plans and redraws; [pending] is finished only once all of that is done (or has failed). */
    internal fun handle(context: Context, pending: PendingResult?): Job {
        val graph = (context.applicationContext as ShiftWakeApp).graph
        return scope.launch {
            try {
                arm(context, graph.clock, graph.zone)
                graph.requestReschedule().join()
                graph.widgetUpdater.update().join()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Midnight refresh failed", e)
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        private const val REQUEST_CODE = 2
        private const val TAG = "MidnightReceiver"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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
