package uk.wardy.shiftwake.backup

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.pay.OvertimeMode
import uk.wardy.shiftwake.data.MAX_NOTE_LENGTH
import uk.wardy.shiftwake.importer.ImportException
import uk.wardy.shiftwake.importer.readBounded
import uk.wardy.shiftwake.ui.theme.ThemeMode
import java.io.IOException
import java.io.InputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.zip.ZipInputStream

/**
 * Reads and validates a backup. Pure: nothing is written anywhere; the result is a [BackupPlan] or a
 * [BackupException]. Sizes are bounded as they are read (50 MB in all, 5 MB of JSON, 20 MB a sound), and
 * any entry name that could escape the sounds folder is refused.
 */
object BackupReader {
    fun read(input: InputStream, zone: ZoneId = ZoneId.of("Europe/London")): BackupPlan {
        val entries = readEntries(input)
        val jsonBytes = entries[BACKUP_JSON] ?: throw BackupException(BackupException.Kind.NOT_A_BACKUP, "That isn't a ShiftWake backup file.")
        val file = decode(jsonBytes.toString(Charsets.UTF_8))
        val sounds = entries.filterKeys { it.startsWith(BACKUP_SOUNDS_DIR) }.mapKeys { it.key.removePrefix(BACKUP_SOUNDS_DIR) }
        validate(file, sounds.keys)
        val used = file.data.shiftTypes.mapNotNull { it.sound }.toSet()
        return BackupPlan(file, sounds.filterKeys { it in used })
    }

