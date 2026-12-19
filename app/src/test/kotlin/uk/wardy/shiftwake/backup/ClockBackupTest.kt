package uk.wardy.shiftwake.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.wardy.shiftwake.alarm.CachedAlarm
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class ClockBackupTest {
    private val zone = ZoneId.of("Europe/London")
    private val now = Instant.parse("2026-12-18T22:00:00Z")

    private fun alarm(
        at: String,
        label: String = "Early",
        snooze: Int = 0,
        original: Instant? = null,
    ): CachedAlarm {
        val t = Instant.parse(at)
        return CachedAlarm(t, LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), snooze, label, originalTriggerAt = original ?: t)
    }

    private fun record(label: String, h: Int, m: Int, at: String) = BackupRecord(label, h, m, Instant.parse(at))

    @Test
    fun setsBackupTwoMinutesAfter() {
        val ops = ClockBackup.plan(alarm("2026-12-19T04:30:00Z"), now, zone, null, true)
        assertEquals(
            listOf(BackupOp.Set("ShiftWake: Early", 4, 32, Instant.parse("2026-12-19T04:32:00Z"))),
            ops,
        )
    }

    @Test
    fun noBackupBeyond24h() {
        // Target 24 h 2 min away: too far. Just inside 24 h is fine.
        assertTrue(ClockBackup.plan(alarm("2026-12-19T22:00:00Z"), now, zone, null, true).isEmpty())
        assertEquals(1, ClockBackup.plan(alarm("2026-12-19T21:57:00Z"), now, zone, null, true).size)
    }

    @Test
    fun noBackupForSnooze() {
        assertTrue(ClockBackup.plan(alarm("2026-12-19T04:39:00Z", snooze = 1), now, zone, null, true).isEmpty())
    }

    @Test
    fun noBackupForCatchUp() {
        val catchUp = alarm("2026-12-18T22:00:05Z", original = Instant.parse("2026-12-18T21:30:00Z"))
        assertTrue(ClockBackup.plan(catchUp, now, zone, null, true).isEmpty())
        val moved = alarm("2026-12-19T04:30:00Z", original = Instant.parse("2026-12-19T04:00:00Z"))
        assertTrue(ClockBackup.plan(moved, now, zone, null, true).isEmpty())
    }

    @Test
    fun replacesOldBackupWhenAlarmChanges() {
        val old = record("ShiftWake: Late", 13, 17, "2026-12-19T13:17:00Z")
        val ops = ClockBackup.plan(alarm("2026-12-19T04:30:00Z"), now, zone, old, true)
        assertEquals(
            listOf(
                BackupOp.Dismiss("ShiftWake: Late"),
                BackupOp.Set("ShiftWake: Early", 4, 32, Instant.parse("2026-12-19T04:32:00Z")),
            ),
            ops,
        )
    }

    @Test
    fun noDuplicateWhenUnchanged() {
        val same = record("ShiftWake: Early", 4, 32, "2026-12-19T04:32:00Z")
        assertTrue(ClockBackup.plan(alarm("2026-12-19T04:30:00Z"), now, zone, same, true).isEmpty())
    }

    @Test
    fun settingOffDismissesPending() {
        val pending = record("ShiftWake: Early", 4, 32, "2026-12-19T04:32:00Z")
        assertEquals(
            listOf(BackupOp.Dismiss("ShiftWake: Early")),
            ClockBackup.plan(alarm("2026-12-19T04:30:00Z"), now, zone, pending, false),
        )
        assertTrue(ClockBackup.plan(alarm("2026-12-19T04:30:00Z"), now, zone, null, false).isEmpty())
    }

    @Test
    fun backupCrossesMidnight() {
        val ops = ClockBackup.plan(alarm("2026-12-18T23:59:00Z"), now, zone, null, true)
        assertEquals(listOf(BackupOp.Set("ShiftWake: Early", 0, 1, Instant.parse("2026-12-19T00:01:00Z"))), ops)
    }

    @Test
    fun bstLocalTime() {
        val summerNow = Instant.parse("2026-07-01T20:00:00Z")
        val ops = ClockBackup.plan(alarm("2026-07-02T03:30:00Z"), summerNow, zone, null, true)
        // 03:30Z is 04:30 BST, so the backup is 04:32 local.
        assertEquals(listOf(BackupOp.Set("ShiftWake: Early", 4, 32, Instant.parse("2026-07-02T03:32:00Z"))), ops)
    }

    @Test
    fun noAlarmDismissesOldBackup() {
        val old = record("ShiftWake: Early", 4, 32, "2026-12-19T04:32:00Z")
        assertEquals(listOf(BackupOp.Dismiss("ShiftWake: Early")), ClockBackup.plan(null, now, zone, old, true))
        assertNull(ClockBackup.desired(null, now, zone, true))
    }

    @Test
    fun checkIsScheduled23hBeforeFarAlarmsOnly() {
        val far = alarm("2026-12-20T04:30:00Z")
        assertEquals(Instant.parse("2026-12-19T05:30:00Z"), ClockBackup.checkAt(far, now, true))
        assertNull(ClockBackup.checkAt(alarm("2026-12-19T04:30:00Z"), now, true))
        assertNull(ClockBackup.checkAt(far, now, false))
    }

    @Test
    fun noBackupWithoutFullScreen() {
        assertTrue(ClockBackup.plan(alarm("2026-12-19T04:30:00Z"), now, zone, null, true, fullScreenAllowed = false).isEmpty())
        val pending = record("ShiftWake: Early", 4, 32, "2026-12-19T04:32:00Z")
        assertEquals(
            listOf(BackupOp.Dismiss("ShiftWake: Early")),
            ClockBackup.plan(alarm("2026-12-19T04:30:00Z"), now, zone, pending, true, fullScreenAllowed = false),
        )
    }

    @Test
    fun springForwardNightNoEarlyBackup() {
        // Sat 28 Mar 2026 04:00 GMT. Sun 29 Mar 04:30 BST is 23 h 30 min away, but the Clock app would ring
        // at the next 04:32 on the wall, which is Saturday's, 23 h early.
        val satNow = Instant.parse("2026-03-28T04:00:00Z")
        val sun = alarm("2026-03-29T03:30:00Z")
        assertTrue(ClockBackup.plan(sun, satNow, zone, null, true).isEmpty())
        // After Saturday's 04:32 has passed, the next 04:32 is Sunday's.
        val later = Instant.parse("2026-03-28T05:00:00Z")
        assertEquals(
            listOf(BackupOp.Set("ShiftWake: Early", 4, 32, Instant.parse("2026-03-29T03:32:00Z"))),
            ClockBackup.plan(sun, later, zone, null, true),
        )
    }

    @Test
    fun fallBackNight() {
        // Sat 24 Oct 2026 07:00 BST; Sun 25 Oct 04:30 GMT (the day is 25 h long). Next wall 04:32 is Sunday's.
        val satNow = Instant.parse("2026-10-24T06:00:00Z")
        val sun = alarm("2026-10-25T04:30:00Z")
        assertEquals(
            listOf(BackupOp.Set("ShiftWake: Early", 4, 32, Instant.parse("2026-10-25T04:32:00Z"))),
            ClockBackup.plan(sun, satNow, zone, null, true),
        )
    }
}
