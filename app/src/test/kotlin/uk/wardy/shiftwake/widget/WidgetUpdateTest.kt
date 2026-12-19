package uk.wardy.shiftwake.widget

import uk.wardy.shiftwake.awaitJobs
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.alarm.AlarmScheduler
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.alarm.PlannedCache
import uk.wardy.shiftwake.alarm.Snooze
import uk.wardy.shiftwake.alarm.SnoozeStore
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class WidgetUpdateTest {
    private val zone = ZoneId.of("Europe/London")
    private val now = TestShiftWakeApp.TEST_NOW
    private lateinit var context: Application
    private lateinit var db: ShiftWakeDb

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = ShiftWakeDb.createInMemory(context)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun midnightReceiverRequestsReschedule() {
        val graph = (context as ShiftWakeApp).graph
        val snoozeAt = now.plusSeconds(3600)
        graph.snoozes.set(snoozeAt, LocalDate.of(2026, 12, 18), LocalTime.of(5, 0), 1)
        try {
            awaitJobs(MidnightReceiver().handle(context, null))
            val alarms = shadowOf(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).scheduledAlarms
            // The reschedule registered the snooze, and the receiver re-armed itself for the next 00:01.
            assertTrue(alarms.any { it.triggerAtMs == snoozeAt.toEpochMilli() })
            assertTrue(alarms.any { it.triggerAtMs == Instant.parse("2026-12-19T00:01:00Z").toEpochMilli() })
        } finally {
            graph.snoozes.clear()
        }
    }

    @Test
    fun schedulerNotifiesWidgetOnChange() = runBlocking {
        var updates = 0
        val snoozes = SnoozeStore(context).also { it.clear() }
        val cache = PlannedCache(context).also { it.save(null) }
        val scheduler = AlarmScheduler(
            context, RotaRepository(db), snoozes, Clock.fixed(now, ZoneOffset.UTC), zone, null, cache,
            WidgetUpdater { updates++; Job().apply { complete() } },
        )
        scheduler.reschedule()
        assertEquals(1, updates)
        scheduler.registerSnooze(Snooze(now.plusSeconds(540), LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 1), "Early")
        assertEquals(2, updates)
        scheduler.scheduleFromCache()
        assertEquals(3, updates)
        snoozes.clear()
    }

    @Test
    fun armingTwiceLeavesOneMidnightAlarm() {
        MidnightReceiver.arm(context, Clock.fixed(now, ZoneOffset.UTC), zone)
        MidnightReceiver.arm(context, Clock.fixed(now, ZoneOffset.UTC), zone)
        val alarms = shadowOf(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).scheduledAlarms.toList()
        assertEquals(listOf(Instant.parse("2026-12-19T00:01:00Z").toEpochMilli()), alarms.map { it.triggerAtMs })
    }

    @Test
    fun firedThenFailingRescheduleClearsWidgetAlarm() = runBlocking {
        var updates = 0
        val snoozes = SnoozeStore(context).also { it.clear() }
        val cache = PlannedCache(context).also { it.save(null) }
        val alarm = CachedAlarm(now.minusSeconds(60), LocalDate.of(2026, 12, 18), LocalTime.of(5, 0), 0, "Early")
        cache.save(alarm)
        val scheduler = AlarmScheduler(
            context, RotaRepository(ShiftWakeDb.createInMemory(context).also { it.close() }), snoozes, Clock.fixed(now, ZoneOffset.UTC), zone, null, cache,
            WidgetUpdater { updates++; Job().apply { complete() } },
        )
        assertEquals(alarm, scheduler.registered.value)
        scheduler.markFired()
        assertNull(scheduler.registered.value)
        val afterFired = updates
        // The database is unreadable: reschedule throws and the caller falls back to the (fired) cache.
        try { scheduler.reschedule() } catch (e: Exception) { scheduler.scheduleFromCache() }
        assertNull(scheduler.registered.value)
        assertTrue(updates > afterFired)
        snoozes.clear()
    }
}
