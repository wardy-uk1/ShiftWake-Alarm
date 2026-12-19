package uk.wardy.shiftwake.ui.importer

import android.app.Application
import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.Source
import uk.wardy.shiftwake.core.roster.OcrWord
import uk.wardy.shiftwake.core.roster.TextLine
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import uk.wardy.shiftwake.importer.ColumnDraft
import uk.wardy.shiftwake.importer.DataStoreColumnMaps
import uk.wardy.shiftwake.importer.Extracted
import uk.wardy.shiftwake.importer.ImportSource
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ImportViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Europe/London")
    private val clock = Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC)
    private lateinit var db: ShiftWakeDb
    private lateinit var repo: RotaRepository
    private lateinit var vm: ImportViewModel
    private lateinit var storeScope: CoroutineScope
    private var extracted: Extracted = Extracted.Lines(emptyList())
    private var storedName = ""
    private var early = 0L
    private var late = 0L
    private val uri = Uri.parse("content://test/roster")
    private val fake = object : ImportSource {
        override suspend fun extract(uri: Uri) = extracted
    }

    private val mon21 = LocalDate.of(2026, 12, 21)
    private val tue22 = LocalDate.of(2026, 12, 22)

    private fun lines(vararg text: String) = Extracted.Lines(text.map { TextLine(it) })

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = ShiftWakeDb.createInMemory(context)
        repo = RotaRepository(db)
        runBlocking {
            val types = db.shiftTypes().getAll()
            early = types.first { it.name == "Early" }.id
            late = types.first { it.name == "Late" }.id
        }
        storeScope = CoroutineScope(Dispatchers.IO + Job())
        val store = PreferenceDataStoreFactory.create(scope = storeScope) { File(tmp.root, "cols.preferences_pb") }
        vm = ImportViewModel(repo, { fake }, DataStoreColumnMaps(store), clock, zone, rosterName = { storedName }, setRosterName = { storedName = it })
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        storeScope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun load(e: Extracted, until: (ImportUi) -> Boolean = { it is ImportUi.Review }) {
        extracted = e
        vm.load(uri)
        runBlocking { withTimeout(10_000) { vm.state.first(until) } }
    }

    private fun saved() = runBlocking { repo.overridesIn(LocalDate.of(2026, 12, 1)..LocalDate.of(2027, 1, 31)) }

    @Test
    fun manualConflictExcludedByDefault() {
        runBlocking { repo.setOverride(DayOverride(mon21, OverrideKind.LEAVE, null, null, null, null, Source.MANUAL)) }
        load(lines("21/12 E", "22/12 L"))
        val rows = vm.rows.value
        assertEquals(2, rows.size)
        assertTrue(rows[0].conflict)
        assertFalse(rows[0].include)
        assertFalse(rows[1].conflict)
        assertTrue(rows[1].include)
    }

    @Test
    fun nothingSavedUntilSave() {
        load(lines("21/12 E", "22/12 L"))
        assertTrue(saved().isEmpty())
        assertEquals(2, runBlocking { vm.save() })
        assertEquals(2, saved().size)
        assertEquals(ImportUi.Saved(2), vm.state.value)
    }

    @Test
    fun saveWritesOnlyIncludedAsImport() {
        load(lines("21/12 E", "22/12 L"))
        vm.toggle(0)
        assertEquals(1, runBlocking { vm.save() })
        val s = saved().single()
        assertEquals(tue22, s.date)
        assertEquals(late, s.shiftTypeId)
        assertEquals(Source.IMPORT, s.source)
        assertEquals("22/12 L", s.note)
    }

    @Test
    fun duplicateDatesFlagged() {
        load(lines("21/12 E", "21/12 E", "21/12 L", "22/12 L"))
        val rows = vm.rows.value
        // The identical Early lines are one; Early and Late on the 21st are both listed.
        assertEquals(3, rows.size)
        assertEquals(listOf(early, late, late), rows.map { it.candidate.shiftTypeId })
        assertTrue(rows[0].duplicate && rows[1].duplicate)
        assertFalse(rows[2].duplicate)
        assertEquals(listOf(true, false, true), rows.map { it.include })
    }

    @Test
    fun identicalReimportExcluded() {
        load(lines("21/12 E", "22/12 L"))
        runBlocking { vm.save() }
        vm.reset()
        load(lines("21/12 E", "22/12 N"))
        val rows = vm.rows.value
        assertTrue(rows[0].alreadySaved)
        assertFalse(rows[0].include)
        assertFalse(rows[0].conflict)
        // A different shift on a day that was only imported is not a conflict.
        assertFalse(rows[1].alreadySaved)
        assertFalse(rows[1].conflict)
        assertTrue(rows[1].include)
        runBlocking { vm.save() }
        assertEquals(2, saved().size)
    }

    @Test
    fun customRangeMapsToCustomTimes() {
        load(lines("21/12/2026 06:30-14:30"))
        val row = vm.rows.value.single()
        assertNull(row.candidate.shiftTypeId)
        runBlocking { vm.save() }
        val s = saved().single()
        assertEquals(OverrideKind.SWAP, s.kind)
        assertNull(s.shiftTypeId)
        assertEquals(LocalTime.of(6, 30), s.customStart)
        assertEquals(LocalTime.of(14, 30), s.customEnd)
        assertEquals(Source.IMPORT, s.source)
    }

    @Test
    fun editingChangesTheShiftAndKeepsIncludeChoices() {
        load(lines("21/12/2026 06:30-14:30", "22/12 L"))
        vm.toggle(1)
        vm.edit(0, vm.rows.value[0].candidate.copy(shiftTypeId = early, start = null, end = null))
        assertEquals(early, vm.rows.value[0].candidate.shiftTypeId)
        assertEquals(listOf(true, false), vm.rows.value.map { it.include })
    }

    @Test
    fun noShiftsFoundGivesPlainMessage() {
        load(lines("nothing useful here"), until = { it is ImportUi.Failed })
        assertEquals(ImportUi.Failed(NO_SHIFTS_IMAGE), vm.state.value)
    }

    @Test
    fun unreadableFileGivesPlainMessage() {
        val broken = object : ImportSource {
            override suspend fun extract(uri: Uri): Extracted = error("boom")
        }
        val vm2 = ImportViewModel(repo, { broken }, DataStoreColumnMaps(PreferenceDataStoreFactory.create(scope = storeScope) { File(tmp.root, "b.preferences_pb") }), clock, zone)
        vm2.load(uri)
        assertEquals(ImportUi.Failed(CANT_READ), vm2.state.value)
        vm2.viewModelScope.cancel()
    }

    @Test
    fun columnMappingIsRememberedByHeader() {
        val rows = listOf(
            listOf("When", "From", "Foo", "Note"),
            listOf("21/12/2026", "05:00", "13:00", ""),
        )
        load(Extracted.Rows(rows), until = { it is ImportUi.Mapping })
        val first = vm.state.value as ImportUi.Mapping
        assertEquals(ImportUi.Mapping(rows, 4, ColumnDraft(date = 0, start = 1, end = null, label = null)), first)
        vm.setColumn(ColumnRole.END, 2)
        vm.confirmMapping()
        runBlocking { withTimeout(10_000) { vm.state.first { it is ImportUi.Review } } }
        assertEquals(early, vm.rows.value.single().candidate.shiftTypeId)

        vm.reset()
        load(Extracted.Rows(rows), until = { it is ImportUi.Mapping })
        assertEquals(ColumnDraft(0, 1, 2, null), (vm.state.value as ImportUi.Mapping).draft)
    }

    @Test
    fun confirmMappingFailureShowsError() {
        val failingStore = object : uk.wardy.shiftwake.importer.ColumnMapStore {
            override suspend fun get(headerKey: String): ColumnDraft? = null
            override suspend fun put(headerKey: String, draft: ColumnDraft) = error("disk full")
        }
        vm = ImportViewModel(repo, { fake }, failingStore, clock, zone)
        val rows = listOf(listOf("When", "From", "Foo"), listOf("21/12/2026", "05:00", "13:00"))
        load(Extracted.Rows(rows), until = { it is ImportUi.Mapping })
        vm.setColumn(ColumnRole.END, 2)
        vm.confirmMapping()
        vm.confirmMapping() // a double tap must not crash or leave a stale job
        runBlocking { withTimeout(10_000) { vm.state.first { it is ImportUi.Failed } } }
        assertEquals(ImportUi.Failed(CANT_READ), vm.state.value)
    }

    @Test
    fun editedRowKeepsItsIncludeSwitch() {
        load(lines("21/12/2026 06:30-14:30"))
        vm.toggle(0)
        vm.edit(0, vm.rows.value[0].candidate.copy(shiftTypeId = early, start = null, end = null))
        assertFalse(vm.rows.value[0].include)
    }

    // ---- grid rosters (invented names)

    private fun w(text: String, cx: Float, cy: Float) = OcrWord(text, cx - text.length * 4.5f, cy - 10f, cx + text.length * 4.5f, cy + 10f)

    /** Header of three dates (21-23 Dec) over two people: Sam Example (OFF x3) and Jamie Rivers (06:00-14:15 on the 22nd, OFF otherwise). */
    private fun gridWords(): List<OcrWord> {
        val xs = listOf(300f, 380f, 460f)
        val words = mutableListOf<OcrWord>()
        listOf("21 Dec", "22 Dec", "23 Dec").forEachIndexed { i, d -> words += w(d, xs[i], 100f) }
        words += w("Preferred", 60f, 100f)
        words += w("Sam", 40f, 160f); words += w("Example", 100f, 160f)
        words += w("Jamie", 40f, 220f); words += w("Rivers", 100f, 220f)
        xs.forEach { words += w("OFF", it, 160f) }
        words += w("OFF", xs[0], 220f); words += w("06:00", xs[1], 210f); words += w("14:15", xs[1], 231f); words += w("OFF", xs[2], 220f)
        return words
    }

    @Test
    fun importUsesGridWhenWordsHaveHeader() {
        storedName = "Jamie Rivers"
        load(Extracted.Words.of(gridWords()))
        val rows = vm.rows.value
        assertEquals(listOf(OverrideKind.OFF, OverrideKind.SWAP, OverrideKind.OFF), rows.map { it.candidate.kind })
        // The seeded Early starts at 05:00, so 06:00-14:15 keeps its own times.
        assertEquals(LocalTime.of(6, 0), rows[1].candidate.start)
        assertEquals(LocalTime.of(14, 15), rows[1].candidate.end)
        assertEquals(listOf(mon21, tue22, LocalDate.of(2026, 12, 23)), rows.map { it.candidate.date })
    }

    @Test
    fun wordsWithoutHeaderFallBackToLines() {
        storedName = "Jamie Rivers"
        load(Extracted.Words.of(listOf(w("21/12", 40f, 60f), w("E", 200f, 61f), w("22/12", 40f, 120f), w("L", 200f, 121f))))
        assertEquals(listOf(early, late), vm.rows.value.map { it.candidate.shiftTypeId })
    }

    @Test
    fun missingNameAsksFirst() {
        load(Extracted.Words.of(gridWords()), until = { it is ImportUi.NeedName })
        assertEquals(ImportUi.NeedName(""), vm.state.value)
        vm.submitName("  Jamie Rivers ")
        runBlocking { withTimeout(10_000) { vm.state.first { it is ImportUi.Review } } }
        assertEquals("Jamie Rivers", storedName)
        assertEquals(3, vm.rows.value.size)
    }

    @Test
    fun nameNotFoundShowsError() {
        storedName = "Nobody Here"
        load(Extracted.Words.of(gridWords()), until = { it is ImportUi.Failed })
        assertEquals(ImportUi.Failed("Couldn't find \"Nobody Here\" on this roster", changeName = true, readWithoutNames = true), vm.state.value)
        vm.askName()
        assertEquals(ImportUi.NeedName("Nobody Here"), vm.state.value)
        vm.submitName("Jamie Rivers")
        runBlocking { withTimeout(10_000) { vm.state.first { it is ImportUi.Review } } }
        assertEquals(3, vm.rows.value.size)
    }

    /** The grid plus a plain "24/12 E" line below it, which only the line reader can use. */
    private fun gridWithLine() = gridWords() + listOf(w("24/12", 40f, 400f), w("E", 200f, 401f))

    @Test
    fun nonGridImageNeedsNoName() {
        storedName = ""
        load(Extracted.Words.of(listOf(w("21/12", 40f, 60f), w("E", 200f, 61f))))
        assertEquals(listOf(early), vm.rows.value.map { it.candidate.shiftTypeId })
        assertNull(vm.matchedName.value)
    }

    @Test
    fun cancelNamePromptFallsBackToLines() {
        load(Extracted.Words.of(gridWithLine()), until = { it is ImportUi.NeedName })
        vm.readWithoutNames()
        runBlocking { withTimeout(10_000) { vm.state.first { it is ImportUi.Review } } }
        assertEquals(LocalDate.of(2026, 12, 24), vm.rows.value.single().candidate.date)
    }

    @Test
    fun readWithoutNamesAction() {
        storedName = "Nobody Here"
        load(Extracted.Words.of(gridWithLine()), until = { it is ImportUi.Failed })
        assertTrue((vm.state.value as ImportUi.Failed).readWithoutNames)
        vm.readWithoutNames()
        runBlocking { withTimeout(10_000) { vm.state.first { it is ImportUi.Review } } }
        assertEquals(LocalDate.of(2026, 12, 24), vm.rows.value.single().candidate.date)
    }

    @Test
    fun reviewShowsMatchedName() {
        storedName = "rivers, jamie"
        load(Extracted.Words.of(gridWords()))
        assertEquals("Jamie Rivers", vm.matchedName.value)
        vm.reset()
        assertNull(vm.matchedName.value)
    }

    @Test
    fun ambiguousNameAsksToPickAndRemembers() {
        storedName = "Jamie Rivers"
        val words = gridWords().map {
            when (it.text) { "Sam" -> it.copy(text = "Jamie"); "Example" -> it.copy(text = "Riverse"); "Rivers" -> it.copy(text = "Riverss"); else -> it }
        }
        load(Extracted.Words.of(words), until = { it is ImportUi.PickName })
        assertEquals(listOf("Jamie Riverse", "Jamie Riverss"), (vm.state.value as ImportUi.PickName).names)
        vm.submitName("Jamie Riverss")
        runBlocking { withTimeout(10_000) { vm.state.first { it is ImportUi.Review } } }
        assertEquals("Jamie Riverss", storedName)
        assertEquals("Jamie Riverss", vm.matchedName.value)
    }
}
