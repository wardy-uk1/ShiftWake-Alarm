package uk.wardy.shiftwake.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [ShiftTypeEntity::class, CycleEntity::class, OverrideEntity::class, SkipEntity::class],
    version = 1,
)
@TypeConverters(Converters::class)
abstract class ShiftWakeDb : RoomDatabase() {
    abstract fun shiftTypes(): ShiftTypeDao
    abstract fun cycle(): CycleDao
    abstract fun overrides(): OverrideDao
    abstract fun skips(): SkipDao

    companion object {
        fun create(context: Context): ShiftWakeDb =
            Room.databaseBuilder(context, ShiftWakeDb::class.java, "shiftwake.db")
                .addCallback(Seed.callback).build()

        fun createInMemory(context: Context): ShiftWakeDb =
            Room.inMemoryDatabaseBuilder(context, ShiftWakeDb::class.java)
                .addCallback(Seed.callback).allowMainThreadQueries().build()
    }
}
