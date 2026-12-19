package uk.wardy.shiftwake.ring

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import uk.wardy.shiftwake.ShiftWakeApp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/** Full-screen alarm screen; shows over the lock screen and works before first unlock (no database). */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // ShiftWake is ringing, so the Clock-app backup is not needed (the visible app may start the Clock activity).
        (application as ShiftWakeApp).graph.clockBackup.dismissForRing()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            )
        }
        setContent {
            val ui by RingService.state.collectAsState()
            val current = ui
            // Nothing ringing (service already stopped): leave.
            LaunchedEffect(current == null) { if (current == null) finish() }
            if (current != null) {
                RingScreen(
                    current,
                    onDismiss = { send(RingService.ACTION_DISMISS, current) },
                    onSnooze = { send(RingService.ACTION_SNOOZE, current) },
                )
            }
        }
    }

    private fun send(action: String, ui: RingUi) {
        startService(RingService.actionIntent(this, action, ui.shiftDate.toEpochDay(), ui.start.toSecondOfDay(), ui.snoozeCount))
    }
}
