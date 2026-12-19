package uk.wardy.shiftwake.ring

import android.app.AlarmManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.awaitJobs
import uk.wardy.shiftwake.alarm.AlarmReceiver
import uk.wardy.shiftwake.alarm.AlarmScheduler
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.alarm.PlannedCache
import uk.wardy.shiftwake.alarm.Snooze
import uk.wardy.shiftwake.alarm.SnoozeStore
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class RingControllerTest {
    private val now = TestShiftWakeApp.TEST_NOW
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val date = LocalDate.of(2026, 12, 18)
    private val start = LocalTime.of(21, 0)
    private val config = RingConfig("Late", null, true, 9, 3)

    private lateinit var context: Application
    private lateinit var snoozes: SnoozeStore
    private lateinit var cache: PlannedCache
    private lateinit var alarmManager: AlarmManager
    private var reschedules = 0
    private val registered = mutableListOf<Pair<Snooze, String>>()
    private lateinit var controller: RingController

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        snoozes = SnoozeStore(context).also { it.clear() }
        cache = PlannedCache(context).also { it.save(null) }
        alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        controller = RingController(
            snoozes = snoozes,
            registerSnooze = { s, label -> registered += s to label },
            reschedule = { reschedules++ },
            clock = clock,
        )
    }

    @After
    fun tearDown() {
        snoozes.clear()
        cache.save(null)
    }

    @Test
    fun dismissClearsSnoozeAndReschedules() = runBlocking {
        snoozes.set(now.plusSeconds(60), date, start, 1)
        controller.dismiss(date, start)
        assertNull(snoozes.get())
        assertEquals(1, reschedules)
    }

    @Test
    fun dismissKeepsSnoozeOfAnotherShift() = runBlocking {
        snoozes.set(now.plusSeconds(60), date, start, 1)
        controller.dismiss(date, LocalTime.of(5, 0))
        assertNotNull(snoozes.get())
        assertEquals(1, reschedules)
    }

    @Test
    fun snoozeSetsStoreAtNowPlusMinutes() = runBlocking {
        assertTrue(controller.snooze(config, 1, date, start))
        val s = snoozes.get()!!
        assertEquals(now.plusSeconds(9 * 60), s.at)
        assertEquals(2, s.snoozeCount)
        assertEquals(date, s.shiftDate)
        assertEquals(start, s.shiftStart)
        assertEquals(listOf(s to "Late"), registered)
        assertEquals(1, reschedules)
    }

    @Test
    fun snoozeRefusedAtMax() = runBlocking {
        assertFalse(controller.snooze(config, 3, date, start))
        assertNull(snoozes.get())
        assertTrue(registered.isEmpty())
        assertEquals(0, reschedules)
    }

    @Test
    fun firedSnoozeIsNotReRegistered() {
        snoozes.set(now.minusSeconds(60), date, start, 1)
        val intent = Intent(AlarmScheduler.ACTION_ALARM_FIRE)
            .putExtra(AlarmScheduler.EXTRA_SHIFT_DATE, date.toEpochDay())
            .putExtra(AlarmScheduler.EXTRA_SHIFT_START_SECOND, start.toSecondOfDay())
            .putExtra(AlarmScheduler.EXTRA_SNOOZE_COUNT, 1)
        awaitJobs(AlarmReceiver().onFire(context, intent))

        assertNull(snoozes.get())
        assertTrue(shadowOf(alarmManager).scheduledAlarms.none { it.triggerAtMs == now.plusSeconds(5).toEpochMilli() })
        val started = shadowOf(context).nextStartedService
        assertNotNull(started)
        assertEquals(ComponentName(context, RingService::class.java), started.component)
    }

    private fun action(name: String, count: Int = 0, d: LocalDate = date) =
        RingService.actionIntent(context, name, d.toEpochDay(), start.toSecondOfDay(), count)

    private fun service(): RingService = Robolectric.buildService(RingService::class.java).create().get()

    private fun alarmTimes() = shadowOf(alarmManager).scheduledAlarms.map { it.triggerAtMs }

    @Test
    fun staleSnoozeActionIgnored() {
        val service = service() // fresh instance: nothing is ringing
        service.onStartCommand(action(RingService.ACTION_SNOOZE), 0, 1)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(snoozes.get())
        assertTrue(alarmTimes().isEmpty())
    }

    @Test
    fun doubleSnoozeRegistersOnce() {
        val service = service()
        service.onStartCommand(RingService.startIntent(context, date.toEpochDay(), start.toSecondOfDay(), 0, "Late"), 0, 1)
        service.onStartCommand(action(RingService.ACTION_SNOOZE), 0, 2)
        service.onStartCommand(action(RingService.ACTION_SNOOZE), 0, 3)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val s = snoozes.get()!!
        assertEquals(1, s.snoozeCount)
        assertEquals(date, s.shiftDate)
        assertEquals(listOf(s.at.toEpochMilli()), alarmTimes())
    }

    @Test
    fun schedulerRegistersSnoozeWithoutDb() = runBlocking {
        val graph = (context as ShiftWakeApp).graph
        val s = Snooze(now.plusSeconds(540), date, start, 2)
        graph.scheduler.registerSnooze(s, "Late")
        assertEquals(listOf(s.at.toEpochMilli()), shadowOf(alarmManager).scheduledAlarms.map { it.triggerAtMs })
        val c: CachedAlarm = cache.load()!!
        assertEquals(s.at, c.triggerAt)
        assertEquals(2, c.snoozeCount)
        assertEquals("Late", c.label)
    }

    @Test
    fun ringConfigFallsBackWithoutDb() = runBlocking {
        val cfg = loadRingConfig({ error("database locked") }, date, start, "Night")
        assertEquals(RingConfig("Night", null, true, 9, 3), cfg)
        assertEquals("Shift alarm", loadRingConfig({ error("locked") }, date, start, null).label)
    }

    @Test
    fun ringServiceAndActivityAreDirectBootAware() {
        val pm = context.packageManager
        assertTrue(pm.getServiceInfo(ComponentName(context, RingService::class.java), 0).directBootAware)
        assertTrue(pm.getActivityInfo(ComponentName(context, RingActivity::class.java), 0).directBootAware)
    }
}
