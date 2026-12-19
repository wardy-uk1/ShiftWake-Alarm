package uk.wardy.shiftwake.ui.holidays

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class, qualifiers = "w400dp-h800dp")
@OptIn(ExperimentalCoroutinesApi::class)
class HolidaysScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: ShiftWakeDb
    private lateinit var repo: RotaRepository
    private val today = LocalDate.of(2026, 12, 18)
    private val d = { m: Int, day: Int -> LocalDate.of(2026, m, day) }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = ShiftWakeDb.createInMemory(ApplicationProvider.getApplicationContext<Application>())
        repo = RotaRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private fun h(id: Long, start: LocalDate, end: LocalDate, name: String?) = Holiday(id, start, end, name)

    @Test
    fun holidayListSplitsPastAndUpcoming() {
        val past = h(1, d(11, 2), d(11, 9), "Autumn")
        val current = h(2, d(12, 15), d(12, 20), "Running now")
        val later = h(3, d(12, 27), d(12, 31), "New Year")
        val soon = h(4, d(12, 19), d(12, 19), null)
        val ended = h(5, d(12, 17), d(12, 17), "Yesterday")
        val groups = splitHolidays(listOf(later, past, current, ended, soon), today)
        assertEquals(listOf(current, soon, later), groups.upcoming)
        assertEquals(listOf(ended, past), groups.past)

        // On screen: upcoming rows show; past ones are collapsed until "Past" is opened.
        runBlocking { listOf(past, current, later).forEach { repo.upsertHoliday(it.copy(id = 0)) } }
        val vm = HolidaysViewModel(repo, Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC), ZoneId.of("Europe/London"))
        rule.setContent { ShiftWakeTheme { HolidaysScreen(vm, onBack = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("New Year").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("New Year").assertIsDisplayed()
        rule.onNodeWithText("27 Dec 2026 – 31 Dec 2026 · 5 days").assertIsDisplayed()
        rule.onNodeWithText("Autumn").assertDoesNotExist()
        rule.onNodeWithText("Past (1) ▼").performClick()
        rule.onNodeWithText("Autumn").assertIsDisplayed()
        rule.onNodeWithText("2 Nov 2026 – 9 Nov 2026 · 8 days").assertIsDisplayed()
    }

    @Test
    fun deleteOffersUndoThatRestoresTheHoliday() {
        runBlocking { repo.upsertHoliday(h(0, d(12, 27), d(12, 31), "New Year")) }
        val vm = HolidaysViewModel(repo, Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC), ZoneId.of("Europe/London"))
        rule.setContent { ShiftWakeTheme { HolidaysScreen(vm, onBack = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("New Year").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(runBlocking { repo.observeHolidays().first() }.isEmpty())
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { runBlocking { repo.observeHolidays().first() }.isNotEmpty() }
        assertEquals("New Year", runBlocking { repo.observeHolidays().first() }.single().name)
    }

    @Test
    fun editorRejectsBadRanges() {
        assertEquals(null, holidayError(d(12, 1), d(12, 1)))
        assertEquals(null, holidayError(d(1, 1), d(12, 31))) // 365 days
        assertEquals(null, holidayError(LocalDate.of(2028, 1, 1), LocalDate.of(2028, 12, 31))) // 366 days (leap year)
        assertTrue(holidayError(d(12, 2), d(12, 1)) != null)
        assertTrue(holidayError(d(1, 1), LocalDate.of(2027, 1, 2)) != null) // 367 days
    }

    @Test
    fun pickerMillisRoundTripOnBstDate() {
        val bstDay = LocalDate.of(2026, 7, 1) // UK summer time: local midnight is 23:00 UTC the day before
        val millis = pickerMillisFromEpochDay(bstDay.toEpochDay())
        assertEquals(java.time.Instant.parse("2026-07-01T00:00:00Z").toEpochMilli(), millis)
        assertEquals(bstDay, LocalDate.ofEpochDay(epochDayFromPickerMillis(millis)))
        // Any time during that UTC day still means 1 July, and the last millisecond before it means 30 June.
        assertEquals(bstDay, LocalDate.ofEpochDay(epochDayFromPickerMillis(millis + 86_399_999L)))
        assertEquals(bstDay.minusDays(1), LocalDate.ofEpochDay(epochDayFromPickerMillis(millis - 1)))
        // Before 1970 floors rather than truncates.
        assertEquals(-1L, epochDayFromPickerMillis(-1L))
    }
}
