package uk.wardy.shiftwake.data

import android.app.Application
import android.content.ContentValues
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.Holiday
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
@OptIn(DelicateCoroutinesApi::class)
class HolidayRepositoryTest {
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
    fun repositoryHolidayCrudAndMigration() = runBlocking {
        // Create, read, update, delete.
        val id = repo.upsertHoliday(Holiday(0, d(20), d(27), "Skiing"))
        assertTrue(id > 0)
        assertEquals(listOf(Holiday(id, d(20), d(27), "Skiing")), repo.observeHolidays().first())
        repo.upsertHoliday(Holiday(id, d(21), d(27), null))
        assertEquals(listOf(Holiday(id, d(21), d(27), null)), repo.observeHolidays().first())
        // Start after end is refused and nothing is saved.
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.upsertHoliday(Holiday(0, d(5), d(4), null)) } }
        assertEquals(1, repo.observeHolidays().first().size)
        // The resolver sees holidays, and a write emits `changes`.
        val early = db.shiftTypes().getAll().first { it.name == "Early" }.id
        repo.setCycle(Cycle(d(1), listOf(early)))
        val resolver = repo.currentResolver()
        assertEquals(id, resolver.resolveDay(d(22)).holiday?.id)
        assertNull(resolver.resolveDay(d(20)).holiday)
        val changed = kotlinx.coroutines.CompletableDeferred<Unit>()
        val collector = kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            repo.changes.first(); changed.complete(Unit)
        }
        repo.deleteHoliday(id)
        changed.await()
        collector.cancel()
        assertTrue(repo.observeHolidays().first().isEmpty())
        assertNull(repo.currentResolver().resolveDay(d(22)).holiday)
    }

    /** Builds a real version 1 database from the exported 1.json, fills it, then opens it as version 2. */
    @Test
    fun migratesVersion1DatabaseKeepingData() = runBlocking {
        val schema = JSONObject(File("schemas/uk.wardy.shiftwake.data.ShiftWakeDb/1.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath("migrate-test.db").also { it.parentFile?.mkdirs(); it.delete() }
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
            old.version = 1
        }

        val migrated = Room.databaseBuilder(context, ShiftWakeDb::class.java, "migrate-test.db")
            .addMigrations(ShiftWakeDb.MIGRATION_1_2, ShiftWakeDb.MIGRATION_2_3, ShiftWakeDb.MIGRATION_3_4).allowMainThreadQueries().build()
        try {
            val types = migrated.shiftTypes().getAll()
            assertEquals(listOf("Early"), types.map { it.name })
            assertEquals(listOf(1L), migrated.cycle().get()?.toModel()?.pattern)
            assertEquals(listOf(d(9)), migrated.skips().getAll().map { it.date })
            assertTrue(migrated.holidays().observeAll().first().isEmpty())
            val id = migrated.holidays().upsert(Holiday(0, d(2), d(3), "X").toEntity())
            assertNotNull(migrated.holidays().observeAll().first().firstOrNull { it.id == id })
        } finally {
            migrated.close()
            file.delete()
        }
    }
}
