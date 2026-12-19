package uk.wardy.shiftwake.backup

import uk.wardy.shiftwake.awaitJobs
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.PREF_SKIP_HOLIDAYS
import uk.wardy.shiftwake.PREF_THEME_MODE
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.Source
import uk.wardy.shiftwake.data.DayNoteEntity
import uk.wardy.shiftwake.data.HolidayEntity
import uk.wardy.shiftwake.data.OverrideEntity
import uk.wardy.shiftwake.data.SkipEntity
import uk.wardy.shiftwake.data.toEntity
import uk.wardy.shiftwake.ui.importer.PREF_ROSTER_NAME
import uk.wardy.shiftwake.ui.onboarding.PREF_ONBOARDED
import uk.wardy.shiftwake.ui.pay.PREF_PAY_HOURLY_PENCE
import uk.wardy.shiftwake.ui.pay.PREF_PAY_OVERTIME_MODE
import uk.wardy.shiftwake.ui.pay.PREF_PAY_OVERTIME_MULTIPLIER
import uk.wardy.shiftwake.ui.pay.PREF_PAY_OVERTIME_PENCE
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class BackupTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val graph: AppGraph get() = (context as ShiftWakeApp).graph
    private val zone = ZoneId.of("Europe/London")
    private val backupClock = Clock.fixed(Instant.parse("2026-12-19T10:00:00Z"), java.time.ZoneOffset.UTC)

    private val soundBytes = ByteArray(5000) { (it * 7).toByte() }
    private val soundsDir get() = File(context.createDeviceProtectedStorageContext().filesDir, "sounds")

    @Before
    fun setUp() {
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun writer(clock: Clock = backupClock) =
        BackupWriter(graph.db, graph.sounds, graph.settings, graph.clockBackupStore, "0.1.0", clock)

    private fun restorer(onStage: (BackupRestorer.Stage) -> Unit = {}) =
        BackupRestorer(graph.db, graph.sounds, graph.settings, graph.clockBackupStore, onStage)

    private fun export(): ByteArray = ByteArrayOutputStream().also { out -> runBlocking { writer().write(out) } }.toByteArray()

    private fun read(bytes: ByteArray) = BackupReader.read(ByteArrayInputStream(bytes), zone)

    private fun zipOf(entries: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            entries.forEach { (name, data) ->
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                out[e.name] = z.readBytes()
            }
        }
        return out
    }

    /** Rewrites backup.json with [edit] and rezips. */
    private fun editJson(bytes: ByteArray, edit: (String) -> String): ByteArray {
        val files = unzip(bytes).toMutableMap()
        files["backup.json"] = edit(files.getValue("backup.json").toString(Charsets.UTF_8)).toByteArray()
        return zipOf(files)
    }

    private fun populate() = runBlocking {
        val db = graph.db
        // Seeded Early gets an own-music sound, Late an external ringtone.
        val own = graph.sounds.store("My Song.mp3", soundBytes)
        val types = db.shiftTypes().getAll()
        val early = types.first { it.name == "Early" }
        val late = types.first { it.name == "Late" }
        db.shiftTypes().upsert(early.copy(ringtoneUri = own))
        db.shiftTypes().upsert(late.copy(ringtoneUri = "content://settings/system/alarm_alert", alarmOffsetMinutes = 75))
        val night = types.first { it.name == "Night" }
        db.cycle().set(Cycle(LocalDate.of(2026, 12, 19), listOf(early.id, late.id, night.id)).toEntity())
        db.overrides().insert(
            OverrideEntity(date = LocalDate.of(2026, 12, 21), kind = OverrideKind.SWAP, shiftTypeId = late.id,
                customStart = null, customEnd = null, note = "swapped with Bob", source = Source.MANUAL),
        )
        db.overrides().insert(
            OverrideEntity(date = LocalDate.of(2026, 12, 22), kind = OverrideKind.OVERTIME, shiftTypeId = null,
                customStart = LocalTime.of(17, 30), customEnd = LocalTime.of(21, 0), note = null, source = Source.IMPORT),
        )
        db.overrides().insert(
            OverrideEntity(date = LocalDate.of(2026, 12, 23), kind = OverrideKind.LEAVE, shiftTypeId = null,
                customStart = null, customEnd = null, note = null, source = Source.MANUAL),
        )
        db.skips().add(SkipEntity(LocalDate.of(2026, 12, 20)))
        db.holidays().upsert(HolidayEntity(0, LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 9), "Ski trip"))
        db.holidays().upsert(HolidayEntity(0, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 1), null))
        db.notes().upsert(DayNoteEntity(LocalDate.of(2026, 12, 25), "Christmas Day, swap with Sam", 1_700_000_000_000))
        graph.settings.edit()
            .putString(PREF_ROSTER_NAME, "Jamie Rivers").putBoolean(PREF_SKIP_HOLIDAYS, false)
            .putString(PREF_THEME_MODE, "dark").putBoolean(PREF_ONBOARDED, true)
            .putLong(PREF_PAY_HOURLY_PENCE, 1234).putString(PREF_PAY_OVERTIME_MODE, "FIXED")
            .putString(PREF_PAY_OVERTIME_MULTIPLIER, "2.0").putLong(PREF_PAY_OVERTIME_PENCE, 1850)
            .commit()
        graph.clockBackupStore.enabled = false
    }

    private fun wipe() = runBlocking {
        val db = graph.db
        db.openHelper.writableDatabase.apply {
            listOf("shift_type", "cycle", "day_override", "skip", "holidays", "day_notes").forEach { execSQL("DELETE FROM $it") }
        }
        soundsDir.listFiles()?.forEach { it.delete() }
        graph.settings.edit().clear().commit()
        graph.clockBackupStore.enabled = true
    }

    /** Everything restore must reproduce; sound files are compared by display name and bytes, not by Uri. */
    private fun snapshot(): Map<String, Any?> = runBlocking {
        val db = graph.db
        fun sound(uri: String?): Any? = when {
            uri == null -> null
            graph.sounds.owns(uri) -> Triple("own", graph.sounds.nameOf(uri), File(android.net.Uri.parse(uri).path!!).readBytes().toList())
            else -> uri
        }
        mapOf(
            "types" to db.shiftTypes().getAll().map { it.copy(ringtoneUri = null) to sound(it.ringtoneUri) },
            "cycle" to db.cycle().get(),
            "overrides" to db.overrides().getAll(),
            "skips" to db.skips().getAll(),
            "holidays" to db.holidays().getAll(),
            "notes" to db.notes().getAll(),
            "prefs" to graph.settings.all.toMap(),
            "clockBackup" to graph.clockBackupStore.enabled,
        )
    }

    @Test
    fun roundTripRestoresEverything() = runBlocking {
        populate()
        val before = snapshot()
        val bytes = export()
        assertEquals(setOf("backup.json"), unzip(bytes).keys.filterNot { it.startsWith("sounds/") }.toSet())
        assertEquals(1, unzip(bytes).keys.count { it.startsWith("sounds/") })

        wipe()
        assertTrue(graph.db.shiftTypes().getAll().isEmpty())
        assertTrue(soundsDir.listFiles().isNullOrEmpty())

        restorer().restore(read(bytes))
        assertEquals(before, snapshot())
        // The restored own-music sound lives in the device-protected sounds dir.
        assertEquals(1, soundsDir.listFiles()!!.size)
    }

    @Test
    fun backupKeepsOnlyTheUpdateAutoCheckSetting() = runBlocking {
        graph.settings.edit().clear()
            .putBoolean(uk.wardy.shiftwake.update.PREF_UPDATE_AUTO_CHECK, false)
            .putLong(uk.wardy.shiftwake.update.PREF_UPDATE_LAST_CHECK, 12345L)
            .putString(uk.wardy.shiftwake.update.PREF_UPDATE_DISMISSED, "1.5.0")
            .putString(uk.wardy.shiftwake.update.PREF_UPDATE_LAST_SEEN, "1.5.0")
            .commit()
        val bytes = export()
        val settings = org.json.JSONObject(unzip(bytes).getValue("backup.json").toString(Charsets.UTF_8))
            .getJSONObject("data").getJSONObject("settings")
        assertEquals(false, settings.getBoolean("update_auto_check"))
        assertEquals(setOf("update_auto_check", "clock_backup_enabled"), settings.keys().asSequence().toSet())

        graph.settings.edit().clear().commit()
        restorer().restore(read(bytes))
        assertEquals(false, graph.updateStore.autoCheck)
        assertEquals(0L, graph.updateStore.lastCheckMs)
        assertEquals(null, graph.updateStore.dismissedVersion)
    }

    @Test
    fun exportFileNameIsDated() {
        assertEquals("ShiftWake-backup-2026-12-19.swbackup", writer().suggestedName(zone))
    }

    @Test
    fun exportJsonShape() {
        runBlocking { populate() }
        val json = unzip(export()).getValue("backup.json").toString(Charsets.UTF_8)
        val root = org.json.JSONObject(json)
        assertEquals("shiftwake-backup", root.getString("format"))
        assertEquals(1, root.getInt("version"))
        assertEquals("0.1.0", root.getString("appVersion"))
        assertEquals("2026-12-19T10:00:00Z", root.getString("createdAt"))
        val data = root.getJSONObject("data")
        assertEquals("2026-12-19", data.getJSONObject("cycle").getString("anchorDate"))
        assertEquals("05:00", data.getJSONArray("shiftTypes").getJSONObject(0).getString("start"))
        assertEquals(1234, data.getJSONObject("settings").getInt("pay_hourly_pence"))
    }

    @Test
    fun restoreRejectsZipSlip() {
        runBlocking { populate() }
        val files = unzip(export()).toMutableMap()
        listOf("sounds/../../evil.mp3", "../evil", "/abs/evil", "sounds/..\\evil").forEach { bad ->
            val evil = zipOf(files + (bad to byteArrayOf(1)))
            try {
                read(evil)
                fail("accepted $bad")
            } catch (e: BackupException) {
                assertEquals(BackupException.Kind.UNSAFE, e.kind)
            }
        }
    }

    @Test
    fun restoreRejectsNewerVersion() {
        val bytes = editJson(export()) { it.replace("\"version\":1", "\"version\":2") }
        try {
            read(bytes)
            fail("accepted version 2")
        } catch (e: BackupException) {
            assertEquals(BackupException.Kind.TOO_NEW, e.kind)
        }
    }

    @Test
    fun restoreRejectsNotABackup() {
        listOf(
            byteArrayOf(1, 2, 3, 4),
            zipOf(mapOf("backup.json" to "{\"format\":\"other\",\"version\":1}".toByteArray())),
            zipOf(mapOf("readme.txt" to byteArrayOf(1))),
        ).forEach { bytes ->
            try {
                read(bytes)
                fail("accepted junk")
            } catch (e: BackupException) {
                assertTrue(e.kind == BackupException.Kind.NOT_A_BACKUP || e.kind == BackupException.Kind.INVALID)
            }
        }
    }

    @Test
    fun restoreRejectsDanglingShiftTypeReference() {
        runBlocking { populate() }
        val bytes = export()
        val lateId = runBlocking { graph.db.shiftTypes().getAll().first { it.name == "Late" }.id }
        val dangling = editJson(bytes) { it.replace("\"shiftTypeId\":$lateId", "\"shiftTypeId\":999") }
        assertEquals(BackupException.Kind.INVALID, kindOf { read(dangling) })
        val badCycle = editJson(bytes) { it.replace("\"pattern\":[", "\"pattern\":[999,") }
        assertEquals(BackupException.Kind.INVALID, kindOf { read(badCycle) })
        val badDate = editJson(bytes) { it.replace("2026-12-21", "2026-13-45") }
        assertEquals(BackupException.Kind.INVALID, kindOf { read(badDate) })
        val missingSound = zipOf(unzip(bytes).filterKeys { !it.startsWith("sounds/") })
        assertEquals(BackupException.Kind.INVALID, kindOf { read(missingSound) })
    }

    @Test
    fun restoreEnforcesSizeLimits() {
        val bigJson = zipOf(mapOf("backup.json" to ByteArray(5 * 1024 * 1024 + 1) { ' '.code.toByte() }))
        assertEquals(BackupException.Kind.TOO_BIG, kindOf { read(bigJson) })
        runBlocking { populate() }
        val files = unzip(export()).toMutableMap()
        val bigSound = zipOf(files + ("sounds/huge.mp3" to ByteArray(20 * 1024 * 1024 + 1)))
        assertEquals(BackupException.Kind.TOO_BIG, kindOf { read(bigSound) })
    }

    private fun kindOf(block: () -> Unit): BackupException.Kind? =
        try { block(); null } catch (e: BackupException) { e.kind }

    @Test
    fun failedRestoreChangesNothing() = runBlocking {
        populate()
        val bytes = export()
        // Change live data so a restore would visibly differ.
        graph.db.notes().upsert(DayNoteEntity(LocalDate.of(2026, 12, 30), "live note", 5))
        graph.settings.edit().putString(PREF_ROSTER_NAME, "Someone Else").commit()
        val before = snapshot()
        val filesBefore = soundsDir.list()!!.toSet()
        val plan = read(bytes)

        for (stage in BackupRestorer.Stage.entries) {
            try {
                restorer { if (it == stage) error("boom at $it") }.restore(plan)
                fail("did not fail at $stage")
            } catch (e: IllegalStateException) {
                assertEquals("boom at $stage", e.message)
            }
            assertEquals("db/prefs after $stage", before, snapshot())
            assertEquals("sounds after $stage", filesBefore, soundsDir.list()!!.toSet())
        }
    }

    @Test
    fun restoreReschedules() = runBlocking {
        populate()
        graph.db.cycle().set(Cycle(LocalDate.of(2026, 12, 19), listOf(graph.db.shiftTypes().getAll().first { it.name == "Early" }.id)).toEntity())
        val bytes = export()
        wipe()
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertTrue(shadowOf(am).scheduledAlarms.isEmpty())

        graph.backupRestorer.restore(read(bytes))

        val alarm = shadowOf(am).scheduledAlarms.single { it.alarmClockInfo != null }
        assertEquals(Instant.parse("2026-12-19T04:00:00Z").toEpochMilli(), alarm.triggerAtMs)
    }

    @Test
    fun restoreSweepsSoundsNoShiftTypeUses() = runBlocking {
        populate()
        val bytes = export()
        val stray = graph.sounds.store("old.mp3", byteArrayOf(9))
        assertTrue(graph.sounds.owns(stray))
        restorer().restore(read(bytes))
        assertFalse(File(android.net.Uri.parse(stray).path!!).exists())
        assertEquals(1, soundsDir.listFiles()!!.size)
    }

    @Test
    fun confirmationShowsCurrentAndBackupCounts() = runBlocking {
        val db = graph.db
        val early = db.shiftTypes().getAll().first { it.name == "Early" }
        db.cycle().set(Cycle(LocalDate.of(2026, 12, 19), listOf(early.id)).toEntity())
        repeat(40) { i ->
            db.overrides().insert(
                OverrideEntity(date = LocalDate.of(2027, 2, 1).plusDays(i.toLong()), kind = OverrideKind.OFF, shiftTypeId = null,
                    customStart = null, customEnd = null, note = null, source = Source.MANUAL),
            )
        }
        db.skips().add(SkipEntity(LocalDate.of(2027, 5, 1)))
        db.skips().add(SkipEntity(LocalDate.of(2027, 2, 1))) // same day as an override: still one changed day
        repeat(3) { i -> db.holidays().upsert(HolidayEntity(0, LocalDate.of(2027, 7, 1 + i * 10), LocalDate.of(2027, 7, 3 + i * 10), null)) }
        repeat(5) { i -> db.notes().upsert(DayNoteEntity(LocalDate.of(2027, 8, 1 + i), "n$i", 1)) }
        val bytes = export()

        // Live data differs: no cycle, one holiday fewer.
        db.cycle().clear()
        db.holidays().delete(db.holidays().getAll().first().id)

        val summary = read(bytes).summary(zone, restorer().currentCounts())
        assertEquals(
            "This will replace your current data (6 shift types, no cycle, 41 changed days, 2 holidays, 5 notes) " +
                "with the backup from 19 Dec 2026 (6 shift types, a cycle, 41 changed days, 3 holidays, 5 notes). Continue?",
            summary.message(),
        )
        val one = BackupCounts(1, true, 1, 1, 1)
        assertEquals(
            "This will replace your current data (1 shift type, a cycle, 1 changed day, 1 holiday, 1 note) " +
                "with the backup from 1 Jan 2027 (1 shift type, a cycle, 1 changed day, 1 holiday, 1 note). Continue?",
            BackupSummary(one, one, LocalDate.of(2027, 1, 1)).message(),
        )
    }

    @Test
    fun restoreRejectsTooManyEntries() {
        val entries = (0..100).associate { "sounds/s$it.mp3" to byteArrayOf(1) } + ("backup.json" to ByteArray(2))
        assertEquals(BackupException.Kind.TOO_BIG, kindOf { read(zipOf(entries)) })
    }

    @Test
    fun cancellationAfterCommitKeepsSounds() = runBlocking {
        populate()
        val bytes = export()
        wipe()
        val plan = read(bytes)
        lateinit var job: kotlinx.coroutines.Job
        job = launch(kotlinx.coroutines.Dispatchers.Default) {
            restorer { if (it == BackupRestorer.Stage.ROWS_WRITTEN) job.cancel() }.restore(plan)
        }
        awaitJobs(job)
        assertTrue(job.isCancelled)
        // The commit happened, so the restored shift type's sound must still be on disk.
        val uri = graph.db.shiftTypes().getAll().first { it.name == "Early" }.ringtoneUri!!
        assertTrue(graph.sounds.owns(uri))
        assertEquals(soundBytes.toList(), File(android.net.Uri.parse(uri).path!!).readBytes().toList())
    }

    @Test
    fun prefsCommitFailureReportsPartial() = runBlocking {
        populate()
        val plan = read(export())
        val failing = object : android.content.SharedPreferences by graph.settings {
            override fun edit(): android.content.SharedPreferences.Editor {
                val e = graph.settings.edit()
                return object : android.content.SharedPreferences.Editor by e {
                    override fun commit() = false
                }
            }
        }
        val result = BackupRestorer(graph.db, graph.sounds, failing, graph.clockBackupStore).restore(plan)
        assertFalse(result.settingsApplied)
        assertEquals(6, graph.db.shiftTypes().getAll().size) // the rota did restore
        assertTrue(restorer().restore(plan).settingsApplied)
    }

    @Test
    fun rescheduleFailureStillReportsRestored() = runBlocking {
        populate()
        val plan = read(export())
        graph.db.notes().clear()
        val result = BackupRestorer(graph.db, graph.sounds, graph.settings, graph.clockBackupStore, afterRestore = { error("no alarms") })
            .restore(plan)
        assertTrue(result.settingsApplied)
        assertEquals(1, graph.db.notes().getAll().size)
    }

    @Test
    fun restoreKeepsSettingsAbsentFromTheBackup() = runBlocking {
        val bytes = editJson(export()) { it.replace(",\"onboarded\":true", "").replace("\"onboarded\":true,", "") }
        graph.settings.edit().putBoolean(PREF_ONBOARDED, true).putString(PREF_ROSTER_NAME, "Keep Me").commit()
        val plan = read(bytes)
        assertNull(plan.file.data.settings.onboarded)
        restorer().restore(plan)
        assertTrue(graph.settings.getBoolean(PREF_ONBOARDED, false))
    }

    @Test
    fun restoreKeepsPendingSnooze() = runBlocking {
        populate()
        val plan = read(export())
        val at = TestShiftWakeApp.TEST_NOW.plusSeconds(1800)
        graph.snoozes.set(at, LocalDate.of(2026, 12, 18), LocalTime.of(21, 0), 1)
        restorer().restore(plan)
        // Safer for a wake-up app: a snooze that is already running is left alone.
        assertEquals(at, graph.snoozes.get()?.at)
        graph.snoozes.clear()
    }

    @Test
    fun oversizedSoundsBlockSave() = runBlocking {
        val big = ByteArray(18 * 1024 * 1024)
        val types = graph.db.shiftTypes().getAll().take(3)
        types.forEach { graph.db.shiftTypes().upsert(it.copy(ringtoneUri = graph.sounds.store("big-${it.name}.mp3", big))) }
        val out = ByteArrayOutputStream()
        val e = try { writer().write(out); null } catch (e: BackupException) { e }
        assertEquals(BackupException.Kind.TOO_BIG, e?.kind)
        assertEquals("Can't back up: your sounds are too large (over 50 MB). Remove a sound and try again.", e?.message)
        assertEquals(0, out.size())
    }

    @Test
    fun invalidStateBlockSave() = runBlocking {
        graph.db.cycle().set(Cycle(LocalDate.of(2026, 12, 19), listOf(999L)).toEntity())
        val out = ByteArrayOutputStream()
        val e = try { writer().write(out); null } catch (e: BackupException) { e }
        assertEquals(BackupException.Kind.INVALID, e?.kind)
        assertTrue(e!!.message!!.startsWith("Can't back up: your data has a problem ("))
        assertEquals(0, out.size())
    }
}
