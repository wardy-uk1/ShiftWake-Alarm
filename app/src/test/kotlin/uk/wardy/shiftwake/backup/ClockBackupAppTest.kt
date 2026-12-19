package uk.wardy.shiftwake.backup

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.provider.AlarmClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.alarm.PlannedCache
import uk.wardy.shiftwake.ring.RingActivity
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class ClockBackupAppTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val now = TestShiftWakeApp.TEST_NOW

    private fun cacheAlarm(trigger: Instant) = PlannedCache(context).save(
        CachedAlarm(trigger, LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 0, "Early"),
    )

    @Test
    fun ringDismissesBackup() {
        val graph = (context as ShiftWakeApp).graph
        graph.clockBackupStore.record = BackupRecord("ShiftWake: Early", 4, 32, now.plusSeconds(3600))

        Robolectric.buildActivity(RingActivity::class.java).create()

        val intent = shadowOf(context).nextStartedActivity
        assertNotNull(intent)
        assertEquals(AlarmClock.ACTION_DISMISS_ALARM, intent.action)
        assertEquals("ShiftWake: Early", intent.getStringExtra(AlarmClock.EXTRA_MESSAGE))
        assertEquals(AlarmClock.ALARM_SEARCH_MODE_LABEL, intent.getStringExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE))
        assertNull(graph.clockBackupStore.record)
    }

    @Test
    fun backgroundDoesNotStartActivity() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        cacheAlarm(now.plusSeconds(3 * 3600)) // under 6 h away, so the nudge is shown
        val graph = (context as ShiftWakeApp).graph

        graph.clockBackup.syncBackground()

        assertNull(shadowOf(context).nextStartedActivity)
        assertTrue(graph.clockBackupStore.pendingSync)
        assertNull(graph.clockBackupStore.record)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertEquals(1, nm.activeNotifications.count { it.id == 1003 })
    }

    @Test
    fun foregroundSyncSetsBackupAndClearsPending() {
        cacheAlarm(now.plusSeconds(3 * 3600))
        val graph = (context as ShiftWakeApp).graph
        graph.clockBackupStore.pendingSync = true

        graph.clockBackup.syncForeground()

        val intent = shadowOf(context).nextStartedActivity
        assertEquals(AlarmClock.ACTION_SET_ALARM, intent.action)
        assertEquals("ShiftWake: Early", intent.getStringExtra(AlarmClock.EXTRA_MESSAGE))
        assertEquals(1, intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(2, intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
        assertTrue(intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false))
        assertFalse(graph.clockBackupStore.pendingSync)
        assertEquals(now.plusSeconds(3 * 3600 + 120), graph.clockBackupStore.record?.instant)
    }

    @Test
    fun clockMissingMarksUnsupported() {
        shadowOf(context).checkActivities(true)
        cacheAlarm(now.plusSeconds(3 * 3600))
        val graph = (context as ShiftWakeApp).graph

        graph.clockBackup.syncForeground()

        assertTrue(graph.clockBackupStore.unsupported)
        assertNull(graph.clockBackupStore.record)
        // Stops trying until the setting changes.
        graph.clockBackup.syncForeground()
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test
    fun turningOffDismissesPendingBackup() {
        val graph = (context as ShiftWakeApp).graph
        graph.clockBackupStore.record = BackupRecord("ShiftWake: Early", 4, 32, now.plusSeconds(3600))

        graph.clockBackup.setEnabled(false)

        assertEquals(AlarmClock.ACTION_DISMISS_ALARM, shadowOf(context).nextStartedActivity.action)
        assertNull(graph.clockBackupStore.record)
        assertFalse(graph.clockBackupStore.enabled)
    }
}
