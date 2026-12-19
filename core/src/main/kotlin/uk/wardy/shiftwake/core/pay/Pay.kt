package uk.wardy.shiftwake.core.pay

import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.rota.RotaResolver
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

enum class OvertimeMode { MULTIPLIER, FIXED, SAME }

/**
 * Pay settings. Money is in pence. A null [hourlyRatePence] means "not set", so no pay is worked out.
 * In FIXED mode a null [overtimeRatePence] means the overtime rate is missing: overtime pay (and so the
 * total) is null whenever overtime was worked.
 */
data class PaySettings(
    val hourlyRatePence: Long?,
    val overtimeMode: OvertimeMode,
    val overtimeMultiplier: BigDecimal = BigDecimal("1.5"),
    val overtimeRatePence: Long? = null,
)

/** One paid shift; [payPence] is null when no rate is set. */
data class DayPay(
    val date: LocalDate,
    val shiftCode: String,
    val paidMinutes: Long,
    val isOvertime: Boolean,
    val payPence: Long?,
)

/**
 * Totals for one calendar month. [shiftCounts] is worked shifts by short code ("+code" for overtime shifts);
 * [holidayDays] are days inside a holiday, [leaveDays] and [sickDays] are LEAVE and SICK days.
 */
data class MonthSummary(
    val month: YearMonth,
    val days: List<DayPay>,
    val normalMinutes: Long,
    val overtimeMinutes: Long,
    val normalPayPence: Long?,
    val overtimePayPence: Long?,
    val totalPayPence: Long?,
    val shiftCounts: Map<String, Int>,
    val holidayDays: Int,
    val leaveDays: Int,
    val sickDays: Int,
)

private val MINUTES_PER_HOUR = BigDecimal(60)

/** Pay for [minutes] at [ratePence] an hour, to the nearest penny (half up); rounding happens only here. */
private fun payFor(minutes: Long, ratePence: BigDecimal): Long =
    BigDecimal(minutes).multiply(ratePence).divide(MINUTES_PER_HOUR, 0, RoundingMode.HALF_UP).longValueExact()

/** The overtime rate in pence per hour, or null when it can't be worked out (FIXED mode without a rate). */
private fun overtimeRate(settings: PaySettings, rate: Long): BigDecimal? = when (settings.overtimeMode) {
    OvertimeMode.MULTIPLIER -> BigDecimal(rate).multiply(settings.overtimeMultiplier)
    OvertimeMode.FIXED -> settings.overtimeRatePence?.let { BigDecimal(it) }
    OvertimeMode.SAME -> BigDecimal(rate)
}

/**
 * Splits [total] pence across rows whose exact (unrounded) pay is [exact], by the largest-remainder method:
 * each row gets the floor of its exact share, then the rows with the largest remainders get one more penny
 * each (earlier rows first on ties) until the rows add up to [total].
 */
private fun allocate(exact: List<BigDecimal>, total: Long): List<Long> {
    val floors = exact.map { it.setScale(0, RoundingMode.FLOOR).longValueExact() }
    var missing = (total - floors.sum()).toInt().coerceIn(0, exact.size)
    val order = exact.indices.sortedWith(compareByDescending<Int> { exact[it].subtract(BigDecimal(floors[it])) }.thenBy { it })
    val result = floors.toMutableList()
    for (i in order) {
        if (missing == 0) break
        result[i] += 1
        missing--
    }
    return result
}

/**
 * Hours and pay for [month]. A shift belongs to the month it starts in. Days inside a holiday count as
 * not worked (their shifts are excluded). Paid minutes are the real elapsed time (DST-aware) minus the
 * shift type's unpaid break, never below zero.
 */
fun monthSummary(resolver: RotaResolver, month: YearMonth, settings: PaySettings, zone: ZoneId): MonthSummary {
    class Worked(val date: LocalDate, val code: String, val minutes: Long, val overtime: Boolean)

    val worked = mutableListOf<Worked>()
    val counts = linkedMapOf<String, Int>()
    fun count(key: String) { counts[key] = (counts[key] ?: 0) + 1 }
    var holidayDays = 0
    var leaveDays = 0
    var sickDays = 0
    val rate = settings.hourlyRatePence

    for (dayOfMonth in 1..month.lengthOfMonth()) {
        val resolved = resolver.resolveDay(month.atDay(dayOfMonth))
        if (resolved.holiday != null) {
            holidayDays++
            continue
        }
        when (resolved.status) {
            OverrideKind.LEAVE -> leaveDays++
            OverrideKind.SICK -> sickDays++
            else -> Unit
        }
        for (shift in resolved.shifts) {
            val startAt = ZonedDateTime.of(shift.date, shift.start, zone)
            val endDate = if (shift.end.isAfter(shift.start)) shift.date else shift.date.plusDays(1)
            val endAt = ZonedDateTime.of(endDate, shift.end, zone)
            val paid = (Duration.between(startAt, endAt).toMinutes() - shift.type.unpaidBreakMinutes).coerceAtLeast(0)
            worked += Worked(shift.date, shift.type.shortCode, paid, shift.isOvertime)
            count(if (shift.isOvertime) "+${shift.type.shortCode}" else shift.type.shortCode)
        }
    }

    val normal = worked.filter { !it.overtime }
    val overtime = worked.filter { it.overtime }
    val normalMinutes = normal.sumOf { it.minutes }
    val overtimeMinutes = overtime.sumOf { it.minutes }
    val otRate = rate?.let { overtimeRate(settings, it) }

    /** Exact pay per row in pence (unrounded), or null when the rate is unknown. */
    fun exact(rows: List<Worked>, perHour: BigDecimal?) =
        perHour?.let { r -> rows.map { BigDecimal(it.minutes).multiply(r).divide(MINUTES_PER_HOUR, 20, RoundingMode.HALF_UP) } }

    val normalPay = rate?.let { payFor(normalMinutes, BigDecimal(it)) }
    val overtimePay = if (overtimeMinutes == 0L) normalPay?.let { 0L } else otRate?.let { payFor(overtimeMinutes, it) }
    val normalShares = normalPay?.let { allocate(exact(normal, BigDecimal(rate))!!, it) }
    val overtimeShares = if (otRate != null && overtimePay != null) allocate(exact(overtime, otRate)!!, overtimePay) else null

    val days = (worked.indices).map { i ->
        val w = worked[i]
        val share = if (w.overtime) overtimeShares?.get(overtime.indexOf(w)) else normalShares?.get(normal.indexOf(w))
        DayPay(w.date, w.code, w.minutes, w.overtime, share)
    }
    return MonthSummary(
        month, days, normalMinutes, overtimeMinutes, normalPay, overtimePay,
        if (normalPay != null && overtimePay != null) normalPay + overtimePay else null,
        counts, holidayDays, leaveDays, sickDays,
    )
}
