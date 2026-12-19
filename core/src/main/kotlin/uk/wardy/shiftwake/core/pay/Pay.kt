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
 * A null [overtimeRatePence] in FIXED mode falls back to the normal hourly rate.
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
 * Totals for one calendar month. [counts] is by shift short code, plus "Holiday" (days inside a holiday),
 * "AL" (leave days) and "S" (sick days).
 */
data class MonthSummary(
    val month: YearMonth,
    val days: List<DayPay>,
    val normalMinutes: Long,
    val overtimeMinutes: Long,
    val normalPayPence: Long?,
    val overtimePayPence: Long?,
    val totalPayPence: Long?,
    val counts: Map<String, Int>,
)

private val MINUTES_PER_HOUR = BigDecimal(60)

/** Pay for [minutes] at [ratePence] an hour, to the nearest penny (half up); rounding happens only here. */
private fun payFor(minutes: Long, ratePence: BigDecimal): Long =
    BigDecimal(minutes).multiply(ratePence).divide(MINUTES_PER_HOUR, 0, RoundingMode.HALF_UP).longValueExact()

private fun overtimeRate(settings: PaySettings, rate: Long): BigDecimal = when (settings.overtimeMode) {
    OvertimeMode.MULTIPLIER -> BigDecimal(rate).multiply(settings.overtimeMultiplier)
    OvertimeMode.FIXED -> BigDecimal(settings.overtimeRatePence ?: rate)
    OvertimeMode.SAME -> BigDecimal(rate)
}

/**
 * Hours and pay for [month]. A shift belongs to the month it starts in. Days inside a holiday count as
 * not worked (their shifts are excluded). Paid minutes are the real elapsed time (DST-aware) minus the
 * shift type's unpaid break, never below zero.
 */
fun monthSummary(resolver: RotaResolver, month: YearMonth, settings: PaySettings, zone: ZoneId): MonthSummary {
    val days = mutableListOf<DayPay>()
    val counts = linkedMapOf<String, Int>()
    fun count(key: String) { counts[key] = (counts[key] ?: 0) + 1 }
    val rate = settings.hourlyRatePence

    for (dayOfMonth in 1..month.lengthOfMonth()) {
        val resolved = resolver.resolveDay(month.atDay(dayOfMonth))
        if (resolved.holiday != null) {
            count("Holiday")
            continue
        }
        when (resolved.status) {
            OverrideKind.LEAVE -> count("AL")
            OverrideKind.SICK -> count("S")
            else -> Unit
        }
        for (shift in resolved.shifts) {
            val startAt = ZonedDateTime.of(shift.date, shift.start, zone)
            val endDate = if (shift.end.isAfter(shift.start)) shift.date else shift.date.plusDays(1)
            val endAt = ZonedDateTime.of(endDate, shift.end, zone)
            val paid = (Duration.between(startAt, endAt).toMinutes() - shift.type.unpaidBreakMinutes).coerceAtLeast(0)
            val perShift = rate?.let { r ->
                payFor(paid, if (shift.isOvertime) overtimeRate(settings, r) else BigDecimal(r))
            }
            days += DayPay(shift.date, shift.type.shortCode, paid, shift.isOvertime, perShift)
            count(shift.type.shortCode)
        }
    }

    val normalMinutes = days.filter { !it.isOvertime }.sumOf { it.paidMinutes }
    val overtimeMinutes = days.filter { it.isOvertime }.sumOf { it.paidMinutes }
    val normalPay = rate?.let { payFor(normalMinutes, BigDecimal(it)) }
    val overtimePay = rate?.let { payFor(overtimeMinutes, overtimeRate(settings, it)) }
    return MonthSummary(
        month, days, normalMinutes, overtimeMinutes, normalPay, overtimePay,
        if (normalPay != null && overtimePay != null) normalPay + overtimePay else null,
        counts,
    )
}
