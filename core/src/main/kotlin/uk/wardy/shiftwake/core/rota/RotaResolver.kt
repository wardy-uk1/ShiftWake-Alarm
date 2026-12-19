package uk.wardy.shiftwake.core.rota

import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.Holiday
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
    private val holidays: List<Holiday> = emptyList(),
    private val notes: Map<LocalDate, String> = emptyMap(),
) {
    fun resolveDay(date: LocalDate): ResolvedDay {
        val dayOverrides = overrides[date].orEmpty()
        val replacing = dayOverrides.firstOrNull { it.kind != OverrideKind.OVERTIME }
        val shifts = mutableListOf<ResolvedShift>()

        when (replacing?.kind) {
            null -> cycleType(date)?.let { shifts += shift(date, it, null, isOvertime = false) }
            OverrideKind.SWAP -> typeFor(replacing)
                ?.let { shifts += shift(date, it, replacing, isOvertime = false) }
            else -> Unit // LEAVE, SICK, OFF: no shift
        }
        dayOverrides.filter { it.kind == OverrideKind.OVERTIME }.forEach { ot ->
            typeFor(ot)?.let { shifts += shift(date, it, ot, isOvertime = true) }
        }

        val working = shifts.filter { it.type.isWorking }
        val restType = if (replacing == null && working.isEmpty()) cycleType(date)?.takeIf { !it.isWorking } else null
        val status = replacing?.kind?.takeIf { it != OverrideKind.SWAP }
        return ResolvedDay(
            date = date,
            shifts = working,
            status = status,
            fromOverride = dayOverrides.isNotEmpty(),
            alarmSkipped = date in skips,
            restType = restType,
            holiday = holidays.firstOrNull { date in it },
            note = notes[date],
        )
    }

    /** The override's type, or a synthetic Custom type when only custom times are given. */
    private fun typeFor(o: DayOverride): ShiftType? {
        o.shiftTypeId?.let { return types[it] }
        val start = o.customStart ?: return null
        val end = o.customEnd ?: return null
        return ShiftType.custom(start, end)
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
