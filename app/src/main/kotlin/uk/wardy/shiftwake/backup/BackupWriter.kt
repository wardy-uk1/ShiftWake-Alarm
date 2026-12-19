package uk.wardy.shiftwake.backup

import android.content.SharedPreferences
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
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
import java.io.OutputStream
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val backupJson = Json { ignoreUnknownKeys = true }

/**
 * Writes a backup: a zip with `backup.json` and the own-music sounds. The alarm caches are not saved;
 * they are rebuilt after a restore.
 */
class BackupWriter(
    private val db: ShiftWakeDb,
    private val sounds: SoundStore,
    private val settings: SharedPreferences,
    private val clockBackup: ClockBackupStore,
    private val appVersion: String,
    private val clock: Clock,
) {
    fun suggestedName(zone: ZoneId): String = "ShiftWake-backup-${LocalDate.now(clock.withZone(zone))}.swbackup"

    /**
     * Writes the backup to [out] on Dispatchers.IO and finishes the zip; the caller closes [out]. The backup
     * is built and checked with the reader's own rules first: if it couldn't be restored, or is over the size
     * limits, a [BackupException] says why and nothing is written.
     */
    suspend fun write(out: OutputStream) = withContext(Dispatchers.IO) {
        val snap = db.withTransaction {
            Snapshot(
                db.shiftTypes().getAll(), db.cycle().get(), db.overrides().getAll(),
                db.skips().getAll(), db.holidays().getAll(), db.notes().getAll(),
            )
        }
        // Sound files are read outside the transaction, after their sizes are checked.
        val files = snap.types.mapNotNull { sounds.fileFor(it.ringtoneUri)?.takeIf { f -> f.isFile } }.associateBy { it.name }
        if (files.size + 1 > MAX_BACKUP_ENTRIES) {
            throw tooBig("Can't back up: you have too many sounds (over ${MAX_BACKUP_ENTRIES - 1}). Remove some and try again.")
        }
        if (files.values.any { it.length() > MAX_BACKUP_SOUND_BYTES }) {
            throw tooBig("Can't back up: a sound is too large (over 20 MB). Remove it and try again.")
        }
        if (files.values.sumOf { it.length() } > MAX_BACKUP_BYTES) throw tooBig(SOUNDS_TOO_LARGE)
        val soundFiles = files.mapValues { it.value.readBytes() }

        val types = snap.types.map { t ->
            val file = sounds.fileFor(t.ringtoneUri)?.takeIf { it.isFile }
            ShiftTypeDto(
                t.id, t.name, t.shortCode, t.colorArgb, t.start.toBackup(), t.end.toBackup(), t.alarmOffsetMinutes,
                ringtoneUri = if (sounds.owns(t.ringtoneUri)) null else t.ringtoneUri,
                sound = file?.name,
                vibrate = t.vibrate, snoozeMinutes = t.snoozeMinutes, maxSnoozes = t.maxSnoozes,
                isWorking = t.isWorking, unpaidBreakMinutes = t.unpaidBreakMinutes,
            )
        }
        val data = BackupData(
            shiftTypes = types,
            cycle = snap.cycle?.let { CycleDto(it.anchorDate.toString(), it.toModel().pattern) },
            overrides = snap.overrides.map {
                OverrideDto(it.id, it.date.toString(), it.kind, it.shiftTypeId, it.customStart?.toBackup(), it.customEnd?.toBackup(), it.note, it.source)
            },
            skips = snap.skips.map { it.date.toString() },
            holidays = snap.holidays.map { HolidayDto(it.id, it.start.toString(), it.end.toString(), it.name) },
            notes = snap.notes.map { NoteDto(it.date.toString(), it.text, it.updatedAt) },
            settings = readSettings(),
        )
        val file = BackupFile(
            BACKUP_FORMAT, BACKUP_VERSION, clock.instant().truncatedTo(ChronoUnit.SECONDS).toString(), appVersion, data,
        )
        try {
            BackupReader.validate(file, soundFiles.keys)
        } catch (e: BackupException) {
            throw BackupException(
                BackupException.Kind.INVALID, "Can't back up: your data has a problem (${e.detail ?: e.message})", e, e.detail,
            )
        }
        val json = backupJson.encodeToString(BackupFile.serializer(), file).toByteArray(Charsets.UTF_8)
        if (json.size > MAX_BACKUP_JSON_BYTES || json.size + soundFiles.values.sumOf { it.size.toLong() } > MAX_BACKUP_BYTES) {
            throw tooBig(SOUNDS_TOO_LARGE)
        }

        val zip = ZipOutputStream(out)
        zip.putNextEntry(ZipEntry(BACKUP_JSON))
        zip.write(json)
        zip.closeEntry()
        soundFiles.forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(BACKUP_SOUNDS_DIR + name))
            zip.write(bytes)
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()
    }

    private class Snapshot(
        val types: List<ShiftTypeEntity>, val cycle: CycleEntity?, val overrides: List<OverrideEntity>,
        val skips: List<SkipEntity>, val holidays: List<HolidayEntity>, val notes: List<DayNoteEntity>,
    )

    private fun tooBig(message: String) = BackupException(BackupException.Kind.TOO_BIG, message)

    /** Reads each setting that is present with the right type; anything else is left out. */
    private fun readSettings(): SettingsDto {
        val all = try { settings.all } catch (e: Exception) { emptyMap() }
        return SettingsDto(
            rosterName = all[PREF_ROSTER_NAME] as? String,
            skipAlarmsOnHolidays = all[PREF_SKIP_HOLIDAYS] as? Boolean,
            themeMode = all[PREF_THEME_MODE] as? String,
            payHourlyPence = all[PREF_PAY_HOURLY_PENCE] as? Long,
            payOvertimeMode = all[PREF_PAY_OVERTIME_MODE] as? String,
            payOvertimeMultiplier = all[PREF_PAY_OVERTIME_MULTIPLIER] as? String,
            payOvertimePence = all[PREF_PAY_OVERTIME_PENCE] as? Long,
            clockBackupEnabled = clockBackup.enabled,
            updateAutoCheck = all[PREF_UPDATE_AUTO_CHECK] as? Boolean,
            onboarded = all[PREF_ONBOARDED] as? Boolean,
        )
    }

    private companion object {
        const val SOUNDS_TOO_LARGE = "Can't back up: your sounds are too large (over 50 MB). Remove a sound and try again."
    }
}
