package uk.wardy.shiftwake.data

import android.app.AlarmManager
import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.alarm.AlarmScheduler
import uk.wardy.shiftwake.alarm.NextAlarmNotifier
import uk.wardy.shiftwake.alarm.SnoozeStore
import uk.wardy.shiftwake.core.model.Cycle
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
@OptIn(DelicateCoroutinesApi::class)
class NotesRepositoryTest {
    private lateinit var context: Application
    private lateinit var db: ShiftWakeDb
    private lateinit var repo: RotaRepository
    private val d = { day: Int -> LocalDate.of(2026, 12, day) }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = ShiftWakeDb.createInMemory(context)
        repo = RotaRepository(db)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun noteCrudTrimAndBlankDeletes() = runBlocking {
        assertTrue(repo.observeNotes().first().isEmpty())
        repo.setNote(d(20), "  Dentist 3pm \n")
        assertEquals(mapOf(d(20) to "Dentist 3pm"), repo.observeNotes().first())
        // The resolver sees it.
        assertEquals("Dentist 3pm", repo.currentResolver().resolveDay(d(20)).note)
        assertNull(repo.currentResolver().resolveDay(d(21)).note)
        // Editing replaces the text for the same date.
        repo.setNote(d(20), "Dentist 4pm")
        repo.setNote(d(22), "Pay day")
        assertEquals(mapOf(d(20) to "Dentist 4pm", d(22) to "Pay day"), repo.observeNotes().first())
        // A blank note deletes it.
        repo.setNote(d(20), "   ")
        assertEquals(mapOf(d(22) to "Pay day"), repo.observeNotes().first())
        // Explicit delete; deleting a missing note is harmless.
        repo.deleteNote(d(22))
        repo.deleteNote(d(23))
        assertTrue(repo.observeNotes().first().isEmpty())
        // Exactly 500 characters is accepted (after trimming).
        repo.setNote(d(24), " " + "x".repeat(500) + " ")
        assertEquals(500, repo.observeNotes().first().getValue(d(24)).length)
    }

    @Test
    fun noteTooLongRejected() = runBlocking {
        repo.setNote(d(20), "keep me")
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.setNote(d(20), "x".repeat(501)) } }
        // Nothing changed.
        assertEquals(mapOf(d(20) to "keep me"), repo.observeNotes().first())
    }

    @Test
    fun notesDontTriggerReschedule() = runBlocking {
        val clock = Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC)
        val zone = ZoneId.of("Europe/London")
        val scheduler = AlarmScheduler(context, repo, SnoozeStore(context).also { it.clear() }, clock, zone, NextAlarmNotifier(context, zone))
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val early = db.shiftTypes().getAll().first { it.name == "Early" }.id
        repo.setCycle(Cycle(d(19), listOf(early)))
        scheduler.reschedule()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val before = shadowOf(alarmManager).scheduledAlarms.toList()
        assertEquals(1, before.size)

        // Mirror AppGraph.start(): every `changes` emission re-plans the alarm.
        val emissions = AtomicInteger()
        val collector = kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            repo.changes.collect { emissions.incrementAndGet(); scheduler.reschedule() }
        }
        repo.setNote(d(19), "Bring ID")
        repo.setNote(d(19), "Bring ID badge")
        repo.deleteNote(d(19))
        repo.setNote(d(20), "   ")
        assertEquals(0, emissions.get())
        assertEquals(before.map { it.triggerAtMs }, shadowOf(alarmManager).scheduledAlarms.map { it.triggerAtMs })

        // Control: a rota write does emit, so the collector above really is wired.
        repo.setSkip(d(25), true)
        assertEquals(1, emissions.get())
        collector.cancel()
    }

    /** Builds a real version 2 database from the exported 2.json, fills it, then opens it as version 3. */
    @Test
    fun notesMigration2to3() = runBlocking {
        val schema = JSONObject(File("schemas/uk.wardy.shiftwake.data.ShiftWakeDb/2.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath("migrate-notes-test.db").also { it.parentFile?.mkdirs(); it.delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                val table = e.getString("tableName")
                old.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = e.optJSONArray("indices")
                if (indices != null) for (j in 0 until indices.length()) {
                    old.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
            old.insert("shift_type", null, ContentValues().apply {
                put("name", "Early"); put("shortCode", "E"); put("colorArgb", 1); put("start", 18000); put("end", 46800)
                put("alarmOffsetMinutes", 60); put("vibrate", 1); put("snoozeMinutes", 9); put("maxSnoozes", 3); put("isWorking", 1)
            })
            old.insert("cycle", null, ContentValues().apply {
                put("id", 1); put("anchorDate", d(1).toEpochDay()); put("pattern", "1")
            })
            old.insert("skip", null, ContentValues().apply { put("date", d(9).toEpochDay()) })
            old.insert("holidays", null, ContentValues().apply {
                put("start", d(20).toEpochDay()); put("end", d(27).toEpochDay()); put("name", "Skiing")
            })
            old.version = 2
        }

        val migrated = Room.databaseBuilder(context, ShiftWakeDb::class.java, "migrate-notes-test.db")
            .addMigrations(ShiftWakeDb.MIGRATION_1_2, ShiftWakeDb.MIGRATION_2_3, ShiftWakeDb.MIGRATION_3_4).allowMainThreadQueries().build()
        try {
            assertEquals(listOf("Early"), migrated.shiftTypes().getAll().map { it.name })
            assertEquals(listOf(1L), migrated.cycle().get()?.toModel()?.pattern)
            assertEquals(listOf(d(9)), migrated.skips().getAll().map { it.date })
            val holiday = migrated.holidays().observeAll().first().single()
            assertEquals("Skiing", holiday.name)
            assertEquals(d(20), holiday.start)
            // The new table starts empty and works.
            assertTrue(migrated.notes().observeAll().first().isEmpty())
            migrated.notes().upsert(DayNoteEntity(d(3), "hello", 1L))
            assertEquals("hello", migrated.notes().observeAll().first().single().text)
        } finally {
            migrated.close()
            file.delete()
        }
    }
}
