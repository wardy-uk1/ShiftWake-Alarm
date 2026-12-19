package uk.wardy.shiftwake.alarm

import android.app.AlarmManager
import android.app.Application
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.Holiday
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
class AlarmSchedulerTest {
    private val zone = ZoneId.of("Europe/London")
    private val now = TestShiftWakeApp.TEST_NOW
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private lateinit var context: Application
    private lateinit var db: ShiftWakeDb
    private lateinit var repo: RotaRepository
    private lateinit var snoozes: SnoozeStore
    private lateinit var cache: PlannedCache
    private lateinit var scheduler: AlarmScheduler
    private lateinit var alarmManager: AlarmManager

    // Seeded Early is 05:00-13:00 with a 60 minute offset, so its alarm is at 04:00.
    private val earlyAlarm = Instant.parse("2026-12-19T04:00:00Z")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = ShiftWakeDb.createInMemory(context)
        repo = RotaRepository(db)
        snoozes = SnoozeStore(context)
        snoozes.clear()
        cache = PlannedCache(context)
        cache.save(null)
        scheduler = AlarmScheduler(context, repo, snoozes, clock, zone, NextAlarmNotifier(context, zone))
        alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() {
        snoozes.clear()
        db.close()
    }

    private fun earlyId() = runBlocking { db.shiftTypes().getAll().first { it.name == "Early" }.id }

    private fun everyDayEarly() = runBlocking {
        repo.setCycle(Cycle(LocalDate.of(2026, 12, 19), listOf(earlyId())))
    }

    private fun scheduledMillis(): List<Long> =
        shadowOf(alarmManager).scheduledAlarms.map { it.triggerAtMs }

    @Test
    fun schedulesNextAlarmClock() = runBlocking {
        everyDayEarly()
        val planned = scheduler.reschedule()
        assertNotNull(planned)
        assertEquals(earlyAlarm.toEpochMilli(), planned!!.triggerAt.toEpochMilli())
        val alarms = shadowOf(alarmManager).scheduledAlarms.toList()
        assertEquals(1, alarms.size)
        assertEquals(earlyAlarm.toEpochMilli(), alarms[0].triggerAtMs)
        assertNotNull(alarms[0].showIntent)
        assertEquals(earlyAlarm.toEpochMilli(), alarmManager.nextAlarmClock.triggerTime)
    }

    @Test
    fun coldStartSeedsFromCache() {
        val alarm = CachedAlarm(earlyAlarm, LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 0, "Early")
        cache.save(alarm)
        val fresh = AlarmScheduler(context, repo, snoozes, clock, zone, null, cache)
        assertEquals(alarm, fresh.registered.value)
        assertFalse(fresh.settled.value)
        runBlocking { fresh.scheduleFromCache() }
        assertTrue(fresh.settled.value)
        cache.save(alarm.copy(fired = true))
        assertNull(AlarmScheduler(context, repo, snoozes, clock, zone, null, cache).registered.value)
    }

    @Test
    fun registeredFlowTracksRegistration() = runBlocking {
        assertNull(scheduler.registered.value)
        everyDayEarly()
        val planned = scheduler.reschedule()
        assertEquals(planned, scheduler.registered.value)
        repo.setCycle(Cycle(LocalDate.of(2026, 12, 19), emptyList()))
        scheduler.reschedule()
        assertNull(scheduler.registered.value)
    }

    @Test
    fun rescheduleReplacesPrevious() = runBlocking {
        everyDayEarly()
        scheduler.reschedule()
        scheduler.reschedule()
        assertEquals(listOf(earlyAlarm.toEpochMilli()), scheduledMillis())
    }

    @Test
    fun bootReceiverReschedules() {
        // The test graph uses the fixed clock; a snooze an hour away must be scheduled after BOOT_COMPLETED.
        val graph = (context as ShiftWakeApp).graph
        val snoozeAt = now.plusSeconds(3600)
        graph.snoozes.set(snoozeAt, LocalDate.of(2026, 12, 18), LocalTime.of(5, 0), 1)
        try {
            val job = SystemEventsReceiver().handle(context, Intent(Intent.ACTION_BOOT_COMPLETED), null)
            runBlocking { job.join() }
            assertEquals(listOf(snoozeAt.toEpochMilli()), scheduledMillis())
        } finally {
            graph.snoozes.clear()
        }
    }

    @Test
    fun snoozeSurvivesReboot() {
        everyDayEarly()
        val snoozeAt = Instant.parse("2026-12-18T22:09:00Z")
        snoozes.set(snoozeAt, LocalDate.of(2026, 12, 18), LocalTime.of(21, 0), 1)

        // A fresh store/scheduler pair, as after a reboot, reading the persisted snooze.
        val afterReboot = AlarmScheduler(context, repo, SnoozeStore(context), clock, zone)
        runBlocking { afterReboot.reschedule() }

        assertEquals(listOf(snoozeAt.toEpochMilli()), scheduledMillis())
        val stored = SnoozeStore(context).get()!!
        assertEquals(1, stored.snoozeCount)
        assertEquals(LocalTime.of(21, 0), stored.shiftStart)
        assertEquals(LocalDate.of(2026, 12, 18), stored.shiftDate)
    }

