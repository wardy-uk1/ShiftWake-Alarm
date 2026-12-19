package uk.wardy.shiftwake.widget

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.model.Source
import uk.wardy.shiftwake.core.rota.RotaResolver
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class WidgetStateTest {
    private val zone = ZoneId.of("Europe/London")
    private val anchor = LocalDate.of(2026, 12, 18)

    private fun type(id: Long, name: String, start: String, end: String, working: Boolean) = ShiftType(
        id, name, name.take(1), 0, LocalTime.parse(start), LocalTime.parse(end), 60, null, true, 9, 3, working,
    )

    private val types = listOf(
        type(1, "Early", "05:00", "13:00", true),
        type(2, "Late", "13:00", "21:00", true),
        type(3, "Off", "00:00", "00:00", false),
    ).associateBy { it.id }

    private fun resolver(pattern: List<Long>, overrides: List<DayOverride> = emptyList()) =
        RotaResolver(types, Cycle(anchor, pattern), overrides.groupBy { it.date }, emptySet())

    private fun at(iso: String) = ZonedDateTime.ofInstant(Instant.parse(iso), zone)

    private val earlyOn19th = CachedAlarm(
        Instant.parse("2026-12-19T04:00:00Z"), LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 0, "Early",
    )

    @Test
    fun stateForNextShift() {
        // Tomorrow (Fri 18th) is a Late; the next shift is the day after.
        val state = widgetState(earlyOn19th, resolver(listOf(2, 1, 3)), at("2026-12-17T20:00:00Z"), zone)
        assertEquals(WidgetState("Early · Sat 19 Dec", "04:00", "05:00", "Tomorrow: Late"), state)
    }

    @Test
    fun tomorrowHiddenWhenNextShiftIsTomorrow() {
        val state = widgetState(earlyOn19th, resolver(listOf(3, 1, 2)), at("2026-12-18T20:00:00Z"), zone)
        assertEquals("", state.tomorrowLine)
    }

    @Test
    fun tomorrowListsOvertime() {
        val ot = DayOverride(anchor.plusDays(1), OverrideKind.OVERTIME, 2, null, null, null, Source.MANUAL)
        val state = widgetState(null, resolver(listOf(1), listOf(ot)), at("2026-12-18T03:00:00Z"), zone)
        assertEquals("Tomorrow: Early + Late", state.tomorrowLine)
    }

    @Test
    fun tomorrowOff() {
        val state = widgetState(earlyOn19th.copy(shiftDate = anchor), resolver(listOf(1, 3)), at("2026-12-18T03:00:00Z"), zone)
        assertEquals("Tomorrow: Off", state.tomorrowLine)
    }

    @Test
    fun tomorrowLeaveAndSick() {
        val leave = DayOverride(anchor.plusDays(1), OverrideKind.LEAVE, null, null, null, null, Source.MANUAL)
        val sick = leave.copy(kind = OverrideKind.SICK)
        val now = at("2026-12-18T03:00:00Z")
        assertEquals("Tomorrow: AL", widgetState(null, resolver(listOf(1), listOf(leave)), now, zone).tomorrowLine)
        assertEquals("Tomorrow: S", widgetState(null, resolver(listOf(1), listOf(sick)), now, zone).tomorrowLine)
    }

    @Test
    fun emptyRota() {
        val state = widgetState(null, resolver(emptyList()), at("2026-12-18T20:00:00Z"), zone)
        assertEquals(WidgetState("No alarms set", null, null, ""), state)
    }

    @Test
    fun snoozeShowsSnoozedLine() {
        val snooze = CachedAlarm(Instant.parse("2026-12-19T04:09:00Z"), LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 1, "Early")
        val state = widgetState(snooze, resolver(listOf(3, 1, 2)), at("2026-12-19T04:00:00Z"), zone)
        assertEquals("Snoozed: Early", state.nextShiftLine)
        assertEquals("04:09", state.alarmTime)
        assertEquals("05:00", state.startTime)
    }

    @Test
    fun lockedDbUsesCacheOnly() {
        val state = widgetState(earlyOn19th, null, at("2026-12-18T20:00:00Z"), zone)
        assertEquals(WidgetState("Early · Sat 19 Dec", "04:00", "05:00", ""), state)
    }

    @Test
    fun alarmTimeIsLocalInSummer() {
        val summer = CachedAlarm(Instant.parse("2026-07-01T03:00:00Z"), LocalDate.of(2026, 7, 1), LocalTime.of(5, 0), 0, "Early")
        assertEquals("04:00", widgetState(summer, null, at("2026-06-30T20:00:00Z"), zone).alarmTime)
    }

    @Test
    fun widgetTomorrowHoliday() {
        val h = Holiday(1, anchor.plusDays(1), anchor.plusDays(3), "Skiing")
        val r = RotaResolver(types, Cycle(anchor, listOf(1)), emptyMap(), emptySet(), listOf(h))
        val now = at("2026-12-18T03:00:00Z")
        assertEquals("Tomorrow: Holiday", widgetState(null, r, now, zone).tomorrowLine)
        // With the setting off the shift shows as usual.
        assertEquals("Tomorrow: Early", widgetState(null, r, now, zone, skipHolidays = false).tomorrowLine)
    }
}
