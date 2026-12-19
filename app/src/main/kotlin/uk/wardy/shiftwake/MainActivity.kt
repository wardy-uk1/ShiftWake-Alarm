package uk.wardy.shiftwake

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.ui.ShiftWakeNavHost
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import uk.wardy.shiftwake.ui.theme.isDark

private const val LIGHT_NAV_SCRIM = 0xE6FFFFFF.toInt()
private const val DARK_NAV_SCRIM = 0x801B1B1B.toInt()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as ShiftWakeApp).graph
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
            val dark = isDark(mode)
            // Bar icons contrast with the effective theme: dark icons on light, light icons on dark.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_NAV_SCRIM, DARK_NAV_SCRIM) { dark },
                )
                onDispose { }
            }
            ShiftWakeTheme(mode) {
                Surface(Modifier.fillMaxSize()) { ShiftWakeNavHost(graph) }
            }
        }
    }
}
