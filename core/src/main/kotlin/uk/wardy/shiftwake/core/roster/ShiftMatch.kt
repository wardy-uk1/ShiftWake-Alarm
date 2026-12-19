package uk.wardy.shiftwake.core.roster

import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** What one roster entry means: a kind, a shift type or custom times, and how sure we are. */
internal class Outcome(val kind: OverrideKind, val typeId: Long?, val start: LocalTime?, val end: LocalTime?, val confidence: Confidence)

/**
 * A start/end pair becomes a SWAP with the working type whose start is within 30 minutes (HIGH), else custom
 * times (LOW). Shared by the line parser and the grid parser.
 */
internal fun matchRange(types: List<ShiftType>, start: LocalTime, end: LocalTime): Outcome {
    val best = types.filter { it.isWorking }
        .map { it to minuteDistance(it.start, start) }
        .filter { it.second <= 30 }
        .minByOrNull { it.second }
    return if (best != null) Outcome(OverrideKind.SWAP, best.first.id, null, null, Confidence.HIGH)
    else Outcome(OverrideKind.SWAP, null, start, end, Confidence.LOW)
}

private fun minuteDistance(a: LocalTime, b: LocalTime): Int {
    val d = abs(a.toSecondOfDay() - b.toSecondOfDay()) / 60
    return minOf(d, 1440 - d)
}

/** The date with this day and month in the year (last, this or next) nearest [today]; null if it doesn't exist. */
internal fun nearestYearDate(today: LocalDate, day: Int, month: Int): LocalDate? =
    (today.year - 1..today.year + 1)
        .mapNotNull { y -> runCatching { LocalDate.of(y, month, day) }.getOrNull() }
        .minByOrNull { abs(ChronoUnit.DAYS.between(today, it)) }

/** Whole word, not touching letters, digits or a slash (so "N/A" and "E/L" never match N or E). */
internal fun wordPattern(w: String, ignoreCase: Boolean = true) = Regex(
    "(?<![\\p{L}\\p{N}/])" + Regex.escape(w) + "(?![\\p{L}\\p{N}/])",
    if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet(),
)

internal val OFF_WORDS = listOf("Off", "RD", "Rest Day")
internal val LEAVE_WORDS = listOf("AL", "Leave")
internal const val SICK_WORD = "Sick"

/** A clock time, or null when out of range; with [endOfDay], "24:00" is accepted as 00:00 the next day. */
internal fun clockTime(hour: Int, minute: Int, endOfDay: Boolean = false): LocalTime? {
    if (endOfDay && hour == 24 && minute == 0) return LocalTime.MIDNIGHT
    return if (hour in 0..23 && minute in 0..59) LocalTime.of(hour, minute) else null
}
