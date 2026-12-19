package uk.wardy.shiftwake.data

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import java.time.LocalTime

/** The six built-in shift types, inserted when the database is first created. */
object Seed {
    val types: List<ShiftTypeEntity> = listOf(
        type("Early", "E", 0xFF4F8FC0.toInt(), "05:00", "13:00", working = true),
        type("Late", "L", 0xFFC08A4F.toInt(), "13:00", "21:00", working = true),
        type("Night", "N", 0xFF7B6BB5.toInt(), "21:00", "05:00", working = true),
        type("Off", "O", 0xFF6B7280.toInt(), "00:00", "00:00", working = false),
        type("Leave", "AL", 0xFF5FA37A.toInt(), "00:00", "00:00", working = false),
        type("Sick", "S", 0xFFB5646B.toInt(), "00:00", "00:00", working = false),
    )

    private fun type(name: String, code: String, color: Int, start: String, end: String, working: Boolean) =
        ShiftTypeEntity(
            id = 0, name = name, shortCode = code, colorArgb = color,
            start = LocalTime.parse(start), end = LocalTime.parse(end),
            alarmOffsetMinutes = 60, ringtoneUri = null, vibrate = true,
            snoozeMinutes = 9, maxSnoozes = 3, isWorking = working,
            unpaidBreakMinutes = if (working) 30 else 0,
        )

    val callback = object : RoomDatabase.Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            types.forEach { t ->
                db.execSQL(
                    "INSERT INTO shift_type (name, shortCode, colorArgb, start, `end`, alarmOffsetMinutes, " +
                        "ringtoneUri, vibrate, snoozeMinutes, maxSnoozes, isWorking, unpaidBreakMinutes) " +
                        "VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?)",
                    arrayOf<Any>(
                        t.name, t.shortCode, t.colorArgb, t.start.toSecondOfDay(), t.end.toSecondOfDay(),
                        t.alarmOffsetMinutes, if (t.vibrate) 1 else 0, t.snoozeMinutes, t.maxSnoozes,
                        if (t.isWorking) 1 else 0, t.unpaidBreakMinutes,
                    ),
                )
            }
        }
    }
}
