package uk.wardy.shiftwake.ring

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.ShiftWakeApp

/** Full-screen alarm screen; shows over the lock screen and works before first unlock (no database). */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The ring screen is always dark, so its bars are too (light icons), whatever the Appearance setting.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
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
            LaunchedEffect(current == null) { if (current == null && !acting) finish() }
            if (current != null) {
                RingScreen(
                    current,
                    onDismiss = { onUserAction(RingService.ACTION_DISMISS, current) },
                    onSnooze = { onUserAction(RingService.ACTION_SNOOZE, current) },
                )
            }
        }
    }

    /** True from the user's Dismiss/Snooze tap until the backup sync has run; the activity stays up for it. */
    private var acting = false

    /** Forwards the tap to the service, then (still in the foreground) dismisses this alarm's backup and sets the next. */
    internal fun onUserAction(action: String, ui: RingUi) {
        acting = true
        val before = RingService.actionDone.value
        startService(RingService.actionIntent(this, action, ui.shiftDate.toEpochDay(), ui.start.toSecondOfDay(), ui.snoozeCount))
        lifecycleScope.launch {
            syncBackupAfterRingAction((application as ShiftWakeApp).graph, before)
            finish()
        }
    }
}
