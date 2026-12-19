package uk.wardy.shiftwake.ui.permissions

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import uk.wardy.shiftwake.ui.theme.StatusOk

/** Current permission status, re-checked every time the screen resumes. */
@Composable
fun rememberPermissionStatus(): Map<Perm, Boolean> {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var status by remember { mutableStateOf(permissionStatus(context)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) status = permissionStatus(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return status
}

@Composable
fun PermissionsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val status = rememberPermissionStatus()
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text("Alarm checks", style = MaterialTheme.typography.headlineMedium)
        Perm.entries.forEach { perm ->
            val ok = status[perm] == true
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(14.dp).background(if (ok) StatusOk else MaterialTheme.colorScheme.error, CircleShape))
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(perm.title(), style = MaterialTheme.typography.titleMedium)
                    Text(perm.reason(), style = MaterialTheme.typography.bodyMedium)
                }
                if (!ok) Button(onClick = { openSettings(context, perm) }) { Text("Fix") }
            }
        }
    }
}

/**
 * Opens the settings page for [p]. If the device has no such page, falls back to this app's
 * details page, and as a last resort tells the user where to go by hand.
 */
fun launchSettings(
    context: Context,
    p: Perm,
    start: (Intent) -> Unit,
    toast: (String) -> Unit,
) {
    try {
        start(settingsIntent(context, p))
        return
    } catch (_: ActivityNotFoundException) {
    }
    try {
        start(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            ),
        )
    } catch (_: ActivityNotFoundException) {
        toast(SETTINGS_HELP)
    }
}

const val SETTINGS_HELP = "Open Settings > Apps > ShiftWake Alarm to allow this."

private fun openSettings(context: Context, perm: Perm) {
    launchSettings(
        context,
        perm,
        start = { context.startActivity(it) },
        toast = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
    )
}

/** Error-coloured banner for the main screen; also the in-app fallback when the alarm warning can't post. */
@Composable
fun PermissionsBanner(missing: Set<Perm>, onFix: () -> Unit, modifier: Modifier = Modifier) {
    if (missing.isEmpty()) return
    Text(
        "Alarms may not ring — tap to fix",
        color = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .clickable(role = Role.Button, onClick = onFix)
            .padding(16.dp),
    )
}
