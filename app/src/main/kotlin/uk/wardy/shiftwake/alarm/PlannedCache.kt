package uk.wardy.shiftwake.alarm

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** The alarm last registered with AlarmManager; [label] is the shift type name. */
data class CachedAlarm(
    val triggerAt: Instant,
    val shiftDate: LocalDate,
    val shiftStart: LocalTime,
    val snoozeCount: Int,
    val label: String,
    /** Set by AlarmReceiver once this alarm has fired, so a later reschedule never re-rings it. */
    val fired: Boolean = false,
    /** The time the alarm was really due; differs from [triggerAt] only for a catch-up of a missed alarm. */
    val originalTriggerAt: Instant = triggerAt,
)

/** Identifies one ring: the shift (date and start second, as in the ALARM_FIRE extras) and its snooze count. */
data class FireId(val shiftDateEpochDay: Long, val shiftStartSecond: Int, val snoozeCount: Int)

/** Whether this cached alarm is the one [id] identifies. */
fun CachedAlarm.isFor(id: FireId): Boolean =
    shiftDate.toEpochDay() == id.shiftDateEpochDay && shiftStart.toSecondOfDay() == id.shiftStartSecond &&
        snoozeCount == id.snoozeCount

/**
 * Copy of the registered alarm in device-protected storage, so it can be restored on
 * LOCKED_BOOT_COMPLETED, before the credential-protected database is readable.
 */
class PlannedCache(context: Context) {
    private val prefs = context.createDeviceProtectedStorageContext()
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(p: CachedAlarm?) {
        val edit = prefs.edit().clear()
        if (p != null) {
            edit.putLong(KEY_AT, p.triggerAt.toEpochMilli())
                .putLong(KEY_DATE, p.shiftDate.toEpochDay())
                .putInt(KEY_START, p.shiftStart.toSecondOfDay())
                .putInt(KEY_COUNT, p.snoozeCount)
                .putString(KEY_LABEL, p.label)
                .putBoolean(KEY_FIRED, p.fired)
                .putLong(KEY_ORIGINAL, p.originalTriggerAt.toEpochMilli())
        }
        edit.commit()
    }

    fun load(): CachedAlarm? {
        if (!prefs.contains(KEY_AT)) return null
        return CachedAlarm(
            triggerAt = Instant.ofEpochMilli(prefs.getLong(KEY_AT, 0)),
            shiftDate = LocalDate.ofEpochDay(prefs.getLong(KEY_DATE, 0)),
            shiftStart = LocalTime.ofSecondOfDay(prefs.getInt(KEY_START, 0).toLong()),
            snoozeCount = prefs.getInt(KEY_COUNT, 0),
            label = prefs.getString(KEY_LABEL, "") ?: "",
            fired = prefs.getBoolean(KEY_FIRED, false),
            originalTriggerAt = Instant.ofEpochMilli(prefs.getLong(KEY_ORIGINAL, prefs.getLong(KEY_AT, 0))),
        )
    }

    companion object {
        /**
         * Held (across all instances: they share one preferences file) while the cache is read, decided on and
         * written, so marking a fire can never be overwritten by a decision made from the unfired entry.
         */
        val LOCK = Any()
        private const val PREFS = "planned_cache"
        private const val KEY_AT = "at"
        private const val KEY_DATE = "shiftDate"
        private const val KEY_START = "shiftStartSecond"
        private const val KEY_COUNT = "snoozeCount"
        private const val KEY_LABEL = "label"
        private const val KEY_FIRED = "fired"
        private const val KEY_ORIGINAL = "originalTriggerAt"
    }
}
