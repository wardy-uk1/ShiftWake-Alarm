package uk.wardy.shiftwake.data

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class PayMigrationTest {
    /** Builds a real version 3 database from the exported 3.json, fills it, then opens it as version 4. */
    @Test
    fun payMigration3to4() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val schema = JSONObject(File("schemas/uk.wardy.shiftwake.data.ShiftWakeDb/3.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath("migrate-pay-test.db").also { it.parentFile?.mkdirs(); it.delete() }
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
            fun type(name: String, code: String, working: Int) = ContentValues().apply {
                put("name", name); put("shortCode", code); put("colorArgb", 1); put("start", 18000); put("end", 46800)
                put("alarmOffsetMinutes", 60); put("vibrate", 1); put("snoozeMinutes", 9); put("maxSnoozes", 3)
                put("isWorking", working)
            }
            old.insert("shift_type", null, type("Early", "E", 1))
            old.insert("shift_type", null, type("Off", "O", 0))
            old.insert("day_notes", null, ContentValues().apply { put("date", 5L); put("text", "keep me"); put("updatedAt", 1L) })
            old.version = 3
        }

        val migrated = Room.databaseBuilder(context, ShiftWakeDb::class.java, "migrate-pay-test.db")
            .addMigrations(ShiftWakeDb.MIGRATION_1_2, ShiftWakeDb.MIGRATION_2_3, ShiftWakeDb.MIGRATION_3_4)
            .allowMainThreadQueries().build()
        try {
            val types = migrated.shiftTypes().getAll().associate { it.name to it.unpaidBreakMinutes }
            assertEquals(mapOf("Early" to 30, "Off" to 0), types)
            assertEquals("keep me", migrated.notes().observeAll().first().single().text)
        } finally {
            migrated.close()
            file.delete()
        }
    }

    /** A real version 1 database goes through 1→2→3→4 in one open and keeps its data. */
    @Test
    fun migrationChain1to4() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val schema = JSONObject(File("schemas/uk.wardy.shiftwake.data.ShiftWakeDb/1.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath("migrate-chain-test.db").also { it.parentFile?.mkdirs(); it.delete() }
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
            fun type(name: String, code: String, working: Int) = ContentValues().apply {
                put("name", name); put("shortCode", code); put("colorArgb", 1); put("start", 18000); put("end", 46800)
                put("alarmOffsetMinutes", 60); put("vibrate", 1); put("snoozeMinutes", 9); put("maxSnoozes", 3)
                put("isWorking", working)
            }
            old.insert("shift_type", null, type("Late", "L", 1))
            old.insert("shift_type", null, type("Sick", "S", 0))
            old.insert("skip", null, ContentValues().apply { put("date", 9L) })
            old.version = 1
        }
        val migrated = Room.databaseBuilder(context, ShiftWakeDb::class.java, "migrate-chain-test.db")
            .addMigrations(ShiftWakeDb.MIGRATION_1_2, ShiftWakeDb.MIGRATION_2_3, ShiftWakeDb.MIGRATION_3_4)
            .allowMainThreadQueries().build()
        try {
            assertEquals(mapOf("Late" to 30, "Sick" to 0), migrated.shiftTypes().getAll().associate { it.name to it.unpaidBreakMinutes })
            assertEquals(listOf(java.time.LocalDate.ofEpochDay(9)), migrated.skips().getAll().map { it.date })
            assertEquals(true, migrated.holidays().observeAll().first().isEmpty())
            assertEquals(true, migrated.notes().observeAll().first().isEmpty())
        } finally {
            migrated.close()
            file.delete()
        }
    }
}
