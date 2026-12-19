package uk.wardy.shiftwake.alarm

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** A pending snooze: ring again at [at] for the shift that started at [shiftDate] [shiftStart]. */
data class Snooze(val at: Instant, val shiftDate: LocalDate, val shiftStart: LocalTime, val snoozeCount: Int)

/**
 * The single pending snooze, kept in device-protected storage so it can be read (and the alarm
 * restored) on LOCKED_BOOT_COMPLETED, before the user unlocks the phone.
 */
class SnoozeStore(context: Context) {
    private val prefs = context.createDeviceProtectedStorageContext()
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun set(at: Instant, shiftDate: LocalDate, shiftStart: LocalTime, snoozeCount: Int) {
        prefs.edit()
            .putLong(KEY_AT, at.toEpochMilli())
            .putLong(KEY_DATE, shiftDate.toEpochDay())
            .putInt(KEY_START, shiftStart.toSecondOfDay())
            .putInt(KEY_COUNT, snoozeCount)
            .commit()
    }

    fun get(): Snooze? {
        if (!prefs.contains(KEY_AT)) return null
        return Snooze(
            at = Instant.ofEpochMilli(prefs.getLong(KEY_AT, 0)),
            shiftDate = LocalDate.ofEpochDay(prefs.getLong(KEY_DATE, 0)),
            shiftStart = LocalTime.ofSecondOfDay(prefs.getInt(KEY_START, 0).toLong()),
            snoozeCount = prefs.getInt(KEY_COUNT, 0),
        )
    }

    fun clear() {
        prefs.edit().clear().commit()
    }

    private companion object {
        const val PREFS = "snooze"
        const val KEY_AT = "at"
        const val KEY_DATE = "shiftDate"
        const val KEY_START = "shiftStartSecond"
        const val KEY_COUNT = "snoozeCount"
    }
}
