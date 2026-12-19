package uk.wardy.shiftwake.alarm

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import uk.wardy.shiftwake.MainActivity
import uk.wardy.shiftwake.R
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Shows (or removes) a quiet ongoing notification such as "Next: Early Sat 04:15". */
class NextAlarmNotifier(
    private val context: Context,
    private val zone: ZoneId = ZoneId.of("Europe/London"),
) {
    private val dayTime = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.UK)
    private val timeOnly = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

    fun text(alarm: CachedAlarm): String {
        val at = alarm.triggerAt.atZone(zone)
        return if (alarm.snoozeCount > 0) "Snoozed: ${alarm.label} ${at.format(timeOnly)}"
        else "Next: ${alarm.label} ${at.format(dayTime)}"
    }

    fun show(alarm: CachedAlarm?) {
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
            .setSmallIcon(R.drawable.ic_stat_shiftwake)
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

    /**
     * A loud notification. By default: no alarm can be registered until exact alarms are allowed again.
     * With [rescheduleFailed]: the next alarm couldn't be planned after one rang (the app must be opened).
     */
    fun showAlarmProblem(rescheduleFailed: Boolean = false) {
        if (!canPostNotifications()) return
        val channel = NotificationChannel(PROBLEM_CHANNEL_ID, "Alarm problems", NotificationManager.IMPORTANCE_HIGH)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val target = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !rescheduleFailed) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
        } else {
            Intent(context, MainActivity::class.java)
        }
        val open = PendingIntent.getActivity(
            context, 1, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, PROBLEM_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_shiftwake)
            .setContentTitle(if (rescheduleFailed) "Alarms may be OFF" else "Alarms are OFF")
            .setContentText(if (rescheduleFailed) "Open ShiftWake" else "Allow Alarms & reminders for ShiftWake")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(PROBLEM_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    /** A silent nudge: Android only lets the visible app set the Clock-app backup alarm. */
    fun showBackupPrompt(update: Boolean = false) {
        if (!canPostNotifications()) return
        ensureChannel()
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_shiftwake)
            .setContentTitle(if (update) "Tap to update your backup alarm in Clock" else "Tap to set your backup alarm in Clock")
            .setSilent(true)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(BACKUP_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    fun clearBackupPrompt() {
        NotificationManagerCompat.from(context).cancel(BACKUP_NOTIFICATION_ID)
    }

    fun clearAlarmProblem() {
        NotificationManagerCompat.from(context).cancel(PROBLEM_NOTIFICATION_ID)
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
        const val PROBLEM_CHANNEL_ID = "alarm_problem"
        private const val PROBLEM_NOTIFICATION_ID = 1002
        private const val NOTIFICATION_ID = 1001
        const val BACKUP_NOTIFICATION_ID = 1003
    }
}
