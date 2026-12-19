package uk.wardy.shiftwake.backup

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.Source
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

const val BACKUP_FORMAT = "shiftwake-backup"
const val BACKUP_VERSION = 1
const val BACKUP_JSON = "backup.json"
const val BACKUP_SOUNDS_DIR = "sounds/"

/** Largest whole backup, JSON and each sound inside it, in bytes. */
const val MAX_BACKUP_BYTES = 50L * 1024 * 1024
const val MAX_BACKUP_JSON_BYTES = 5L * 1024 * 1024
const val MAX_BACKUP_SOUND_BYTES = 20L * 1024 * 1024

/** Most files in a backup zip (backup.json and the sounds). */
const val MAX_BACKUP_ENTRIES = 100

private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")
private val DATE_LABEL = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

internal fun LocalTime.toBackup(): String = format(TIME_FORMAT)
internal fun String.toBackupTime(): LocalTime = LocalTime.parse(this, TIME_FORMAT)

/** "19 Dec 2026". */
fun LocalDate.toBackupLabel(): String = format(DATE_LABEL)

/** Why a backup file was refused. The message is plain English for the user. */
class BackupException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
    /** The specific problem, when [kind] is INVALID. */
    val detail: String? = null,
) : Exception(message, cause) {
    enum class Kind { NOT_A_BACKUP, TOO_NEW, TOO_BIG, UNSAFE, INVALID }
}

@Serializable
data class BackupFile(
    val format: String,
    val version: Int,
    /** ISO instant. */
    val createdAt: String,
    val appVersion: String,
    val data: BackupData,
)

@Serializable
data class BackupData(
    val shiftTypes: List<ShiftTypeDto>,
    val cycle: CycleDto?,
    val overrides: List<OverrideDto>,
    val skips: List<String>,
    val holidays: List<HolidayDto>,
    val notes: List<NoteDto>,
    val settings: SettingsDto,
)

/** [sound] names a file under `sounds/` in the zip (own music); [ringtoneUri] is any other ringtone. */
@Serializable
data class ShiftTypeDto(
    val id: Long,
    val name: String,
    val shortCode: String,
    val colorArgb: Int,
    val start: String,
    val end: String,
    val alarmOffsetMinutes: Int,
    val ringtoneUri: String?,
    val sound: String?,
    val vibrate: Boolean,
    val snoozeMinutes: Int,
    val maxSnoozes: Int,
    val isWorking: Boolean,
    val unpaidBreakMinutes: Int,
)

@Serializable
data class CycleDto(val anchorDate: String, val pattern: List<Long>)

@Serializable
data class OverrideDto(
    val id: Long,
    val date: String,
    val kind: OverrideKind,
    val shiftTypeId: Long?,
    val customStart: String?,
    val customEnd: String?,
    val note: String?,
    val source: Source,
)

@Serializable
data class HolidayDto(val id: Long, val start: String, val end: String, val name: String?)

@Serializable
data class NoteDto(val date: String, val text: String, val updatedAt: Long)

/** The settings; a null value means "not set" and is removed on restore. Names are the preference keys. */
@Serializable
data class SettingsDto(
    @SerialName("roster_name") val rosterName: String? = null,
    @SerialName("skip_alarms_on_holidays") val skipAlarmsOnHolidays: Boolean? = null,
    @SerialName("theme_mode") val themeMode: String? = null,
    @SerialName("pay_hourly_pence") val payHourlyPence: Long? = null,
    @SerialName("pay_overtime_mode") val payOvertimeMode: String? = null,
    @SerialName("pay_overtime_multiplier") val payOvertimeMultiplier: String? = null,
    @SerialName("pay_overtime_pence") val payOvertimePence: Long? = null,
    @SerialName("clock_backup_enabled") val clockBackupEnabled: Boolean? = null,
    @SerialName("update_auto_check") val updateAutoCheck: Boolean? = null,
    val onboarded: Boolean? = null,
)

/** A validated backup: the data, plus the bytes of every own-music sound it references, by zip file name. */
class BackupPlan(val file: BackupFile, val sounds: Map<String, ByteArray>) {
    fun counts(): BackupCounts {
        val d = file.data
        return BackupCounts(d.shiftTypes.size, d.cycle != null, (d.overrides.map { it.date }.toSet() + d.skips).size, d.holidays.size, d.notes.size)
    }

    fun summary(zone: java.time.ZoneId, current: BackupCounts) = BackupSummary(
        current, counts(), java.time.Instant.parse(file.createdAt).atZone(zone).toLocalDate(),
    )
}

/** How much rota data there is; "changed days" are the distinct dates with an override or a skip. */
data class BackupCounts(val shiftTypes: Int, val hasCycle: Boolean, val changedDays: Int, val holidays: Int, val notes: Int) {
    fun describe(): String =
        "${count(shiftTypes, "shift type")}, ${if (hasCycle) "a cycle" else "no cycle"}, ${count(changedDays, "changed day")}, " +
            "${count(holidays, "holiday")}, ${count(notes, "note")}"

    private fun count(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"
}

/** What a restore will replace, for the confirmation dialog. */
data class BackupSummary(val current: BackupCounts, val backup: BackupCounts, val createdOn: LocalDate) {
    fun message(): String =
        "This will replace your current data (${current.describe()}) with the backup from ${createdOn.toBackupLabel()} " +
            "(${backup.describe()}). Continue?"
}

/** [settingsApplied] is false if the settings couldn't be saved after the rota was restored. */
data class RestoreResult(val settingsApplied: Boolean)
