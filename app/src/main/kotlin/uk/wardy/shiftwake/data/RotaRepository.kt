package uk.wardy.shiftwake.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.rota.RotaResolver
import java.time.LocalDate

class RotaRepository(private val db: ShiftWakeDb) {
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits after every successful write; the scheduler listens to it. */
    val changes: SharedFlow<Unit> = _changes

    fun observeResolver(): Flow<RotaResolver> = combine(
        db.shiftTypes().observeAll(),
        db.cycle().observe(),
        db.overrides().observeAll(),
        db.skips().observeAll(),
        db.holidays().observeAll(),
    ) { types, cycle, overrides, skips, holidays -> buildResolver(types, cycle, overrides, skips, holidays) }

    fun observeShiftTypes(): Flow<List<ShiftType>> =
        db.shiftTypes().observeAll().map { list -> list.map { it.toModel() } }

    fun observeOverrides(): Flow<List<DayOverride>> = db.overrides().observeAll().map { list -> list.map { it.toModel() } }

    fun observeHolidays(): Flow<List<Holiday>> = db.holidays().observeAll().map { list -> list.map { it.toModel() } }

    suspend fun currentCycle(): Cycle? = db.cycle().get()?.toModel()

    suspend fun currentResolver(): RotaResolver = observeResolver().first()

    private fun buildResolver(
        types: List<ShiftTypeEntity>,
        cycle: CycleEntity?,
        overrides: List<OverrideEntity>,
        skips: List<SkipEntity>,
        holidays: List<HolidayEntity>,
    ) = RotaResolver(
        types = types.associate { it.id to it.toModel() },
        cycle = cycle?.toModel(),
        overrides = overrides.map { it.toModel() }.groupBy { it.date },
        skips = skips.map { it.date }.toSet(),
        holidays = holidays.map { it.toModel() },
    )

    suspend fun upsertShiftType(t: ShiftType): Long {
        val id = db.shiftTypes().upsert(t.toEntity())
        _changes.tryEmit(Unit)
        return id
    }

    /** Throws [IllegalStateException] (deleting nothing) if the type is used by the cycle or any override. */
    suspend fun deleteShiftType(id: Long) {
        db.withTransaction {
            val inCycle = db.cycle().get()?.toModel()?.pattern?.contains(id) == true
            check(!inCycle && db.overrides().countUsing(id) == 0) { "Shift type $id is in use" }
            db.shiftTypes().delete(id)
        }
        _changes.tryEmit(Unit)
    }

    suspend fun setCycle(c: Cycle) {
        db.cycle().set(c.toEntity())
        _changes.tryEmit(Unit)
    }

    /** A non-OVERTIME override replaces the date's previous non-OVERTIME one; OVERTIME rows are kept. */
    suspend fun setOverride(o: DayOverride) {
        db.withTransaction { applyOverride(o) }
        _changes.tryEmit(Unit)
    }

    private suspend fun applyOverride(o: DayOverride) {
        if (o.kind != OverrideKind.OVERTIME) db.overrides().deleteReplacing(o.date)
        db.overrides().insert(o.toEntity())
    }

    suspend fun clearOverrides(date: LocalDate) {
        db.overrides().deleteAllOn(date)
        _changes.tryEmit(Unit)
    }

    suspend fun setSkip(date: LocalDate, skipped: Boolean) {
        if (skipped) db.skips().add(SkipEntity(date)) else db.skips().remove(date)
        _changes.tryEmit(Unit)
    }

    /** Inserts (id 0) or replaces a holiday and returns its id. Throws [IllegalArgumentException] if start is after end. */
    suspend fun upsertHoliday(h: Holiday): Long {
        require(!h.start.isAfter(h.end)) { "Holiday starts after it ends: $h" }
        val id = db.holidays().upsert(h.toEntity())
        _changes.tryEmit(Unit)
        return id
    }

    suspend fun deleteHoliday(id: Long) {
        db.holidays().delete(id)
        _changes.tryEmit(Unit)
    }

    suspend fun overridesIn(range: ClosedRange<LocalDate>): List<DayOverride> =
        db.overrides().between(range.start, range.endInclusive).map { it.toModel() }

    /**
     * Saves all items in one transaction. Throws [IllegalArgumentException], saving nothing, if any item
     * references an unknown shift type or is a SWAP/OVERTIME with neither a type nor custom times.
     */
    suspend fun saveImport(items: List<DayOverride>) {
        db.withTransaction {
            val typeIds = db.shiftTypes().getAll().map { it.id }.toSet()
            items.forEach { o ->
                val unknownType = o.shiftTypeId != null && o.shiftTypeId !in typeIds
                val noShift = (o.kind == OverrideKind.SWAP || o.kind == OverrideKind.OVERTIME) &&
                    o.shiftTypeId == null && (o.customStart == null || o.customEnd == null)
                require(!unknownType && !noShift) { "Invalid import item: $o" }
            }
            items.forEach { applyOverride(it) }
        }
        _changes.tryEmit(Unit)
    }
}
