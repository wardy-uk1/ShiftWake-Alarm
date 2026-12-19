package uk.wardy.shiftwake.backup

import android.content.SharedPreferences
import androidx.room.withTransaction
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
import uk.wardy.shiftwake.update.PREF_UPDATE_AUTO_CHECK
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

    /** What the live rota holds now, for the confirmation dialog. */
    suspend fun currentCounts(): BackupCounts = withContext(Dispatchers.IO) {
        val days = db.overrides().getAll().map { it.date }.toSet() + db.skips().getAll().map { it.date }
        BackupCounts(db.shiftTypes().getAll().size, db.cycle().get() != null, days.size, db.holidays().getAll().size, db.notes().getAll().size)
    }

    /**
     * Throws if anything fails before the transaction commits (nothing has changed then). Once it has
     * committed the restore is done: later problems (settings, sweep, re-planning) are logged and reported
     * in the result, never thrown. The whole apply step is non-cancellable, so leaving the screen can't leave
     * a committed database pointing at deleted sounds.
     */
    suspend fun restore(plan: BackupPlan): RestoreResult = withContext(NonCancellable + Dispatchers.IO) {
        val data = plan.file.data
        val copied = mutableListOf<String>()
        var committed = false
        val types: List<ShiftTypeEntity>
        try {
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
            committed = true
            types = rows
        } catch (e: Throwable) {
            if (!committed) copied.forEach { sounds.delete(it) }
            throw e
        }
        // Committed: from here on nothing may undo or fail the restore.
        val settingsApplied = attempt("settings") { writeSettings(data.settings) } == true
        attempt("sound sweep") { sounds.sweepUnused(types.mapNotNull { it.ringtoneUri }.toSet()) }
        attempt("re-plan") { afterRestore() }
        RestoreResult(settingsApplied)
    }

    private suspend fun <T> attempt(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        null
    } catch (e: Exception) {
        Log.w(TAG, "Restore: $what failed after the rota was restored", e)
        null
    }

    /** Writes only the keys present in the backup; returns false if the preferences couldn't be saved. */
    private fun writeSettings(s: SettingsDto): Boolean {
        val saved = settings.edit().apply {
            put(PREF_ROSTER_NAME, s.rosterName)
            put(PREF_SKIP_HOLIDAYS, s.skipAlarmsOnHolidays)
            put(PREF_THEME_MODE, s.themeMode)
            put(PREF_PAY_HOURLY_PENCE, s.payHourlyPence)
            put(PREF_PAY_OVERTIME_MODE, s.payOvertimeMode)
            put(PREF_PAY_OVERTIME_MULTIPLIER, s.payOvertimeMultiplier)
            put(PREF_PAY_OVERTIME_PENCE, s.payOvertimePence)
            put(PREF_ONBOARDED, s.onboarded)
            put(PREF_UPDATE_AUTO_CHECK, s.updateAutoCheck)
        }.commit()
        s.clockBackupEnabled?.let {
            clockBackup.enabled = it
            clockBackup.unsupported = false
        }
        return saved
    }

    private fun SharedPreferences.Editor.put(key: String, value: Any?) {
        when (value) {
            is String -> putString(key, value)
            is Boolean -> putBoolean(key, value)
            is Long -> putLong(key, value)
        }
    }

    private companion object {
        const val TAG = "BackupRestorer"
    }
}
