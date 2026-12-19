package uk.wardy.shiftwake.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ShiftTypeEntity::class, CycleEntity::class, OverrideEntity::class, SkipEntity::class, HolidayEntity::class, DayNoteEntity::class],
    version = 4,
)
@TypeConverters(Converters::class)
abstract class ShiftWakeDb : RoomDatabase() {
    abstract fun shiftTypes(): ShiftTypeDao
    abstract fun cycle(): CycleDao
    abstract fun overrides(): OverrideDao
    abstract fun skips(): SkipDao
    abstract fun holidays(): HolidayDao
    abstract fun notes(): DayNoteDao

    companion object {
        /** Adds the holidays table; existing data is untouched. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `holidays` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`start` INTEGER NOT NULL, `end` INTEGER NOT NULL, `name` TEXT)",
                )
            }
        }

        /** Adds the day_notes table; existing data is untouched. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `day_notes` (`date` INTEGER NOT NULL, `text` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`date`))",
                )
            }
        }

        /** Adds the per-shift-type unpaid break: 30 minutes for working types, 0 for the rest. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `shift_type` ADD COLUMN `unpaidBreakMinutes` INTEGER NOT NULL DEFAULT 30")
                db.execSQL("UPDATE `shift_type` SET `unpaidBreakMinutes` = 0 WHERE `isWorking` = 0")
            }
        }

        fun create(context: Context): ShiftWakeDb =
            Room.databaseBuilder(context, ShiftWakeDb::class.java, "shiftwake.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).addCallback(Seed.callback).build()

        fun createInMemory(context: Context): ShiftWakeDb =
            Room.inMemoryDatabaseBuilder(context, ShiftWakeDb::class.java)
                .addCallback(Seed.callback).allowMainThreadQueries().build()
    }
}
