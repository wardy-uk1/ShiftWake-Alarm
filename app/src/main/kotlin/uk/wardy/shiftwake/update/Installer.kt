package uk.wardy.shiftwake.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import java.io.File

/** Installs a verified APK with a PackageInstaller session; the result comes back to [InstallResultReceiver]. */
class ApkInstaller(private val context: Context) {
    /** Throws [UpdateException] if the session can't be started. */
    fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        try {
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("ShiftWake.apk", 0, apk.length()).use { out ->
                        input.copyTo(out)
                        session.fsync(out)
                    }
                }
                // The system adds the status extras, so the PendingIntent must be mutable (and explicit).
                val result = PendingIntent.getBroadcast(
                    context, id, Intent(context, InstallResultReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(result.intentSender)
            }
        } catch (e: Exception) {
            Log.w("ApkInstaller", "Install session failed", e)
            throw UpdateException("Couldn't start the install. Try again.", e)
        }
    }
}

/** Gets the install outcome: asks for the user's confirmation when the system needs it, and reports failure or success. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val notifier = UpdateNotifier(context)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    try {
                        context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) {
                        Log.w("InstallResult", "Couldn't open the install confirmation", e)
                        notifier.notifyInstallFailed("Open ShiftWake and try the update again.")
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> notifier.notifyInstalled()
            PackageInstaller.STATUS_FAILURE_ABORTED -> notifier.notifyInstallFailed("The install was cancelled.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> notifier.notifyInstallFailed("There isn't enough space on the phone.")
            else -> notifier.notifyInstallFailed("Android couldn't install the update. Try again later.")
        }
    }
}
