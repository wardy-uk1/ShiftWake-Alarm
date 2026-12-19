package uk.wardy.shiftwake.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ShiftTypeEntity::class, CycleEntity::class, OverrideEntity::class, SkipEntity::class, HolidayEntity::class],
    version = 2,
)
@TypeConverters(Converters::class)
abstract class ShiftWakeDb : RoomDatabase() {
    abstract fun shiftTypes(): ShiftTypeDao
    abstract fun cycle(): CycleDao
    abstract fun overrides(): OverrideDao
    abstract fun skips(): SkipDao
    abstract fun holidays(): HolidayDao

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

        fun create(context: Context): ShiftWakeDb =
            Room.databaseBuilder(context, ShiftWakeDb::class.java, "shiftwake.db")
                .addMigrations(MIGRATION_1_2).addCallback(Seed.callback).build()

        fun createInMemory(context: Context): ShiftWakeDb =
            Room.inMemoryDatabaseBuilder(context, ShiftWakeDb::class.java)
                .addCallback(Seed.callback).allowMainThreadQueries().build()
    }
}
