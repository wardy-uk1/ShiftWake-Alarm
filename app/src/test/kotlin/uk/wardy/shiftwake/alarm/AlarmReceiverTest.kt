package uk.wardy.shiftwake.alarm

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.awaitJobs
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.ring.RingService
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Receiver-level checks that one alarm rings exactly once, however the process start and the fire interleave. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class AlarmReceiverTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val graph get() = (context as ShiftWakeApp).graph
    private val now = TestShiftWakeApp.TEST_NOW
    private val alarmManager get() = context.getSystemService(AlarmManager::class.java)

    // A night shift at 23:00 on the 18th whose alarm (22:00Z) is due right now.
    private val due = CachedAlarm(now, LocalDate.of(2026, 12, 18), LocalTime.of(23, 0), 0, "Night")
    // Every day is Early (05:00, 60 min offset) from the 19th, so the next shift alarm is the 19th at 04:00Z.
    private val nextEarly = Instant.parse("2026-12-19T04:00:00Z").toEpochMilli()
    private val catchUp = now.plusSeconds(5).toEpochMilli()

    @Before
    fun setUp() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        graph.snoozes.clear()
        reset()
    }

    private fun everyDayEarly() = runBlocking {
        val early = graph.db.shiftTypes().getAll().first { it.name == "Early" }.id
        graph.repository.setCycle(Cycle(LocalDate.of(2026, 12, 19), listOf(early)))
    }

    private fun reset() {
        PlannedCache(context).save(due)
        clockAlarms().forEach { alarmManager.cancel(it.operation!!) }
        drainRingStarts()
    }

    /** Before first unlock the credential-protected database can't be opened: every reschedule throws. */
    private fun lockDatabase() {
        // A directory where the database file should be makes SQLite fail to open it, as before unlock.
        context.getDatabasePath("shiftwake.db").apply { delete(); mkdirs() }
        runBlocking {
            val e = runCatching { graph.repository.currentResolver() }.exceptionOrNull()
            assertTrue("$e", e is Exception && e !is kotlinx.coroutines.CancellationException)
        }
    }

    private fun fireIntent(a: CachedAlarm) = Intent(AlarmScheduler.ACTION_ALARM_FIRE)
        .putExtra(AlarmScheduler.EXTRA_SHIFT_DATE, a.shiftDate.toEpochDay())
        .putExtra(AlarmScheduler.EXTRA_SHIFT_START_SECOND, a.shiftStart.toSecondOfDay())
        .putExtra(AlarmScheduler.EXTRA_SNOOZE_COUNT, a.snoozeCount)

    /** Only setAlarmClock registrations (they carry a show intent), not the inexact backup-check alarm. */
    private fun clockAlarms() = shadowOf(alarmManager).scheduledAlarms.filter { it.showIntent != null }

    private fun drainRingStarts(): Int {
        var rings = 0
        while (true) {
            val started = shadowOf(context).nextStartedService ?: return rings
            if (started.component?.className == RingService::class.java.name && started.action == null) rings++
        }
    }

    /** Delivers (as AlarmManager would) any registration that is already due or due within 5 seconds. */
    private fun deliverDueAlarms() {
        repeat(3) {
            val dueNow = clockAlarms().filter { it.triggerAtMs <= catchUp }.ifEmpty { return }
            dueNow.forEach { a ->
                alarmManager.cancel(a.operation!!)
                val intent = shadowOf(a.operation).savedIntent
                awaitJobs(AlarmReceiver().onFire(context, intent))
            }
        }
    }

    private enum class Order { STARTUP_FIRST, FIRE_FIRST, CONCURRENT }

    private fun runScenario(order: Order) = runBlocking {
        when (order) {
            // AppGraph.start() runs requestReschedule() in every process start, including the one created to deliver ALARM_FIRE.
            Order.STARTUP_FIRST -> {
                awaitJobs(graph.requestReschedule())
                awaitJobs(AlarmReceiver().onFire(context, fireIntent(due)))
            }
            Order.FIRE_FIRST -> {
                val fire = AlarmReceiver().onFire(context, fireIntent(due))
                awaitJobs(graph.requestReschedule())
                awaitJobs(fire)
            }
            Order.CONCURRENT -> awaitJobs(graph.requestReschedule(), AlarmReceiver().onFire(context, fireIntent(due)))
        }
    }

    private fun assertRangOnce(locked: Boolean, label: String) {
        deliverDueAlarms()
        assertEquals("$label: ring starts", 1, drainRingStarts())
        val left = clockAlarms().map { it.triggerAtMs }
        assertTrue("$label: catch-up left registered: $left", catchUp !in left)
        assertEquals(label, if (locked) emptyList() else listOf(nextEarly), left)
    }

    private fun scenarios(locked: Boolean) {
        Order.entries.forEach { order ->
            repeat(if (order == Order.CONCURRENT) 10 else 1) { i ->
                reset()
                runScenario(order)
                assertRangOnce(locked, "${if (locked) "locked" else "unlocked"} $order #$i")
            }
        }
    }

    @Test
    fun coldStartFireAndStartupRescheduleRingOnce() {
        everyDayEarly()
        scenarios(locked = false)
    }

    @Test
    fun coldStartFireAndStartupRescheduleRingOnceBeforeUnlock() {
        lockDatabase()
        scenarios(locked = true)
    }

    @Test
    fun realStartUpRacingTheFireRingsOnce() = runBlocking {
        lockDatabase()
        graph.start() // the real process start-up, as Application.onCreate runs it
        awaitJobs(AlarmReceiver().onFire(context, fireIntent(due)))
        Thread.sleep(500) // let the start-up's own reschedule finish on its background thread
        assertRangOnce(locked = true, "start()")
    }

    @Test
    fun duplicateFireOfAFiredAlarmDoesNotRingAgain() = runBlocking {
        everyDayEarly()
        PlannedCache(context).save(due.copy(fired = true))
        // A snooze of the same shift set after the first fire must survive a duplicate of that first fire.
        graph.snoozes.set(now.plusSeconds(540), due.shiftDate, due.shiftStart, 1)
        awaitJobs(AlarmReceiver().onFire(context, fireIntent(due)))
        assertEquals(0, drainRingStarts())
        assertNotNull(graph.snoozes.get())
        // It still re-plans: the snooze is registered.
        assertEquals(listOf(now.plusSeconds(540).toEpochMilli()), clockAlarms().map { it.triggerAtMs })
        graph.snoozes.clear()
    }

    @Test
    fun firstFireMarksTheCacheBeforeAnythingElse() {
        everyDayEarly()
        val job = AlarmReceiver().onFire(context, fireIntent(due))
        // Synchronously, before the reschedule coroutine has done anything.
        assertTrue(PlannedCache(context).load()!!.fired)
        assertEquals(null, graph.scheduler.registered.value)
        awaitJobs(job)
        assertEquals(1, drainRingStarts())
    }

    private fun problemTitles(): List<String?> {
        val nm = context.getSystemService(NotificationManager::class.java)
        return shadowOf(nm).allNotifications.map { it.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() }
    }

    @Test
    fun failedPostFireRescheduleAfterUnlockWarns() = runBlocking {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        lockDatabase() // unreadable although the phone is unlocked: something is broken
        awaitJobs(AlarmReceiver().onFire(context, fireIntent(due)))
        assertTrue(problemTitles().toString(), "Alarms may be OFF" in problemTitles())
    }

    @Test
    fun failedPostFireRescheduleBeforeUnlockStaysQuiet() = runBlocking {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(false)
        lockDatabase()
        awaitJobs(AlarmReceiver().onFire(context, fireIntent(due)))
        assertTrue(problemTitles().toString(), "Alarms may be OFF" !in problemTitles())
    }

    @Test
    fun systemEventsIgnoresUnexpectedActions() = runBlocking {
        // A catch-up is pending in the cache: any reschedule or restore would register it.
        awaitJobs(SystemEventsReceiver().handle(context, Intent("com.example.NOT_OURS"), null))
        awaitJobs(SystemEventsReceiver().handle(context, Intent(), null))
        assertTrue(clockAlarms().isEmpty())
        awaitJobs(SystemEventsReceiver().handle(context, Intent(Intent.ACTION_TIMEZONE_CHANGED), null))
        assertEquals(listOf(catchUp), clockAlarms().map { it.triggerAtMs })
    }
}
