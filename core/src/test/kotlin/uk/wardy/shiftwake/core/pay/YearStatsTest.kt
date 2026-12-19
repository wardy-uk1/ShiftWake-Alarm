package uk.wardy.shiftwake.core.pay

import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.model.Source
import uk.wardy.shiftwake.core.rota.RotaResolver
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class YearStatsTest {
    private val zone = ZoneId.of("Europe/London")

    private fun type(id: Long, name: String, code: String, start: String, end: String, working: Boolean = true) =
        ShiftType(
            id = id, name = name, shortCode = code, colorArgb = 0, start = LocalTime.parse(start), end = LocalTime.parse(end),
            alarmOffsetMinutes = 60, ringtoneUri = null, vibrate = true, snoozeMinutes = 9, maxSnoozes = 3,
            isWorking = working, unpaidBreakMinutes = if (working) 30 else 0,
        )

    private val early = type(1, "Early", "E", "06:00", "14:15")
    private val late = type(2, "Late", "L", "14:00", "22:00")
    private val leave = type(5, "Leave", "AL", "00:00", "00:00", working = false)
    private val types = listOf(early, late, leave).associateBy { it.id }

    private fun swap(date: LocalDate, typeId: Long) = DayOverride(date, OverrideKind.SWAP, typeId, null, null, null, Source.MANUAL)
    private fun overtime(date: LocalDate, typeId: Long) = DayOverride(date, OverrideKind.OVERTIME, typeId, null, null, null, Source.MANUAL)
    private fun status(date: LocalDate, kind: OverrideKind) = DayOverride(date, kind, null, null, null, null, Source.MANUAL)

    private fun resolver(overrides: List<DayOverride>, holidays: List<Holiday> = emptyList()) =
        RotaResolver(types, null, overrides.groupBy { it.date }, emptySet(), holidays)

    private val rate = PaySettings(1250, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null)
    private val noRate = PaySettings(null, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null)
    private fun d(m: Int, day: Int) = LocalDate.of(2026, m, day)

    @Test
    fun countsAcrossYear() {
        val r = resolver(listOf(swap(d(1, 5), 1), swap(d(3, 9), 1), swap(d(12, 31), 1), swap(d(6, 2), 2), swap(LocalDate.of(2025, 12, 31), 1)))
        val s = yearStats(r, 2026, rate, zone)
        assertEquals(mapOf("E" to 3, "L" to 1), s.countsByCode)
        assertEquals(3 * 465L + 450L, s.totalWorkedMinutes) // the 2025 shift is outside the year
    }

    @Test
    fun overtimeCountedSeparately() {
        val r = resolver(listOf(swap(d(4, 1), 1), overtime(d(4, 1), 2), overtime(d(4, 2), 2)))
        val s = yearStats(r, 2026, rate, zone)
        assertEquals(mapOf("E" to 1, "+L" to 2), s.countsByCode)
        assertEquals(450L * 2, s.totalOvertimeMinutes)
        assertEquals(465L + 900L, s.totalWorkedMinutes)
    }

    @Test
    fun holidayLeaveSickCounted() {
        val r = resolver(
            listOf(status(d(5, 1), OverrideKind.LEAVE), status(d(5, 2), OverrideKind.LEAVE), status(d(5, 3), OverrideKind.SICK), swap(d(7, 2), 1)),
            listOf(Holiday(1, d(7, 1), d(7, 5), "Summer")),
        )
        val s = yearStats(r, 2026, rate, zone)
        assertEquals(5, s.holidayDays)
        assertEquals(2, s.leaveDays)
        assertEquals(1, s.sickDays)
        assertEquals(emptyMap(), s.countsByCode) // the shift on a holiday day is not worked
    }

    @Test
    fun payNullWithoutRate() {
        val r = resolver(listOf(swap(d(1, 5), 1)))
        assertNull(yearStats(r, 2026, noRate, zone).totalPayPence)
        val paid = yearStats(r, 2026, rate, zone).totalPayPence
        assertEquals(9688L, paid) // 7h45m at 12.50 = 96.875, rounded half up
    }

    @Test
    fun monthsAreTwelve() {
        val s = yearStats(resolver(emptyList()), 2026, rate, zone)
        assertEquals(12, s.months.size)
        assertEquals((1..12).toList(), s.months.map { it.month.monthValue })
        assertEquals(2026, s.year)
        assertNotNull(s.totalPayPence)
        assertEquals(0L, s.totalPayPence)
    }

    @Test
    fun userShiftCodedSIsNotSick() {
        val split = type(6, "Split", "S", "08:00", "12:00")
        val r = RotaResolver(types + (6L to split), null, listOf(swap(d(2, 3), 6), status(d(2, 4), OverrideKind.SICK)).groupBy { it.date }, emptySet(), emptyList())
        val s = yearStats(r, 2026, rate, zone)
        assertEquals(1, s.sickDays)
        assertEquals(mapOf("S" to 1), s.countsByCode)
    }

    private val fixedNoRate = PaySettings(1250, OvertimeMode.FIXED, BigDecimal("1.5"), null)

    @Test
    fun fixedWithoutOvertimeRateAndOvertimeGivesNullTotal() {
        val r = resolver(listOf(swap(d(1, 5), 1), overtime(d(1, 6), 2)))
        assertNull(yearStats(r, 2026, fixedNoRate, zone).totalPayPence)
    }

    @Test
    fun fixedWithoutOvertimeRateAndNoOvertimeGivesTotal() {
        val r = resolver(listOf(swap(d(1, 5), 1)))
        assertEquals(9688L, yearStats(r, 2026, fixedNoRate, zone).totalPayPence)
    }
}