    @Test
    fun snoozeEarlierThanNextWins() = runBlocking {
        everyDayEarly()
        val snoozeAt = Instant.parse("2026-12-19T01:00:00Z")
        snoozes.set(snoozeAt, LocalDate.of(2026, 12, 18), LocalTime.of(21, 0), 2)
        val planned = scheduler.reschedule()
        assertEquals(listOf(snoozeAt.toEpochMilli()), scheduledMillis())
        // The returned value is what was registered: the snooze.
        assertEquals(snoozeAt.toEpochMilli(), planned!!.triggerAt.toEpochMilli())
        assertEquals(2, planned.snoozeCount)
    }

    @Test
    fun laterSnoozeLosesToEarlierNextAlarm() = runBlocking {
        everyDayEarly()
        snoozes.set(Instant.parse("2026-12-19T06:00:00Z"), LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 1)
        scheduler.reschedule()
        assertEquals(listOf(earlyAlarm.toEpochMilli()), scheduledMillis())
    }

    @Test
    fun pastSnoozeFiresImmediately() = runBlocking {
        everyDayEarly()
        snoozes.set(Instant.parse("2026-12-18T20:00:00Z"), LocalDate.of(2026, 12, 18), LocalTime.of(21, 0), 1)
        scheduler.reschedule()
        assertEquals(listOf(now.plusSeconds(5).toEpochMilli()), scheduledMillis())
    }

    @Test
    fun nothingToScheduleCancels() = runBlocking {
        everyDayEarly()
        scheduler.reschedule()
        assertEquals(1, scheduledMillis().size)
        runBlocking { repo.setCycle(Cycle(LocalDate.of(2026, 12, 19), listOf(db.shiftTypes().getAll().first { it.name == "Off" }.id))) }
        val planned = scheduler.reschedule()
        assertNull(planned)
        assertTrue(scheduledMillis().isEmpty())
    }

    @Test
    fun fireIntentCarriesShiftIdentity() = runBlocking {
        everyDayEarly()
        scheduler.reschedule()
        val shadowIntent = shadowOf(shadowOf(alarmManager).nextScheduledAlarm!!.operation)
        val intent = shadowIntent.savedIntent
        assertEquals(AlarmScheduler.ACTION_ALARM_FIRE, intent.action)
        assertEquals(LocalDate.of(2026, 12, 19).toEpochDay(), intent.getLongExtra(AlarmScheduler.EXTRA_SHIFT_DATE, -1))
        assertEquals(LocalTime.of(5, 0).toSecondOfDay(), intent.getIntExtra(AlarmScheduler.EXTRA_SHIFT_START_SECOND, -1))
        assertEquals(0, intent.getIntExtra(AlarmScheduler.EXTRA_SNOOZE_COUNT, -1))
    }

