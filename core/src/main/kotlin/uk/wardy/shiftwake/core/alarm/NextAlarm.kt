package uk.wardy.shiftwake.core.alarm

import uk.wardy.shiftwake.core.model.ResolvedShift
import uk.wardy.shiftwake.core.rota.RotaResolver
import java.time.ZoneId
import java.time.ZonedDateTime

data class PlannedAlarm(
    val triggerAt: ZonedDateTime,
    val shift: ResolvedShift,
    val shiftStartsAt: ZonedDateTime,
)

/**
 * The earliest alarm strictly after [now], scanning from the day before [now]'s date
 * (a large offset can trigger the day before the shift) to [horizonDays] ahead.
 * Days with a skipped alarm are excluded, and so are holiday days when [skipHolidays] is true
 * (a shift belongs to the date it starts, so a night starting on the last holiday day is skipped). Uses only [zone], never the system default.
 */
fun nextAlarm(
    resolver: RotaResolver,
    now: ZonedDateTime,
    zone: ZoneId,
    horizonDays: Int = 60,
    skipHolidays: Boolean = true,
): PlannedAlarm? {
    val first = now.withZoneSameInstant(zone).toLocalDate().minusDays(1)
    return (0..horizonDays + 1)
        .map { first.plusDays(it.toLong()) }
        .map { resolver.resolveDay(it) }
        .filterNot { it.alarmSkipped || (skipHolidays && it.holiday != null) }
        .flatMap { it.shifts }
        .map { shift ->
            val startsAt = ZonedDateTime.of(shift.date, shift.start, zone)
            PlannedAlarm(startsAt.minusMinutes(shift.type.alarmOffsetMinutes.toLong()), shift, startsAt)
        }
        .filter { it.triggerAt.isAfter(now) }
        .minByOrNull { it.triggerAt }
}

/** End of [shift] in [zone]; an end at or before the start means the next day. */
fun shiftEnd(shift: ResolvedShift, zone: ZoneId): ZonedDateTime {
    val endDate = if (shift.end <= shift.start) shift.date.plusDays(1) else shift.date
    return ZonedDateTime.of(endDate, shift.end, zone)
}
