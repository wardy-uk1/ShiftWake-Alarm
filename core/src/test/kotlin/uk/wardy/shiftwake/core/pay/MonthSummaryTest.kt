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
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MonthSummaryTest {
    private val zone = ZoneId.of("Europe/London")
    private val dec = YearMonth.of(2026, 12)

    private fun type(id: Long, name: String, code: String, start: String, end: String, working: Boolean = true) =
        ShiftType(
            id = id, name = name, shortCode = code, colorArgb = 0, start = LocalTime.parse(start), end = LocalTime.parse(end),
            alarmOffsetMinutes = 60, ringtoneUri = null, vibrate = true, snoozeMinutes = 9, maxSnoozes = 3,
            isWorking = working, unpaidBreakMinutes = if (working) 30 else 0,
        )

    private val early = type(1, "Early", "E", "06:00", "14:15")
    private val late = type(2, "Late", "L", "14:00", "22:00")
    private val night = type(3, "Night", "N", "22:00", "06:00")
    private val night2 = type(4, "Night21", "N", "21:00", "05:00")
    private val leave = type(5, "Leave", "AL", "00:00", "00:00", working = false)
    private val types = listOf(early, late, night, night2, leave).associateBy { it.id }

    private fun swap(date: LocalDate, typeId: Long) =
        DayOverride(date, OverrideKind.SWAP, typeId, null, null, null, Source.MANUAL)

    private fun overtime(date: LocalDate, typeId: Long?, start: LocalTime? = null, end: LocalTime? = null) =
        DayOverride(date, OverrideKind.OVERTIME, typeId, start, end, null, Source.MANUAL)

    private fun resolver(overrides: List<DayOverride>, holidays: List<Holiday> = emptyList()) =
        RotaResolver(types, null, overrides.groupBy { it.date }, emptySet(), holidays)

    private val d = { day: Int -> LocalDate.of(2026, 12, day) }
    private val rate = PaySettings(1250, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null)

    @Test
    fun early0600to1415WithBreakIs7h45m() {
        val s = monthSummary(resolver(listOf(swap(d(1), 1))), dec, rate, zone)
        assertEquals(465L, s.normalMinutes)
        assertEquals(0L, s.overtimeMinutes)
        val day = s.days.single()
        assertEquals(d(1), day.date)
        assertEquals("E", day.shiftCode)
        assertEquals(465L, day.paidMinutes)
        assertEquals(mapOf("E" to 1), s.shiftCounts)
    }

    @Test
    fun nightAcrossMidnight() {
        val s = monthSummary(resolver(listOf(swap(d(1), 3))), dec, rate, zone)
        assertEquals(450L, s.normalMinutes) // 8h - 30 min
    }

    @Test
    fun nightAcrossClockChangeUsesRealDuration() {
        // Clocks go forward at 01:00 on 29 Mar 2026, so 21:00 -> 05:00 is 7 h real; minus the 30 min break.
        val mar28 = LocalDate.of(2026, 3, 28)
        val s = monthSummary(resolver(listOf(swap(mar28, 4))), YearMonth.of(2026, 3), rate, zone)
        assertEquals(390L, s.normalMinutes)
    }

    private val mixed = listOf(swap(d(1), 1), overtime(d(2), 2))

    @Test
    fun overtimeMultiplier() {
        val s = monthSummary(resolver(mixed), dec, rate, zone)
        assertEquals(465L, s.normalMinutes)
        assertEquals(450L, s.overtimeMinutes)
        assertEquals(9688L, s.normalPayPence) // 9687.5 rounds half up
        assertEquals(14063L, s.overtimePayPence) // 7.5 h x 1250 x 1.5 = 14062.5
        assertEquals(23751L, s.totalPayPence)
    }

    @Test
    fun overtimeFixed() {
        val s = monthSummary(resolver(mixed), dec, PaySettings(1250, OvertimeMode.FIXED, BigDecimal("1.5"), 2000), zone)
        assertEquals(15000L, s.overtimePayPence)
        assertEquals(24688L, s.totalPayPence)
    }

    @Test
    fun overtimeSame() {
        val s = monthSummary(resolver(mixed), dec, PaySettings(1250, OvertimeMode.SAME, BigDecimal("1.5"), null), zone)
        assertEquals(9375L, s.overtimePayPence)
        assertEquals(19063L, s.totalPayPence)
    }

    @Test
    fun noRateGivesNullPay() {
        val s = monthSummary(resolver(mixed), dec, PaySettings(null, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null), zone)
        assertEquals(465L, s.normalMinutes)
        assertEquals(450L, s.overtimeMinutes)
        assertNull(s.normalPayPence)
        assertNull(s.overtimePayPence)
        assertNull(s.totalPayPence)
        s.days.forEach { assertNull(it.payPence) }
    }

    @Test
    fun holidayDaysExcluded() {
        val overrides = listOf(swap(d(1), 1), swap(d(2), 1), swap(d(3), 1), overtime(d(2), 2),
            DayOverride(d(4), OverrideKind.LEAVE, 5, null, null, null, Source.MANUAL))
        val s = monthSummary(resolver(overrides, listOf(Holiday(1, d(2), d(2), null))), dec, rate, zone)
        assertEquals(930L, s.normalMinutes) // 1 Dec and 3 Dec only
        assertEquals(0L, s.overtimeMinutes) // the overtime on the holiday is excluded too
        assertEquals(listOf(d(1), d(3)), s.days.map { it.date })
        assertEquals(mapOf("E" to 2), s.shiftCounts)
        assertEquals(1, s.holidayDays)
        assertEquals(1, s.leaveDays)
    }

    @Test
    fun monthBoundaryByStartDate() {
        val overrides = listOf(swap(LocalDate.of(2026, 11, 30), 3), swap(d(31), 3))
        val r = resolver(overrides)
        val nov = monthSummary(r, YearMonth.of(2026, 11), rate, zone)
        val dec = monthSummary(r, dec, rate, zone)
        val jan = monthSummary(r, YearMonth.of(2027, 1), rate, zone)
        assertEquals(450L, nov.normalMinutes) // starts 30 Nov, ends 1 Dec: November's
        assertEquals(450L, dec.normalMinutes) // only the 31 Dec night
        assertEquals(0L, jan.normalMinutes) // the 31 Dec night ends on 1 Jan but belongs to December
    }

    @Test
    fun roundingHalfUpToPenny() {
        // 465 min at 12.50/h is 96.875 -> 96.88; at 12.49/h it is 96.79750 -> 96.80.
        val s = monthSummary(resolver(listOf(swap(d(1), 1))), dec, PaySettings(1249, OvertimeMode.SAME, BigDecimal("1.5"), null), zone)
        assertEquals(9680L, s.normalPayPence)
        val half = monthSummary(resolver(listOf(swap(d(1), 1))), dec, rate, zone)
        assertEquals(9688L, half.normalPayPence)
        assertEquals(9688L, half.days.single().payPence)
    }

    @Test
    fun customTimeShiftUsesCustomBreak30() {
        val s = monthSummary(resolver(listOf(overtime(d(5), null, LocalTime.of(8, 0), LocalTime.of(12, 0)))), dec, rate, zone)
        assertEquals(210L, s.overtimeMinutes) // 4 h - 30 min
        assertEquals(mapOf("+C" to 1), s.shiftCounts)
    }

    @Test
    fun fixedOvertimeWithoutRateGivesNullOvertimeAndTotal() {
        val s = monthSummary(resolver(mixed), dec, PaySettings(1250, OvertimeMode.FIXED, BigDecimal("1.5"), null), zone)
        assertEquals(9688L, s.normalPayPence)
        assertNull(s.overtimePayPence)
        assertNull(s.totalPayPence)
        assertNull(s.days.single { it.isOvertime }.payPence)
        assertEquals(9688L, s.days.single { !it.isOvertime }.payPence)
        // No overtime worked: nothing is missing.
        val none = monthSummary(resolver(listOf(swap(d(1), 1))), dec, PaySettings(1250, OvertimeMode.FIXED, BigDecimal("1.5"), null), zone)
        assertEquals(0L, none.overtimePayPence)
        assertEquals(9688L, none.totalPayPence)
    }

    @Test
    fun rowsSumToTotals() {
        val overrides = (1..13).map { swap(d(it), 1) } + overtime(d(14), 2)
        val s = monthSummary(resolver(overrides), dec, rate, zone)
        assertEquals(125938L, s.normalPayPence)
        assertEquals(s.normalPayPence, s.days.filter { !it.isOvertime }.sumOf { it.payPence!! })
        assertEquals(s.overtimePayPence, s.days.filter { it.isOvertime }.sumOf { it.payPence!! })
        // Largest remainder: every row is 96.87 or 96.88, and the first 7 (equal remainders) get the extra penny.
        assertEquals(listOf(9688L, 9688L, 9688L, 9688L, 9688L, 9688L, 9688L, 9687L, 9687L, 9687L, 9687L, 9687L, 9687L),
            s.days.filter { !it.isOvertime }.map { it.payPence })
    }
}