    private fun cached(at: Instant, count: Int = 0) =
        CachedAlarm(at, LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), count, "Early")

    @Test
    fun lockedBootUsesCacheWithoutDb() {
        everyDayEarly()
        runBlocking { scheduler.reschedule() }
        alarmManager.cancel(android.app.PendingIntent.getBroadcast(
            context, 1, Intent(AlarmScheduler.ACTION_ALARM_FIRE).setComponent(
                android.content.ComponentName(context, AlarmReceiver::class.java)),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE))
        assertTrue(scheduledMillis().isEmpty())
        db.close() // the credential-protected DB is unreadable before unlock
        runBlocking { AlarmScheduler(context, repo, SnoozeStore(context), clock, zone).scheduleFromCache() }
        assertEquals(listOf(earlyAlarm.toEpochMilli()), scheduledMillis())
    }

    @Test
    fun cacheClearedWhenNothingScheduled() = runBlocking {
        everyDayEarly()
        scheduler.reschedule()
        assertNotNull(cache.load())
        repo.setCycle(Cycle(LocalDate.of(2026, 12, 19), listOf(db.shiftTypes().getAll().first { it.name == "Off" }.id)))
        scheduler.reschedule()
        assertNull(cache.load())
    }

    @Test
    fun cachedPassedWithinTwoHoursFiresSoon() {
        cache.save(cached(now.minusSeconds(3600)))
        runBlocking { scheduler.scheduleFromCache() }
        assertEquals(listOf(now.plusSeconds(5).toEpochMilli()), scheduledMillis())
    }

    @Test
    fun cacheOlderThanTwoHoursIgnored() {
        cache.save(cached(now.minusSeconds(2 * 3600 + 60)))
        runBlocking { scheduler.scheduleFromCache() }
        assertTrue(scheduledMillis().isEmpty())
    }

    @Test
    fun cacheMirrorsSnoozeWhenSnoozeWins() = runBlocking {
        everyDayEarly()
        val snoozeAt = Instant.parse("2026-12-19T01:00:00Z")
        snoozes.set(snoozeAt, LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 2)
        scheduler.reschedule()
        assertEquals(CachedAlarm(snoozeAt, LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 2, "Early"), cache.load())
    }

    @Test
    fun notifierTextForRegularAndSnooze() {
        val n = NextAlarmNotifier(context)
        assertEquals("Next: Early Sat 04:00", n.text(cached(earlyAlarm)))
        assertEquals("Snoozed: Early 04:24", n.text(cached(Instant.parse("2026-12-19T04:24:00Z"), 1)))
    }

    @Test
    fun receiversAreDirectBootAware() {
        val pm = context.packageManager
        listOf(AlarmReceiver::class.java, SystemEventsReceiver::class.java).forEach {
            assertTrue(it.simpleName, pm.getReceiverInfo(android.content.ComponentName(context, it), 0).directBootAware)
        }
    }

    @Test
    fun lockedBootThenBootKeepsCatchUp() {
        val graph = (context as ShiftWakeApp).graph
        cache.save(cached(now.minusSeconds(3600)))
        val soon = listOf(now.plusSeconds(5).toEpochMilli())
        runBlocking { SystemEventsReceiver().handle(context, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED), null).join() }
        assertEquals(soon, scheduledMillis())
        runBlocking { SystemEventsReceiver().handle(context, Intent(Intent.ACTION_BOOT_COMPLETED), null).join() }
        assertEquals(soon, scheduledMillis())
        assertNotNull(graph)
    }

    @Test
    fun firedAlarmIsNotRungAgainAsMissed() = runBlocking {
        cache.save(cached(now.minusSeconds(60)))
        scheduler.markFired()
        assertNull(scheduler.reschedule())
        assertTrue(scheduledMillis().isEmpty())
    }

    @Test
    fun missedUnfiredAlarmRingsOnReschedule() = runBlocking {
        everyDayEarly()
        cache.save(cached(now.minusSeconds(60)))
        val registered = scheduler.reschedule()
        assertEquals(listOf(now.plusSeconds(5).toEpochMilli()), scheduledMillis())
        assertEquals(false, registered!!.fired)
    }

    @Test
    fun revokedExactAlarmPermissionClearsCacheAndWarns() = runBlocking {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        everyDayEarly()
        scheduler.reschedule()
        assertNotNull(cache.load())
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(false)

        assertNull(scheduler.reschedule())
        assertTrue(scheduledMillis().isEmpty())
        assertNull(cache.load())
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val channels = shadowOf(nm).allNotifications.map { it.channelId }
        assertTrue(channels.toString(), "alarm_problem" in channels)
        assertTrue("next_alarm" !in channels)

        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertNotNull(scheduler.reschedule())
        assertEquals(1, scheduledMillis().size)
        assertTrue("alarm_problem" !in shadowOf(nm).allNotifications.map { it.channelId })
    }

    @Test
    fun catchUpSurvivesBackToBackReschedules() {
        everyDayEarly()
        cache.save(cached(now.minusSeconds(3600)))
        val soon = listOf(now.plusSeconds(5).toEpochMilli())
        listOf(Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED)
            .forEach {
                runBlocking { SystemEventsReceiver().handle(context, Intent(it), null).join() }
                assertEquals(it, soon, scheduledMillis())
            }
        assertEquals(now.minusSeconds(3600), cache.load()!!.originalTriggerAt)
    }

    @Test
    fun holidaySkippedOnlyWhenSettingOn() = runBlocking {
        everyDayEarly()
        // The 19th is a holiday; the next Early alarm is then the 20th at 04:00.
        repo.upsertHoliday(Holiday(0, LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 19), null))
        val skipping = AlarmScheduler(context, repo, snoozes, clock, zone, null, cache, skipHolidays = { true })
        assertEquals(earlyAlarm.plusSeconds(86400), skipping.reschedule()!!.triggerAt)
        val ringing = AlarmScheduler(context, repo, snoozes, clock, zone, null, cache, skipHolidays = { false })
        assertEquals(earlyAlarm, ringing.reschedule()!!.triggerAt)
        // Unreadable preferences (before first unlock) fall back to skipping.
        val locked = AlarmScheduler(context, repo, snoozes, clock, zone, null, cache, skipHolidays = { error("locked") })
        assertEquals(earlyAlarm.plusSeconds(86400), locked.reschedule()!!.triggerAt)
    }

    @Test
    fun catchUpDroppedWhenItsDayIsNowAHoliday() = runBlocking {
        everyDayEarly()
        repo.upsertHoliday(Holiday(0, LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 19), null))
        cache.save(cached(now.minusSeconds(60)))
        // Skipping: the missed 19th alarm is dropped; the next real one is the 20th.
        val skipping = AlarmScheduler(context, repo, snoozes, clock, zone, null, cache, skipHolidays = { true })
        assertEquals(earlyAlarm.plusSeconds(86400), skipping.reschedule()!!.triggerAt)
        // Not skipping: it still rings as a catch-up.
        cache.save(cached(now.minusSeconds(60)))
        val ringing = AlarmScheduler(context, repo, snoozes, clock, zone, null, cache, skipHolidays = { false })
        assertEquals(now.plusSeconds(5), ringing.reschedule()!!.triggerAt)
    }
}
