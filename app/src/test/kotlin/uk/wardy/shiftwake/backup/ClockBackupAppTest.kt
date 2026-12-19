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
import uk.wardy.shiftwake.ring.NotificationActionActivity
import uk.wardy.shiftwake.ring.RingActivity
import uk.wardy.shiftwake.ring.RingService
import uk.wardy.shiftwake.ring.RingUi
import android.content.Intent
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
        assertNull(graph.clockBackupStore.record)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertEquals(1, nm.activeNotifications.count { it.id == 1003 })
    }

    @Test
    fun foregroundSyncSetsBackupAndClearsPending() {
        cacheAlarm(now.plusSeconds(3 * 3600))
        val graph = (context as ShiftWakeApp).graph

        graph.clockBackup.syncForeground()

        val intent = shadowOf(context).nextStartedActivity
        assertEquals(AlarmClock.ACTION_SET_ALARM, intent.action)
        assertEquals("ShiftWake: Early", intent.getStringExtra(AlarmClock.EXTRA_MESSAGE))
        assertEquals(1, intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(2, intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
        assertTrue(intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false))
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

    private fun promptTitle(): String? {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.activeNotifications.firstOrNull { it.id == 1003 }?.notification?.extras?.getString("android.title")
    }

    @Test
    fun ringActivityDismissThenSetsNextBackup() {
        val graph = (context as ShiftWakeApp).graph
        cacheAlarm(now.plusSeconds(3 * 3600)) // the next alarm, registered while this one rings
        graph.clockBackupStore.record = BackupRecord("ShiftWake: Late", 21, 2, now.plusSeconds(60))
        val activity = Robolectric.buildActivity(RingActivity::class.java).create().get()
        assertEquals(AlarmClock.ACTION_DISMISS_ALARM, shadowOf(context).nextStartedActivity.action)

        val ui = RingUi("Late", LocalDate.of(2026, 12, 18), LocalTime.of(21, 0), 0, true, 9)
        activity.onUserAction(RingService.ACTION_DISMISS, ui)
        RingService.actionDone.value += 1 // the service finished and re-planned

        val set = shadowOf(context).nextStartedActivity
        assertEquals(AlarmClock.ACTION_SET_ALARM, set.action)
        assertEquals(1, set.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(2, set.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
    }

    @Test
    fun checkAlarmPromptsForSet() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        cacheAlarm(now.plusSeconds(23 * 3600 + 1800)) // inside 24 h but well over 6 h away
        (context as ShiftWakeApp).graph

        BackupCheckReceiver().onReceive(context, Intent())

        assertNull(shadowOf(context).nextStartedActivity)
        assertEquals("Tap to set your backup alarm in Clock", promptTitle())
    }

    @Test
    fun backgroundDismissOnlyPrompts() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val graph = (context as ShiftWakeApp).graph // no alarm registered any more (e.g. a holiday was marked)
        graph.clockBackupStore.record = BackupRecord("ShiftWake: Early", 4, 32, now.plusSeconds(8 * 3600))

        graph.clockBackup.syncBackground()

        assertNull(shadowOf(context).nextStartedActivity)
        assertEquals("Tap to update your backup alarm in Clock", promptTitle())
    }

    @Test
    fun notificationActionDismissesBackup() {
        val graph = (context as ShiftWakeApp).graph
        graph.clockBackupStore.record = BackupRecord("ShiftWake: Early", 4, 32, now.plusSeconds(3600))
        val intent = Intent(context, NotificationActionActivity::class.java)
            .setAction(RingService.ACTION_DISMISS)
            .putExtra("shiftDate", 20440L).putExtra("shiftStartSecond", 18000).putExtra("snoozeCount", 0)

        Robolectric.buildActivity(NotificationActionActivity::class.java, intent).create()

        assertEquals(AlarmClock.ACTION_DISMISS_ALARM, shadowOf(context).nextStartedActivity.action)
        assertNull(graph.clockBackupStore.record)
        val service = shadowOf(context).nextStartedService
        assertEquals(RingService.ACTION_DISMISS, service.action)
        assertEquals(20440L, service.getLongExtra("shiftDate", -1))
    }

    @Test
    fun failedDismissKeepsRecord() {
        shadowOf(context).checkActivities(true)
        val graph = (context as ShiftWakeApp).graph
        val record = BackupRecord("ShiftWake: Early", 4, 32, now.plusSeconds(3600))
        graph.clockBackupStore.record = record

        graph.clockBackup.dismissForRing()

        assertEquals(record, graph.clockBackupStore.record)
        assertFalse(graph.clockBackupStore.unsupported) // never latched from the ring path
    }
}
