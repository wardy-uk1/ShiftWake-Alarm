package uk.wardy.shiftwake.backup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import uk.wardy.shiftwake.ShiftWakeApp

/** Fires 23 h before an alarm that was too far away for a backup; runs a (background) backup sync. */
class BackupCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as ShiftWakeApp).graph.clockBackup.syncBackground()
    }
}
