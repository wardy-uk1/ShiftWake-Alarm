package uk.wardy.shiftwake.ring

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/** Full-screen alarm screen; shows over the lock screen and works before first unlock (no database). */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val ui by RingService.state.collectAsState()
            val current = ui
            if (current == null) {
                finish() // nothing is ringing (service already stopped)
            } else {
                RingScreen(
                    current,
                    onDismiss = { send(RingService.ACTION_DISMISS) },
                    onSnooze = { send(RingService.ACTION_SNOOZE) },
                )
            }
        }
    }

    private fun send(action: String) {
        startService(RingService.actionIntent(this, action))
    }
}
