package uk.wardy.shiftwake.ui.permissions

import android.Manifest
import android.app.Application
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class PermissionStatusTest {
    private val context: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    @Config(sdk = [26], application = TestShiftWakeApp::class)
    fun exactAlarmNotNeededBelowS() {
        assertTrue(permissionStatus(context).getValue(Perm.EXACT_ALARM))
    }

    @Test
    @Config(sdk = [33], application = TestShiftWakeApp::class)
    fun fullScreenNotNeededBelowU() {
        assertTrue(permissionStatus(context).getValue(Perm.FULL_SCREEN))
    }

    @Test
    @Config(sdk = [33], application = TestShiftWakeApp::class)
    fun notificationsNeededOnT() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(permissionStatus(context).getValue(Perm.NOTIFICATIONS))
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(permissionStatus(context).getValue(Perm.NOTIFICATIONS))
    }

    @Test
    @Config(sdk = [34], application = TestShiftWakeApp::class)
    fun fullScreenNeededOnU() {
        shadowOf(context).denyPermissions(Manifest.permission.USE_FULL_SCREEN_INTENT)
        assertFalse(permissionStatus(context).getValue(Perm.FULL_SCREEN))
    }

    @Test
    fun batteryReflectsPowerManager() {
        val pm = shadowOf(context.getSystemService(PowerManager::class.java))
        pm.setIgnoringBatteryOptimizations(context.packageName, false)
        assertFalse(permissionStatus(context).getValue(Perm.BATTERY))
        pm.setIgnoringBatteryOptimizations(context.packageName, true)
        assertTrue(permissionStatus(context).getValue(Perm.BATTERY))
    }

    @Test
    fun settingsIntentsTargetThisPackage() {
        assertEquals(
            "package:${context.packageName}",
            settingsIntent(context, Perm.BATTERY).data.toString(),
        )
        assertEquals(
            android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            settingsIntent(context, Perm.NOTIFICATIONS).action,
        )
    }

    @Test
    fun fixFallsBackToAppDetails() {
        val started = mutableListOf<android.content.Intent>()
        val toasts = mutableListOf<String>()
        launchSettings(
            context, Perm.BATTERY,
            start = {
                started += it
                if (started.size == 1) throw android.content.ActivityNotFoundException()
            },
            toast = { toasts += it },
        )
        assertEquals(2, started.size)
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started[1].action)
        assertTrue(toasts.isEmpty())

        launchSettings(
            context, Perm.BATTERY,
            start = { throw android.content.ActivityNotFoundException() },
            toast = { toasts += it },
        )
        assertEquals(listOf("Open Settings > Apps > ShiftWake Alarm to allow this."), toasts)
    }
}
