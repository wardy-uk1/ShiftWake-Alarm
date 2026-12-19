package uk.wardy.shiftwake.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.model.Source
import java.time.LocalDate
import java.time.LocalTime

@Entity(tableName = "shift_type")
data class ShiftTypeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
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
    @ColumnInfo(defaultValue = "30") val unpaidBreakMinutes: Int = 30,
) {
    fun toModel() = ShiftType(
        id, name, shortCode, colorArgb, start, end, alarmOffsetMinutes,
        ringtoneUri, vibrate, snoozeMinutes, maxSnoozes, isWorking, unpaidBreakMinutes,
    )
}

fun ShiftType.toEntity() = ShiftTypeEntity(
    id, name, shortCode, colorArgb, start, end, alarmOffsetMinutes,
    ringtoneUri, vibrate, snoozeMinutes, maxSnoozes, isWorking, unpaidBreakMinutes,
)

/** The single stored cycle (row id is always 1). [pattern] is a comma-separated list of shift type ids. */
@Entity(tableName = "cycle")
data class CycleEntity(
    @PrimaryKey val id: Int = SINGLE_ID,
    val anchorDate: LocalDate,
    val pattern: String,
) {
    fun toModel() = Cycle(
        anchorDate,
        if (pattern.isEmpty()) emptyList() else pattern.split(",").map { it.toLong() },
    )

    companion object {
        const val SINGLE_ID = 1
    }
}

fun Cycle.toEntity() = CycleEntity(anchorDate = anchorDate, pattern = pattern.joinToString(","))

@Entity(tableName = "day_override", indices = [Index("date")])
data class OverrideEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: LocalDate,
    val kind: OverrideKind,
    val shiftTypeId: Long?,
    val customStart: LocalTime?,
    val customEnd: LocalTime?,
    val note: String?,
    val source: Source,
) {
    fun toModel() = DayOverride(date, kind, shiftTypeId, customStart, customEnd, note, source)
}

fun DayOverride.toEntity() = OverrideEntity(
    date = date, kind = kind, shiftTypeId = shiftTypeId,
    customStart = customStart, customEnd = customEnd, note = note, source = source,
)

@Entity(tableName = "skip")
data class SkipEntity(@PrimaryKey val date: LocalDate)

/** An inclusive holiday range; dates are stored as epoch days through [Converters]. */
@Entity(tableName = "holidays")
data class HolidayEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val start: LocalDate,
    val end: LocalDate,
    val name: String?,
) {
    fun toModel() = Holiday(id, start, end, name)
}

fun Holiday.toEntity() = HolidayEntity(id, start, end, name)

/** The user's free-text note for one date; [updatedAt] is epoch milliseconds. */
@Entity(tableName = "day_notes")
data class DayNoteEntity(
    @PrimaryKey val date: LocalDate,
    val text: String,
    val updatedAt: Long,
)
