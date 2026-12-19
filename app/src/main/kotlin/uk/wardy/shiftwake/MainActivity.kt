package uk.wardy.shiftwake

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.ui.ShiftWakeNavHost
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
            ShiftWakeTheme {
                Surface(Modifier.fillMaxSize()) { ShiftWakeNavHost(graph) }
            }
        }
    }
}
