package uk.wardy.shiftwake.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.Source
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = uk.wardy.shiftwake.TestShiftWakeApp::class)
@OptIn(DelicateCoroutinesApi::class)
class RotaRepositoryTest {
    private lateinit var db: ShiftWakeDb
    private lateinit var repo: RotaRepository
    private val day = LocalDate.of(2026, 12, 21)

    @Before
    fun setUp() {
        db = ShiftWakeDb.createInMemory(ApplicationProvider.getApplicationContext<Application>())
        repo = RotaRepository(db)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun typeId(name: String) = db.shiftTypes().getAll().first { it.name == name }.id

    private fun override(kind: OverrideKind, typeId: Long?, date: LocalDate = day) =
        DayOverride(date, kind, typeId, null, null, null, Source.MANUAL)

    @Test
    fun seedsSixTypes() = runBlocking {
        val types = db.shiftTypes().getAll()
        assertEquals(listOf("Early", "Late", "Night", "Off", "Leave", "Sick"), types.map { it.name })
        val night = types.first { it.name == "Night" }
        assertEquals(LocalTime.of(21, 0), night.start)
        assertEquals(LocalTime.of(5, 0), night.end)
        assertEquals(60, night.alarmOffsetMinutes)
        assertEquals(listOf(true, true, true, false, false, false), types.map { it.isWorking })
    }

    @Test
    fun swapReplacesPreviousSwap() = runBlocking {
        repo.setOverride(override(OverrideKind.SWAP, typeId("Early")))
        repo.setOverride(override(OverrideKind.SWAP, typeId("Late")))
        val stored = repo.overridesIn(day..day)
        assertEquals(1, stored.size)
        assertEquals(typeId("Late"), stored[0].shiftTypeId)
    }

    @Test
    fun overtimeCoexistsWithSwap() = runBlocking {
        repo.setOverride(override(OverrideKind.OVERTIME, typeId("Night")))
        repo.setOverride(override(OverrideKind.SWAP, typeId("Early")))
        repo.setOverride(override(OverrideKind.LEAVE, typeId("Leave")))
        val kinds = repo.overridesIn(day..day).map { it.kind }.toSet()
        assertEquals(setOf(OverrideKind.OVERTIME, OverrideKind.LEAVE), kinds)
        assertEquals(2, repo.overridesIn(day..day).size)
    }

    @Test
    fun clearOverridesRemovesAll() = runBlocking {
        repo.setOverride(override(OverrideKind.SWAP, typeId("Early")))
        repo.setOverride(override(OverrideKind.OVERTIME, typeId("Night")))
        repo.setOverride(override(OverrideKind.SWAP, typeId("Late"), day.plusDays(1)))
        repo.clearOverrides(day)
        assertTrue(repo.overridesIn(day..day).isEmpty())
        assertEquals(1, repo.overridesIn(day..day.plusDays(1)).size)
    }

    @Test
    fun saveImportIsAtomic() = runBlocking {
        val good = override(OverrideKind.SWAP, typeId("Early"))
        val unknownType = override(OverrideKind.SWAP, 9999L, day.plusDays(1))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repo.saveImport(listOf(good, unknownType)) }
        }
        assertTrue(repo.overridesIn(day..day.plusDays(1)).isEmpty())

        val noShift = override(OverrideKind.OVERTIME, null, day.plusDays(1))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repo.saveImport(listOf(good, noShift)) }
        }
        assertTrue(repo.overridesIn(day..day.plusDays(1)).isEmpty())

        repo.saveImport(listOf(good, override(OverrideKind.LEAVE, typeId("Leave"), day.plusDays(1))))
        assertEquals(2, repo.overridesIn(day..day.plusDays(1)).size)
    }

    @Test
    fun resolverReflectsWrites() = runBlocking {
        val early = typeId("Early")
        val off = typeId("Off")
        repo.setCycle(Cycle(day, listOf(early, off)))
        assertEquals(early, repo.currentResolver().resolveDay(day).shifts.single().type.id)
        assertTrue(repo.currentResolver().resolveDay(day.plusDays(1)).shifts.isEmpty())

        repo.setOverride(override(OverrideKind.SWAP, typeId("Late")))
        assertEquals("Late", repo.currentResolver().resolveDay(day).shifts.single().type.name)

        repo.setSkip(day, true)
        assertTrue(repo.currentResolver().resolveDay(day).alarmSkipped)
        repo.setSkip(day, false)
        assertTrue(!repo.observeResolver().first().resolveDay(day).alarmSkipped)
    }

    @Test
    fun deleteShiftTypeRefusedWhenInUse() = runBlocking {
        val early = typeId("Early")
        val late = typeId("Late")
        val sick = typeId("Sick")
        repo.setCycle(Cycle(day, listOf(early)))
        repo.setOverride(override(OverrideKind.SWAP, late))
        assertThrows(IllegalStateException::class.java) { runBlocking { repo.deleteShiftType(early) } }
        assertThrows(IllegalStateException::class.java) { runBlocking { repo.deleteShiftType(late) } }
        repo.deleteShiftType(sick)
        assertEquals(5, db.shiftTypes().getAll().size)
    }

    @Test
    fun changesEmitAfterWrite() = runBlocking {
        val emitted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            repo.changes.first(); emitted.complete(Unit)
        }
        repo.setSkip(day, true)
        kotlinx.coroutines.withTimeout(2000) { emitted.await() }
        job.cancel()
    }
}
