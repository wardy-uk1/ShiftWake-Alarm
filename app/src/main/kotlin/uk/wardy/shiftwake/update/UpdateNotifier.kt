package uk.wardy.shiftwake.update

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
import uk.wardy.shiftwake.R

/** The "update available" notification (own "updates" channel, default importance) and the install result notices. */
class UpdateNotifier(private val context: Context) {
    /** Returns true if the notification was posted. */
    fun notifyAvailable(version: String): Boolean =
        post(
            AVAILABLE_ID, "ShiftWake $version is available", "Tap to see what's new",
            Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_UPDATE, true), requestCode = 10,
        )

    /** The system wanted the user's confirmation but gave no screen to show: tap to open the Update screen. */
    fun notifyFinishInstall(version: String) {
        post(
            RESULT_ID, "Tap to finish installing ShiftWake $version", "Open the update to continue",
            Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_UPDATE, true), requestCode = 10,
        )
    }

    fun notifyInstallFailed(reason: String) {
        post(RESULT_ID, "ShiftWake wasn't updated", reason, Intent(context, MainActivity::class.java), requestCode = 11)
    }

    fun notifyInstalled() {
        post(RESULT_ID, "ShiftWake is up to date", "The new version is installed.", Intent(context, MainActivity::class.java), requestCode = 11)
    }

    fun clearAvailable() {
        NotificationManagerCompat.from(context).cancel(AVAILABLE_ID)
    }

    private fun post(id: Int, title: String, text: String, target: Intent, requestCode: Int): Boolean {
        if (!canPost()) return false
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, requestCode, target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_shiftwake)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(id, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun canPost() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val CHANNEL_ID = "updates"
        const val EXTRA_OPEN_UPDATE = "open_update"
        private const val AVAILABLE_ID = 1010
        private const val RESULT_ID = 1011
    }
}
