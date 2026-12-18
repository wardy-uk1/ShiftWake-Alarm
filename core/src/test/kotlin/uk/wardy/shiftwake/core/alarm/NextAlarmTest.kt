package uk.wardy.shiftwake.core.alarm

import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.model.Source
import uk.wardy.shiftwake.core.rota.RotaResolver
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class NextAlarmTest {

    private val zone = ZoneId.of("Europe/London")

    private fun type(id: Long, code: String, start: String, end: String, offset: Int, working: Boolean = true) =
        ShiftType(
            id = id, name = code, shortCode = code, colorArgb = 0xFF000000.toInt(),
            start = LocalTime.parse(start), end = LocalTime.parse(end),
            alarmOffsetMinutes = offset, ringtoneUri = null, vibrate = true,
            snoozeMinutes = 5, maxSnoozes = 3, isWorking = working,
        )

    private val early = type(1, "E", "05:00", "13:00", 60)
    private val late = type(2, "L", "14:00", "22:00", 60)
    private val night = type(3, "N", "22:00", "06:00", 120)
    private val spring = type(5, "S", "01:30", "09:00", 0)
    private val allTypes = listOf(early, late, night, spring).associateBy { it.id }

    private fun resolver(
        pattern: List<Long>,
        anchor: LocalDate,
        overrides: List<DayOverride> = emptyList(),
        skips: Set<LocalDate> = emptySet(),
    ) = RotaResolver(allTypes, Cycle(anchor, pattern), overrides.groupBy { it.date }, skips)

    private fun at(s: String) = ZonedDateTime.parse("$s[Europe/London]")

    @Test
    fun simpleEarly() {
        val r = resolver(listOf(1), LocalDate.of(2026, 12, 1))
        val a = assertNotNull(nextAlarm(r, at("2026-12-18T20:00:00Z"), zone))
        assertEquals(at("2026-12-19T04:00:00Z"), a.triggerAt)
        assertEquals(at("2026-12-19T05:00:00Z"), a.shiftStartsAt)
    }

    @Test
    fun passedAlarmIsNotRetroactive() {
        val r = resolver(listOf(1), LocalDate.of(2026, 12, 1))
        val a = assertNotNull(nextAlarm(r, at("2026-12-18T04:30:00Z"), zone))
        assertEquals(at("2026-12-19T04:00:00Z"), a.triggerAt)
    }

    @Test
    fun skipExcluded() {
        val r = resolver(listOf(1), LocalDate.of(2026, 12, 1), skips = setOf(LocalDate.of(2026, 12, 19)))
        val a = assertNotNull(nextAlarm(r, at("2026-12-18T20:00:00Z"), zone))
        assertEquals(at("2026-12-20T04:00:00Z"), a.triggerAt)
    }

    @Test
    fun nightAcrossClockChange() {
        val r = resolver(listOf(3), LocalDate.of(2026, 3, 1))
        val a = assertNotNull(nextAlarm(r, at("2026-03-28T12:00:00Z"), zone))
        assertEquals(at("2026-03-28T20:00:00Z"), a.triggerAt)
        val end = shiftEnd(a.shift, zone)
        assertEquals(ZonedDateTime.parse("2026-03-29T06:00:00+01:00[Europe/London]"), end)
        assertEquals(1 * 3600, end.offset.totalSeconds)
    }

    @Test
    fun alarmFallsInSpringGap() {
        val r = resolver(listOf(5), LocalDate.of(2026, 3, 1))
        val a = assertNotNull(nextAlarm(r, at("2026-03-29T00:30:00Z"), zone))
        assertEquals(ZonedDateTime.parse("2026-03-29T02:30:00+01:00[Europe/London]"), a.triggerAt)
    }

    @Test
    fun overtimeSecondAlarm() {
        val day = LocalDate.of(2026, 12, 18)
        val ot = DayOverride(day, OverrideKind.OVERTIME, 2, null, null, null, Source.MANUAL)
        val r = resolver(listOf(1), LocalDate.of(2026, 12, 1), listOf(ot))
        val a = assertNotNull(nextAlarm(r, at("2026-12-18T04:30:00Z"), zone))
        assertEquals(at("2026-12-18T13:00:00Z"), a.triggerAt)
        assertEquals("L", a.shift.type.shortCode)
    }

    @Test
    fun noShiftsWithinHorizon() {
        val r = RotaResolver(allTypes, null, emptyMap(), emptySet())
        assertNull(nextAlarm(r, at("2026-12-18T20:00:00Z"), zone))
    }
}
