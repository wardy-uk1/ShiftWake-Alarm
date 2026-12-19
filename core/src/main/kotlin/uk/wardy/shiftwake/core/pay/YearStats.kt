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
    for (day in months.flatMap { it.days }) {
        val key = if (day.isOvertime) "+${day.shiftCode}" else day.shiftCode
        counts[key] = (counts[key] ?: 0) + 1
    }
    val pays = months.map { it.totalPayPence }
    return YearStats(
        year = year,
        months = months,
        countsByCode = counts,
        totalWorkedMinutes = months.sumOf { it.normalMinutes + it.overtimeMinutes },
        totalOvertimeMinutes = months.sumOf { it.overtimeMinutes },
        holidayDays = months.sumOf { it.counts["Holiday"] ?: 0 },
        leaveDays = months.sumOf { it.counts["AL"] ?: 0 },
        sickDays = months.sumOf { it.counts["S"] ?: 0 },
        totalPayPence = if (pays.any { it == null }) null else pays.sumOf { it!! },
    )
}
