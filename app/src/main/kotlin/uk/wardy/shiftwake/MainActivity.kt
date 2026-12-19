package uk.wardy.shiftwake

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import uk.wardy.shiftwake.ui.permissions.PermissionsBanner
import uk.wardy.shiftwake.ui.permissions.PermissionsScreen
import uk.wardy.shiftwake.ui.permissions.rememberPermissionStatus
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ShiftWakeTheme {
                // Simple state until Task 7 adds navigation.
                var showPermissions by rememberSaveable { mutableStateOf(false) }
                val missing = rememberPermissionStatus().filterValues { !it }.keys
                if (showPermissions) {
                    BackHandler { showPermissions = false }
                    PermissionsScreen()
                } else {
                    Column(Modifier.fillMaxSize()) {
                        PermissionsBanner(missing = missing, onFix = { showPermissions = true })
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("ShiftWake Alarm", color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                }
            }
        }
    }
}
