package uk.wardy.shiftwake.backup

import android.content.SharedPreferences
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.wardy.shiftwake.PREF_SKIP_HOLIDAYS
import uk.wardy.shiftwake.PREF_THEME_MODE
import uk.wardy.shiftwake.data.CycleEntity
import uk.wardy.shiftwake.data.DayNoteEntity
import uk.wardy.shiftwake.data.HolidayEntity
import uk.wardy.shiftwake.data.OverrideEntity
import uk.wardy.shiftwake.data.ShiftTypeEntity
import uk.wardy.shiftwake.data.ShiftWakeDb
import uk.wardy.shiftwake.data.SkipEntity
import uk.wardy.shiftwake.ui.importer.PREF_ROSTER_NAME
import uk.wardy.shiftwake.ui.onboarding.PREF_ONBOARDED
import uk.wardy.shiftwake.ui.onboarding.SoundStore
import uk.wardy.shiftwake.ui.pay.PREF_PAY_HOURLY_PENCE
import uk.wardy.shiftwake.ui.pay.PREF_PAY_OVERTIME_MODE
import uk.wardy.shiftwake.ui.pay.PREF_PAY_OVERTIME_MULTIPLIER
import uk.wardy.shiftwake.ui.pay.PREF_PAY_OVERTIME_PENCE
import java.time.LocalDate

/**
 * Applies a validated [BackupPlan]: sounds first (under new names), then every rota table in one
 * transaction (keeping the backup's ids), then settings, then a sweep of unused sounds and [afterRestore]
 * (re-plan the alarm and the Clock-app backup). If anything fails before the transaction commits, nothing
 * changes and the newly copied sounds are deleted.
 */
class BackupRestorer(
    private val db: ShiftWakeDb,
    private val sounds: SoundStore,
    private val settings: SharedPreferences,
    private val clockBackup: ClockBackupStore,
    /** Test hook, called after each [Stage]; a throw there fails the restore at that point. */
    private val onStage: (Stage) -> Unit = {},
    private val afterRestore: suspend () -> Unit = {},
) {
    enum class Stage { SOUNDS_COPIED, ROWS_WRITTEN }

    suspend fun restore(plan: BackupPlan) {
        val data = plan.file.data
        val copied = mutableListOf<String>()
        withContext(Dispatchers.IO) {
            val types = try {
                val soundUris = plan.sounds.mapValues { (name, bytes) ->
                    sounds.store(name.substringAfter("__", name), bytes).also { copied += it }
                }
                onStage(Stage.SOUNDS_COPIED)
                val rows = data.shiftTypes.map { t ->
                    ShiftTypeEntity(
                        t.id, t.name, t.shortCode, t.colorArgb, t.start.toBackupTime(), t.end.toBackupTime(), t.alarmOffsetMinutes,
                        t.sound?.let { soundUris.getValue(it) } ?: t.ringtoneUri,
                        t.vibrate, t.snoozeMinutes, t.maxSnoozes, t.isWorking, t.unpaidBreakMinutes,
                    )
                }
                db.withTransaction {
                    db.shiftTypes().clear()
                    db.cycle().clear()
                    db.overrides().clear()
                    db.skips().clear()
                    db.holidays().clear()
                    db.notes().clear()
                    rows.forEach { db.shiftTypes().upsert(it) }
                    data.cycle?.let { db.cycle().set(CycleEntity(anchorDate = LocalDate.parse(it.anchorDate), pattern = it.pattern.joinToString(","))) }
                    data.overrides.forEach { o ->
                        db.overrides().insert(
                            OverrideEntity(
                                o.id, LocalDate.parse(o.date), o.kind, o.shiftTypeId,
                                o.customStart?.toBackupTime(), o.customEnd?.toBackupTime(), o.note, o.source,
                            ),
                        )
                    }
                    data.skips.forEach { db.skips().add(SkipEntity(LocalDate.parse(it))) }
                    data.holidays.forEach { db.holidays().upsert(HolidayEntity(it.id, LocalDate.parse(it.start), LocalDate.parse(it.end), it.name)) }
                    data.notes.forEach { db.notes().upsert(DayNoteEntity(LocalDate.parse(it.date), it.text, it.updatedAt)) }
                    onStage(Stage.ROWS_WRITTEN)
                }
                rows
            } catch (e: Throwable) {
                copied.forEach { sounds.delete(it) }
                throw e
            }
            writeSettings(data.settings)
            sounds.sweepUnused(types.mapNotNull { it.ringtoneUri }.toSet())
        }
        afterRestore()
    }

    private fun writeSettings(s: SettingsDto) {
        settings.edit().apply {
            putOrRemove(PREF_ROSTER_NAME, s.rosterName)
            putOrRemove(PREF_SKIP_HOLIDAYS, s.skipAlarmsOnHolidays)
            putOrRemove(PREF_THEME_MODE, s.themeMode)
            putOrRemove(PREF_PAY_HOURLY_PENCE, s.payHourlyPence)
            putOrRemove(PREF_PAY_OVERTIME_MODE, s.payOvertimeMode)
            putOrRemove(PREF_PAY_OVERTIME_MULTIPLIER, s.payOvertimeMultiplier)
            putOrRemove(PREF_PAY_OVERTIME_PENCE, s.payOvertimePence)
            putOrRemove(PREF_ONBOARDED, s.onboarded)
        }.commit()
        clockBackup.enabled = s.clockBackupEnabled ?: true
        clockBackup.unsupported = false
    }

    private fun SharedPreferences.Editor.putOrRemove(key: String, value: Any?) {
        when (value) {
            null -> remove(key)
            is String -> putString(key, value)
            is Boolean -> putBoolean(key, value)
            is Long -> putLong(key, value)
        }
    }
}
