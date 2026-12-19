package uk.wardy.shiftwake.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The PackageInstaller session calls, as a seam for tests. */
interface InstallSessions {
    fun create(size: Long, version: String): Int
    fun write(id: Int, apk: File)
    fun commit(id: Int)
    fun abandon(id: Int)
}

class PackageInstallerSessions(private val context: Context) : InstallSessions {
    private val installer get() = context.packageManager.packageInstaller

    override fun create(size: Long, version: String): Int {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(size)
        return installer.createSession(params).also { pendingVersion = version }
    }

    private var pendingVersion = ""

    override fun write(id: Int, apk: File) {
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("ShiftWake.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
        }
    }

    override fun commit(id: Int) {
        // The system adds the status extras, so the PendingIntent must be mutable (and explicit).
        val result = PendingIntent.getBroadcast(
            context, id,
            Intent(context, InstallResultReceiver::class.java).putExtra(InstallResultReceiver.EXTRA_VERSION, pendingVersion),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        installer.openSession(id).use { it.commit(result.intentSender) }
    }

    override fun abandon(id: Int) = installer.abandonSession(id)
}

/**
 * Installs a verified APK with a PackageInstaller session; the result comes back to [InstallResultReceiver].
 * The copy (up to 200 MB) runs on [dispatcher], never on the main thread. Android always asks the user to confirm.
 */
class ApkInstaller(private val sessions: InstallSessions, private val dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    constructor(context: Context) : this(PackageInstallerSessions(context))

    /** Throws [UpdateException] if the session can't be started; a half-made session is abandoned. */
    suspend fun install(apk: File, version: String) = withContext(dispatcher) {
        var id = -1
        try {
            id = sessions.create(apk.length(), version)
            sessions.write(id, apk)
            sessions.commit(id)
        } catch (e: Exception) {
            Log.w("ApkInstaller", "Install session failed", e)
            if (id >= 0) {
                try {
                    sessions.abandon(id)
                } catch (_: Exception) {
                }
            }
            throw UpdateException("Couldn't start the install. Try again.", e)
        }
    }
}

/** Gets the install outcome: asks for the user's confirmation when the system needs it, and reports failure or success. */
class InstallResultReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_VERSION = "version"
    }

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
                val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
                if (confirm == null) {
                    notifier.notifyFinishInstall(version)
                } else {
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