    private fun readEntries(input: InputStream): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        var total = 0L
        var count = 0
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    if (isUnsafe(name)) throw BackupException(BackupException.Kind.UNSAFE, "That backup file isn't safe to open.")
                    if (e.isDirectory) continue
                    if (++count > MAX_BACKUP_ENTRIES) throw BackupException(BackupException.Kind.TOO_BIG, "That backup file has too many files.")
                    val limit = when {
                        name == BACKUP_JSON -> MAX_BACKUP_JSON_BYTES
                        name.startsWith(BACKUP_SOUNDS_DIR) && name.length > BACKUP_SOUNDS_DIR.length && '/' !in name.removePrefix(BACKUP_SOUNDS_DIR) ->
                            MAX_BACKUP_SOUND_BYTES
                        else -> throw BackupException(BackupException.Kind.NOT_A_BACKUP, "That isn't a ShiftWake backup file.")
                    }
                    if (name in out) throw BackupException(BackupException.Kind.INVALID, "That backup file is damaged.")
                    val data = try {
                        readBounded(zip, limit)
                    } catch (_: ImportException) {
                        throw BackupException(BackupException.Kind.TOO_BIG, "That backup file is too big.")
                    }
                    total += data.size
                    if (total > MAX_BACKUP_BYTES) throw BackupException(BackupException.Kind.TOO_BIG, "That backup file is too big.")
                    out[name] = data
                }
            }
        } catch (e: IOException) {
            throw BackupException(BackupException.Kind.NOT_A_BACKUP, "That isn't a ShiftWake backup file.", e)
        }
        return out
    }

    /** Zip-slip: absolute paths, drive letters, backslashes or any ".." segment. */
    private fun isUnsafe(name: String): Boolean =
        name.startsWith("/") || '\\' in name || ':' in name || name.split('/').any { it == ".." }

    private fun decode(text: String): BackupFile {
        val root = try {
            backupJson.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            throw BackupException(BackupException.Kind.NOT_A_BACKUP, "That isn't a ShiftWake backup file.", e)
        }
        if (root["format"]?.jsonPrimitive?.content != BACKUP_FORMAT) {
            throw BackupException(BackupException.Kind.NOT_A_BACKUP, "That isn't a ShiftWake backup file.")
        }
        val version = try { root["version"]?.jsonPrimitive?.int } catch (e: Exception) { null }
            ?: throw invalid("It has no version.")
        if (version > BACKUP_VERSION) {
            throw BackupException(BackupException.Kind.TOO_NEW, "This backup was made by a newer version of ShiftWake. Update the app and try again.")
        }
        if (version < 1) throw invalid("Its version is wrong.")
        return try {
            backupJson.decodeFromJsonElement(BackupFile.serializer(), root)
        } catch (e: SerializationException) {
            throw BackupException(BackupException.Kind.INVALID, "That backup file is damaged or incomplete.", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException(BackupException.Kind.INVALID, "That backup file is damaged or incomplete.", e)
        }
    }

    internal fun invalid(why: String) =
        BackupException(BackupException.Kind.INVALID, "That backup file is damaged or incomplete. $why", detail = why)

    /** Throws [BackupException] (INVALID) unless [file] can be restored given the sound files present. */
    internal fun validate(file: BackupFile, soundNames: Set<String>) {
        try {
            checkAll(file, soundNames)
        } catch (e: BackupException) {
            throw e
        } catch (e: DateTimeParseException) {
            throw BackupException(BackupException.Kind.INVALID, "That backup file has a date or time that can't be read.", e)
        } catch (e: RuntimeException) {
            throw BackupException(BackupException.Kind.INVALID, "That backup file is damaged or incomplete.", e)
        }
    }

    private fun checkAll(file: BackupFile, soundNames: Set<String>) {
        Instant.parse(file.createdAt)
        val d = file.data
        val typeIds = d.shiftTypes.map { it.id }
        if (typeIds.toSet().size != typeIds.size) throw invalid("Shift type ids repeat.")
        d.shiftTypes.forEach { t ->
            t.start.toBackupTime()
            t.end.toBackupTime()
            if (t.sound != null) {
                if (t.ringtoneUri != null) throw invalid("A shift type has two sounds.")
                if (t.sound !in soundNames) throw invalid("A sound file is missing.")
            }
        }
        val known = typeIds.toSet()
        d.cycle?.let { c ->
            LocalDate.parse(c.anchorDate)
            if (c.pattern.any { it !in known }) throw invalid("The cycle uses a shift type that isn't there.")
        }
        val overrideIds = d.overrides.map { it.id }
        if (overrideIds.toSet().size != overrideIds.size) throw invalid("Changed-day ids repeat.")
        d.overrides.forEach { o ->
            LocalDate.parse(o.date)
            val start = o.customStart?.toBackupTime()
            val end = o.customEnd?.toBackupTime()
            if (o.shiftTypeId != null && o.shiftTypeId !in known) throw invalid("A changed day uses a shift type that isn't there.")
            if ((o.kind == OverrideKind.SWAP || o.kind == OverrideKind.OVERTIME) && o.shiftTypeId == null && (start == null || end == null)) {
                throw invalid("A changed day has no shift.")
            }
        }
        d.skips.forEach { LocalDate.parse(it) }
        val holidayIds = d.holidays.map { it.id }
        if (holidayIds.toSet().size != holidayIds.size) throw invalid("Holiday ids repeat.")
        d.holidays.forEach { h ->
            if (LocalDate.parse(h.start).isAfter(LocalDate.parse(h.end))) throw invalid("A holiday ends before it starts.")
        }
        d.notes.forEach { n ->
            LocalDate.parse(n.date)
            if (n.text.length > MAX_NOTE_LENGTH) throw invalid("A note is too long.")
        }
        if (d.notes.map { it.date }.toSet().size != d.notes.size) throw invalid("A day has two notes.")
        val s = d.settings
        if (s.themeMode != null && ThemeMode.entries.none { it.stored == s.themeMode }) throw invalid("The theme setting is wrong.")
        if (s.payOvertimeMode != null && OvertimeMode.entries.none { it.name == s.payOvertimeMode }) throw invalid("The overtime setting is wrong.")
        s.payOvertimeMultiplier?.let { BigDecimal(it) }
        if ((s.payHourlyPence ?: 0) < 0 || (s.payOvertimePence ?: 0) < 0) throw invalid("A pay setting is negative.")
    }
}
