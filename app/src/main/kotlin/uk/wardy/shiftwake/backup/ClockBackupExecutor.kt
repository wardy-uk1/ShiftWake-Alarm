package uk.wardy.shiftwake.backup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.util.Log
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.alarm.NextAlarmNotifier
import java.time.Clock
import java.time.ZoneId

/**
 * Applies [ClockBackup] plans. Setting and dismissing Clock alarms are activity intents, which Android blocks
 * from the background, so only the foreground paths ([syncForeground], [dismissForRing], [setEnabled]) start them;
 * [syncBackground] just nudges the user with a notification when a change is needed.
 */
class ClockBackupExecutor(
    private val context: Context,
    private val store: ClockBackupStore,
    private val notifier: NextAlarmNotifier,
    private val registered: () -> CachedAlarm?,
    private val clock: Clock,
    private val zone: ZoneId,
    /** False when the full-screen-intent permission is denied (a ring may then show only as a heads-up). */
    private val fullScreenAllowed: () -> Boolean = { true },
) {
    private val lock = Any()

    /** True while MainActivity is resumed; background syncs then leave the work to it. */
    @Volatile var uiVisible = false

    fun enabled(): Boolean = store.enabled
    fun unsupported(): Boolean = store.unsupported

    /** Foreground: make the Clock app match the registered alarm. */
    fun syncForeground() {
        synchronized(lock) {
            run(plan(), latchUnsupported = true)
            notifier.clearBackupPrompt()
        }
    }

    /** From a receiver: never starts an activity. Prompts the user whenever the plan has something to do. */
    fun syncBackground() {
        synchronized(lock) {
            armCheck()
            if (uiVisible) return
            val ops = plan()
            val hasSet = ops.any { it is BackupOp.Set }
            val hasDismiss = ops.any { it is BackupOp.Dismiss }
            if (hasSet || hasDismiss) notifier.showBackupPrompt(update = !hasSet) else notifier.clearBackupPrompt()
        }
    }

    /**
     * ShiftWake is ringing or the user acted on it: its backup is no longer needed. The record is cleared only
     * if the Clock app accepted the dismiss; a failure here never marks the Clock app unsupported.
     */
    fun dismissForRing() {
        synchronized(lock) {
            val record = store.record ?: return
            if (store.unsupported || run(listOf(BackupOp.Dismiss(record.label)), latchUnsupported = false)) {
                store.record = null
            }
        }
    }

    /** The settings switch changed (from the UI). Turning it off dismisses any pending backup. */
    fun setEnabled(value: Boolean) {
        synchronized(lock) {
            store.enabled = value
            store.unsupported = false
            syncForeground()
            armCheck()
        }
    }

    private fun plan(): List<BackupOp> {
        val now = clock.instant()
        store.record?.let { if (!it.instant.isAfter(now)) store.record = null } // already rang or passed
        if (store.unsupported) return emptyList()
        return ClockBackup.plan(registered(), now, zone, store.record, store.enabled, fullScreenAllowed())
    }

    /** Starts the intents in order; returns false (and stops) if the Clock app can't take one. */
    private fun run(ops: List<BackupOp>, latchUnsupported: Boolean): Boolean {
        for (op in ops) {
            val intent = when (op) {
                is BackupOp.Set -> Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, op.hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, op.minute)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, op.label)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .putExtra(AlarmClock.EXTRA_VIBRATE, true)
                is BackupOp.Dismiss -> Intent(AlarmClock.ACTION_DISMISS_ALARM)
                    .putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_LABEL)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, op.label)
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No Clock app handles ${intent.action}", e)
                if (latchUnsupported && op is BackupOp.Set) store.unsupported = true
                return false
            } catch (e: SecurityException) {
                Log.w(TAG, "Clock app refused ${intent.action}", e)
                if (latchUnsupported && op is BackupOp.Set) store.unsupported = true
                return false
            }
            store.record = when (op) {
                is BackupOp.Set -> BackupRecord(op.label, op.hour, op.minute, op.instant)
                is BackupOp.Dismiss -> null
            }
        }
        return true
    }

    /** Inexact alarm 23 h before the next alarm, so a far-off alarm gets its backup once it is inside 24 h. */
    private fun armCheck() {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = PendingIntent.getBroadcast(
            context, REQUEST_CODE,
            Intent(context, BackupCheckReceiver::class.java).setComponent(ComponentName(context, BackupCheckReceiver::class.java)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val at = ClockBackup.checkAt(registered(), clock.instant(), store.enabled && !store.unsupported)
        if (at == null) alarmManager.cancel(pending) else alarmManager.set(AlarmManager.RTC, at.toEpochMilli(), pending)
    }

    private companion object {
        const val TAG = "ClockBackup"
        const val REQUEST_CODE = 3
    }
}
