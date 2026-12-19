package uk.wardy.shiftwake.core.model

import java.time.LocalDate
import java.time.LocalTime

data class ShiftType(
    val id: Long,
    val name: String,
    val shortCode: String,
    val colorArgb: Int,
    val start: LocalTime,
    val end: LocalTime,
    val alarmOffsetMinutes: Int,
    val ringtoneUri: String?,
    val vibrate: Boolean,
    val snoozeMinutes: Int,
    val maxSnoozes: Int,
    val isWorking: Boolean,
    /** Minutes taken off each shift's length before pay and hours are worked out. */
    val unpaidBreakMinutes: Int = if (isWorking) 30 else 0,
) {
    companion object {
        /** The app accent colour (amber, 0xFFFFB300) as an ARGB int. */
        const val ACCENT_ARGB: Int = 0xFFFFB300.toInt()

        /** Synthetic type for an override with custom times and no shift type. */
        fun custom(start: LocalTime, end: LocalTime) = ShiftType(
            id = -1, name = "Custom", shortCode = "C", colorArgb = ACCENT_ARGB,
            start = start, end = end, alarmOffsetMinutes = 60, ringtoneUri = null,
            vibrate = true, snoozeMinutes = 9, maxSnoozes = 3, isWorking = true,
        )
    }
}

/** A repeating pattern of [ShiftType] ids; day 0 of the pattern is [anchorDate]. Off is a ShiftType. */
data class Cycle(val anchorDate: LocalDate, val pattern: List<Long>)

enum class OverrideKind { SWAP, OVERTIME, LEAVE, SICK, OFF }

enum class Source { MANUAL, IMPORT }

data class DayOverride(
    val date: LocalDate,
    val kind: OverrideKind,
    val shiftTypeId: Long?,
    val customStart: LocalTime?,
    val customEnd: LocalTime?,
    val note: String?,
    val source: Source,
)

/** A shift belongs to the [date] it starts on. */
data class ResolvedShift(
    val date: LocalDate,
    val type: ShiftType,
    val start: LocalTime,
    val end: LocalTime,
    val isOvertime: Boolean,
)

/** An inclusive range of holiday dates (start <= end). */
data class Holiday(val id: Long, val start: LocalDate, val end: LocalDate, val name: String?) {
    operator fun contains(date: LocalDate): Boolean = !date.isBefore(start) && !date.isAfter(end)
}

/** A free-text note the user attached to a date. */
data class DayNote(val date: LocalDate, val text: String)

data class ResolvedDay(
    val date: LocalDate,
    val shifts: List<ResolvedShift>,
    /** LEAVE, SICK or OFF when that override replaced the day; null otherwise (including SWAP and OVERTIME). */
    val status: OverrideKind?,
    val fromOverride: Boolean,
    val alarmSkipped: Boolean,
    /** The non-working cycle-slot type (e.g. Off) when the day has no working shift and no replacing override. */
    val restType: ShiftType? = null,
    /** The first holiday covering this date; the underlying shift is still resolved and shown. */
    val holiday: Holiday? = null,
    /** The user's note for this date, if any. */
    val note: String? = null,
)
