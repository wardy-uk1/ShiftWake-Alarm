package uk.wardy.shiftwake.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

@Dao
interface ShiftTypeDao {
    @Query("SELECT * FROM shift_type ORDER BY id")
    fun observeAll(): Flow<List<ShiftTypeEntity>>

    @Query("SELECT * FROM shift_type ORDER BY id")
    suspend fun getAll(): List<ShiftTypeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(t: ShiftTypeEntity): Long

    @Query("DELETE FROM shift_type WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM shift_type")
    suspend fun clear()
}

@Dao
interface CycleDao {
    @Query("SELECT * FROM cycle WHERE id = 1")
    fun observe(): Flow<CycleEntity?>

    @Query("SELECT * FROM cycle WHERE id = 1")
    suspend fun get(): CycleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun set(c: CycleEntity)

    @Query("DELETE FROM cycle")
    suspend fun clear()
}

@Dao
interface OverrideDao {
    @Query("SELECT * FROM day_override ORDER BY date, id")
    fun observeAll(): Flow<List<OverrideEntity>>

    @Query("SELECT * FROM day_override ORDER BY date, id")
    suspend fun getAll(): List<OverrideEntity>

    @Query("SELECT * FROM day_override WHERE date BETWEEN :from AND :to ORDER BY date, id")
    suspend fun between(from: LocalDate, to: LocalDate): List<OverrideEntity>

    @Insert
    suspend fun insert(o: OverrideEntity): Long

    @Query("DELETE FROM day_override WHERE date = :date AND kind != 'OVERTIME'")
    suspend fun deleteReplacing(date: LocalDate)

    @Query("DELETE FROM day_override WHERE date = :date")
    suspend fun deleteAllOn(date: LocalDate)

    @Query("SELECT COUNT(*) FROM day_override WHERE shiftTypeId = :typeId")
    suspend fun countUsing(typeId: Long): Int

    @Query("DELETE FROM day_override")
    suspend fun clear()
}

@Dao
interface SkipDao {
    @Query("SELECT * FROM skip")
    fun observeAll(): Flow<List<SkipEntity>>

    @Query("SELECT * FROM skip")
    suspend fun getAll(): List<SkipEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(s: SkipEntity)

    @Query("DELETE FROM skip WHERE date = :date")
    suspend fun remove(date: LocalDate)

    @Query("DELETE FROM skip")
    suspend fun clear()
}

@Dao
interface HolidayDao {
    @Query("SELECT * FROM holidays ORDER BY start, id")
    fun observeAll(): Flow<List<HolidayEntity>>

    @Query("SELECT * FROM holidays ORDER BY start, id")
    suspend fun getAll(): List<HolidayEntity>

    @Query("DELETE FROM holidays")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(h: HolidayEntity): Long

    @Query("DELETE FROM holidays WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface DayNoteDao {
    @Query("SELECT * FROM day_notes ORDER BY date")
    fun observeAll(): Flow<List<DayNoteEntity>>

    @Query("SELECT * FROM day_notes ORDER BY date")
    suspend fun getAll(): List<DayNoteEntity>

    @Query("DELETE FROM day_notes")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(n: DayNoteEntity)

    @Query("DELETE FROM day_notes WHERE date = :date")
    suspend fun delete(date: LocalDate)
}
