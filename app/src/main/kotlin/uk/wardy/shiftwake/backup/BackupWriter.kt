package uk.wardy.shiftwake.backup

import android.content.SharedPreferences
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import uk.wardy.shiftwake.PREF_SKIP_HOLIDAYS
import uk.wardy.shiftwake.PREF_THEME_MODE
import uk.wardy.shiftwake.data.ShiftWakeDb
import uk.wardy.shiftwake.ui.importer.PREF_ROSTER_NAME
import uk.wardy.shiftwake.ui.onboarding.PREF_ONBOARDED
import uk.wardy.shiftwake.ui.onboarding.SoundStore
import uk.wardy.shiftwake.ui.pay.PREF_PAY_HOURLY_PENCE
import uk.wardy.shiftwake.ui.pay.PREF_PAY_OVERTIME_MODE
import uk.wardy.shiftwake.ui.pay.PREF_PAY_OVERTIME_MULTIPLIER
import uk.wardy.shiftwake.ui.pay.PREF_PAY_OVERTIME_PENCE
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

    /** Writes the backup to [out] on Dispatchers.IO and finishes the zip; the caller closes [out]. */
    suspend fun write(out: OutputStream) = withContext(Dispatchers.IO) {
        val soundFiles = linkedMapOf<String, ByteArray>()
        val data = db.withTransaction {
            val types = db.shiftTypes().getAll().map { t ->
                val file = sounds.fileFor(t.ringtoneUri)?.takeIf { it.isFile }
                if (file != null) soundFiles.getOrPut(file.name) { file.readBytes() }
                ShiftTypeDto(
                    t.id, t.name, t.shortCode, t.colorArgb, t.start.toBackup(), t.end.toBackup(), t.alarmOffsetMinutes,
                    ringtoneUri = if (sounds.owns(t.ringtoneUri)) null else t.ringtoneUri,
                    sound = file?.name,
                    vibrate = t.vibrate, snoozeMinutes = t.snoozeMinutes, maxSnoozes = t.maxSnoozes,
                    isWorking = t.isWorking, unpaidBreakMinutes = t.unpaidBreakMinutes,
                )
            }
            BackupData(
                shiftTypes = types,
                cycle = db.cycle().get()?.let { CycleDto(it.anchorDate.toString(), it.toModel().pattern) },
                overrides = db.overrides().getAll().map {
                    OverrideDto(it.id, it.date.toString(), it.kind, it.shiftTypeId, it.customStart?.toBackup(), it.customEnd?.toBackup(), it.note, it.source)
                },
                skips = db.skips().getAll().map { it.date.toString() },
                holidays = db.holidays().getAll().map { HolidayDto(it.id, it.start.toString(), it.end.toString(), it.name) },
                notes = db.notes().getAll().map { NoteDto(it.date.toString(), it.text, it.updatedAt) },
                settings = readSettings(),
            )
        }
        val file = BackupFile(
            BACKUP_FORMAT, BACKUP_VERSION, clock.instant().truncatedTo(ChronoUnit.SECONDS).toString(), appVersion, data,
        )
        val zip = ZipOutputStream(out)
        zip.putNextEntry(ZipEntry(BACKUP_JSON))
        zip.write(backupJson.encodeToString(BackupFile.serializer(), file).toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        soundFiles.forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(BACKUP_SOUNDS_DIR + name))
            zip.write(bytes)
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()
    }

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
            onboarded = all[PREF_ONBOARDED] as? Boolean,
        )
    }
}
