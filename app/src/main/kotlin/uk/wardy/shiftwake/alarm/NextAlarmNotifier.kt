package uk.wardy.shiftwake.alarm

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import uk.wardy.shiftwake.MainActivity
import uk.wardy.shiftwake.core.alarm.PlannedAlarm
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Shows (or removes) a quiet ongoing notification such as "Next: Early Sat 04:15". */
class NextAlarmNotifier(private val context: Context) {
    private val formatter = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.UK)

    fun text(alarm: PlannedAlarm): String = "Next: ${alarm.shift.type.name} ${alarm.triggerAt.format(formatter)}"

    fun show(alarm: PlannedAlarm?) {
        val manager = NotificationManagerCompat.from(context)
        if (alarm == null) {
            manager.cancel(NOTIFICATION_ID)
            return
        }
        if (!canPostNotifications()) return
        ensureChannel()
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(text(alarm))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .build()
        // Permission was checked above; a revoked-at-runtime race must not crash the scheduler.
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun canPostNotifications() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Next alarm", NotificationManager.IMPORTANCE_LOW)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "next_alarm"
        private const val NOTIFICATION_ID = 1001
    }
}
