package uk.wardy.shiftwake.core.pay

import uk.wardy.shiftwake.core.rota.RotaResolver
import java.time.YearMonth
import java.time.ZoneId

/**
 * Totals for one calendar year, built from its twelve [MonthSummary]s. [countsByCode] counts worked shifts by
 * short code, with overtime shifts counted separately under "+<code>". [totalPayPence] is null when any month's
 * pay can't be worked out (no rate, or a FIXED overtime rate that is missing).
 */
data class YearStats(
    val year: Int,
    val months: List<MonthSummary>,
    val countsByCode: Map<String, Int>,
    val totalWorkedMinutes: Long,
    val totalOvertimeMinutes: Long,
    val holidayDays: Int,
    val leaveDays: Int,
    val sickDays: Int,
    val totalPayPence: Long?,
)

fun yearStats(resolver: RotaResolver, year: Int, settings: PaySettings, zone: ZoneId): YearStats {
    val months = (1..12).map { monthSummary(resolver, YearMonth.of(year, it), settings, zone) }
    val counts = linkedMapOf<String, Int>()
    for ((code, n) in months.flatMap { it.shiftCounts.entries }) counts[code] = (counts[code] ?: 0) + n
    val pays = months.map { it.totalPayPence }
    return YearStats(
        year = year,
        months = months,
        countsByCode = counts,
        totalWorkedMinutes = months.sumOf { it.normalMinutes + it.overtimeMinutes },
        totalOvertimeMinutes = months.sumOf { it.overtimeMinutes },
        holidayDays = months.sumOf { it.holidayDays },
        leaveDays = months.sumOf { it.leaveDays },
        sickDays = months.sumOf { it.sickDays },
        totalPayPence = if (pays.any { it == null }) null else pays.sumOf { it!! },
    )
}
