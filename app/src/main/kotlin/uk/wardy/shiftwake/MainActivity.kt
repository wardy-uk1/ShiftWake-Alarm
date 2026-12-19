package uk.wardy.shiftwake

import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.content.Intent
import uk.wardy.shiftwake.update.UpdateNotifier
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.ui.ShiftWakeNavHost
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import uk.wardy.shiftwake.ui.theme.ThemeMode

private const val LIGHT_NAV_SCRIM = 0xE6FFFFFF.toInt()
private const val DARK_NAV_SCRIM = 0x801B1B1B.toInt()

class MainActivity : ComponentActivity() {
    /** True after a tap on the "update available" notification, until the nav host has opened the Update screen. */
    private var openUpdate by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as ShiftWakeApp).graph
        // Not after a rotation: the screen was already opened then.
        openUpdate = savedInstanceState == null && intent.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_UPDATE, false)
        // Before the first frame, with the stored mode, so the bars match from the start.
        edgeToEdge(graph.themeMode())
        // While visible, keep the Clock-app backup in line with the registered alarm (now and after every change).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                graph.clockBackup.uiVisible = true
                try {
                    graph.scheduler.registered.collect { graph.clockBackup.syncForeground() }
                } finally {
                    graph.clockBackup.uiVisible = false
                }
            }
        }
        setContent {
            val mode by graph.themeModeFlow.collectAsState(graph.themeMode())
            // Later changes of the setting: bar icons follow the effective theme.
            DisposableEffect(mode) {
                edgeToEdge(mode)
                onDispose { }
            }
            ShiftWakeTheme(mode) {
                Surface(Modifier.fillMaxSize()) {
                    ShiftWakeNavHost(graph, openUpdate = openUpdate, onOpenUpdateHandled = { openUpdate = false })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_UPDATE, false)) openUpdate = true
    }

    /** Edge to edge with bar icons that contrast with the effective theme: dark icons on light, light icons on dark. */
    private fun edgeToEdge(mode: ThemeMode) {
        val dark: (Resources) -> Boolean = {
            when (mode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> (it.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            }
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT, dark),
            navigationBarStyle = SystemBarStyle.auto(LIGHT_NAV_SCRIM, DARK_NAV_SCRIM, dark),
        )
    }
}
