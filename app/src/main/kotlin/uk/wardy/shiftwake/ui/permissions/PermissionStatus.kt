package uk.wardy.shiftwake.ui.permissions

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

enum class Perm { EXACT_ALARM, FULL_SCREEN, NOTIFICATIONS, BATTERY }

/** Plain-English reason shown under each permission. */
fun Perm.reason(): String = when (this) {
    Perm.EXACT_ALARM -> "So alarms go off at the exact minute."
    Perm.FULL_SCREEN -> "So the alarm screen shows over your lock screen."
    Perm.NOTIFICATIONS -> "So you see your next alarm and any warnings."
    Perm.BATTERY -> "So the phone doesn't put ShiftWake to sleep."
}

fun Perm.title(): String = when (this) {
    Perm.EXACT_ALARM -> "Exact alarms"
    Perm.FULL_SCREEN -> "Full-screen alarm"
    Perm.NOTIFICATIONS -> "Notifications"
    Perm.BATTERY -> "Battery"
}

/** True means granted. Permissions that don't apply on this API level count as granted. */
fun permissionStatus(context: Context): Map<Perm, Boolean> {
    val exact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    } else {
        true
    }
    val fullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
    } else {
        true
    }
    val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val battery = context.getSystemService(PowerManager::class.java)
        .isIgnoringBatteryOptimizations(context.packageName)
    return mapOf(
        Perm.EXACT_ALARM to exact,
        Perm.FULL_SCREEN to fullScreen,
        Perm.NOTIFICATIONS to notifications,
        Perm.BATTERY to battery,
    )
}

/** The system settings page where the user can fix [p]. Each action is guarded by API level. */
fun settingsIntent(context: Context, p: Perm): Intent {
    val packageUri = Uri.parse("package:${context.packageName}")
    val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
    return when (p) {
        Perm.EXACT_ALARM ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
            } else {
                appDetails
            }
        Perm.FULL_SCREEN ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri)
            } else {
                appDetails
            }
        Perm.NOTIFICATIONS ->
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        Perm.BATTERY ->
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)
    }
}
