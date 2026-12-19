package uk.wardy.shiftwake.ring

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.ShiftWakeApp

/**
 * Invisible target of the ring notification's tap and Snooze/Dismiss buttons. Being an activity it may start
 * the Clock app, so the backup alarm is dismissed (and the next one set) even when the ring never showed
 * [RingActivity] (heads-up only).
 */
class NotificationActionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as ShiftWakeApp).graph
        val action = intent.action
        if (action != RingService.ACTION_SNOOZE && action != RingService.ACTION_DISMISS) {
            startActivity(Intent(this, RingActivity::class.java))
            finish()
            return
        }
        graph.clockBackup.dismissForRing()
        val before = RingService.actionDone.value
        startService(Intent(this, RingService::class.java).setAction(action).putExtras(intent))
        lifecycleScope.launch {
            syncBackupAfterRingAction(graph, before)
            finish()
        }
    }
}
