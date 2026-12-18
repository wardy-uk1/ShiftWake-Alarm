package uk.wardy.shiftwake.core.rota

import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ResolvedDay
import uk.wardy.shiftwake.core.model.ResolvedShift
import uk.wardy.shiftwake.core.model.ShiftType
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Resolves what happens on a date from the base [cycle] plus overrides.
 *
 * SWAP replaces the cycle shift, OVERTIME adds a shift, LEAVE/SICK/OFF replace the
 * day with no shift. A SWAP and an OVERTIME on the same date combine.
 */
class RotaResolver(
    private val types: Map<Long, ShiftType>,
    private val cycle: Cycle?,
    private val overrides: Map<LocalDate, List<DayOverride>>,
    private val skips: Set<LocalDate>,
) {
    fun resolveDay(date: LocalDate): ResolvedDay {
        val dayOverrides = overrides[date].orEmpty()
        val replacing = dayOverrides.firstOrNull { it.kind != OverrideKind.OVERTIME }
        val shifts = mutableListOf<ResolvedShift>()

        when (replacing?.kind) {
            null -> cycleType(date)?.let { shifts += shift(date, it, null, isOvertime = false) }
            OverrideKind.SWAP -> replacing.shiftTypeId?.let { types[it] }
                ?.let { shifts += shift(date, it, replacing, isOvertime = false) }
            else -> Unit // LEAVE, SICK, OFF: no shift
        }
        dayOverrides.filter { it.kind == OverrideKind.OVERTIME }.forEach { ot ->
            ot.shiftTypeId?.let { types[it] }?.let { shifts += shift(date, it, ot, isOvertime = true) }
        }

        val status = replacing?.kind?.takeIf { it != OverrideKind.SWAP }
        return ResolvedDay(
            date = date,
            shifts = shifts.filter { it.type.isWorking },
            status = status,
            fromOverride = dayOverrides.isNotEmpty(),
            alarmSkipped = date in skips,
        )
    }

    private fun cycleType(date: LocalDate): ShiftType? {
        val c = cycle ?: return null
        if (c.pattern.isEmpty()) return null
        val index = Math.floorMod(ChronoUnit.DAYS.between(c.anchorDate, date), c.pattern.size.toLong()).toInt()
        return types[c.pattern[index]]
    }

    private fun shift(date: LocalDate, type: ShiftType, override: DayOverride?, isOvertime: Boolean) =
        ResolvedShift(
            date = date,
            type = type,
            start = override?.customStart ?: type.start,
            end = override?.customEnd ?: type.end,
            isOvertime = isOvertime,
        )
}
