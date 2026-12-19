package uk.wardy.shiftwake.ui.calendar

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: ShiftWakeDb
    private lateinit var vm: CalendarViewModel
    private lateinit var repo: RotaRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = ShiftWakeDb.createInMemory(context)
        repo = RotaRepository(db)
        runBlocking {
            val early = db.shiftTypes().getAll().first { it.name == "Early" }.id
            repo.setCycle(Cycle(LocalDate.of(2026, 12, 18), listOf(early)))
        }
        vm = CalendarViewModel(
            repo, MutableStateFlow<CachedAlarm?>(null),
            Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC), ZoneId.of("Europe/London"), SavedStateHandle(),
        )
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private fun show() = rule.setContent {
        ShiftWakeTheme { CalendarScreen(vm, missing = emptySet(), onFix = {}, onImport = {}, onSettings = {}) }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun twoPaneShowsDayPanelWithoutSheet() {
        show()
        rule.waitUntil(5_000) { rule.onAllNodesWithTagCount(DAY_PANEL_TAG) > 0 }
        rule.onNodeWithTag(DAY_PANEL_TAG).assertIsDisplayed()
        rule.onNodeWithText("Friday 18 December").assertIsDisplayed()
        rule.onNodeWithText("Change shift").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactOpensSheetOnTap() {
        show()
        rule.onNodeWithTag(DAY_PANEL_TAG).assertDoesNotExist()
        rule.onNode(hasContentDescription("Friday 18 December", substring = true)).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTagCount(DAY_PANEL_TAG) > 0 }
        rule.onNodeWithText("Mark leave").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun calendarShowsHolidayMarker() {
        runBlocking { repo.upsertHoliday(Holiday(0, LocalDate.of(2026, 12, 18), LocalDate.of(2026, 12, 19), "Skiing")) }
        show()
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasContentDescription("holiday Skiing", substring = true)).fetchSemanticsNodes().size == 2
        }
        // Both days keep their shift chip, and the day outside the range has no marker.
        rule.onNode(hasContentDescription("Friday 18 December", substring = true)).assertIsDisplayed()
        rule.onNode(hasContentDescription("Saturday 19 December", substring = true)).assertIsDisplayed()
        rule.onAllNodes(hasContentDescription("holiday", substring = true)).assertCountEquals(2)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun dayPanelShowsHolidayAndActions() {
        runBlocking { repo.upsertHoliday(Holiday(0, LocalDate.of(2026, 12, 18), LocalDate.of(2026, 12, 24), "Skiing")) }
        show()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Holiday: Skiing (18 Dec – 24 Dec)").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Edit").assertIsDisplayed()
        rule.onNodeWithText("Delete").assertIsDisplayed()
        rule.onNodeWithText("Mark holiday…").assertDoesNotExist()
        // Edit opens the editor on the existing holiday.
        rule.onNodeWithText("Edit").performClick()
        rule.onNodeWithText("Edit holiday").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        // Delete removes it, and the day offers "Mark holiday…" again.
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Mark holiday…").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(runBlocking { repo.observeHolidays().first() }.isEmpty())
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun dayPanelDeleteOffersUndo() {
        val id = runBlocking { repo.upsertHoliday(Holiday(0, LocalDate.of(2026, 12, 18), LocalDate.of(2026, 12, 24), "Skiing")) }
        show()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Holiday: Skiing (18 Dec – 24 Dec)").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("No alarm — holiday").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Holiday deleted").assertIsDisplayed()
        assertTrue(runBlocking { repo.observeHolidays().first() }.isEmpty())
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { runBlocking { repo.observeHolidays().first() }.isNotEmpty() }
        assertEquals(Holiday(id, LocalDate.of(2026, 12, 18), LocalDate.of(2026, 12, 24), "Skiing"), runBlocking { repo.observeHolidays().first() }.single())
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun markHolidayOpensEditorPrefilledWithTheDay() {
        show()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Mark holiday…").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Mark holiday…").performClick()
        rule.onNodeWithText("Start: Fri 18 Dec 2026").assertIsDisplayed()
        rule.onNodeWithText("End: Fri 18 Dec 2026").assertIsDisplayed()
        rule.onNodeWithText("1 day").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(5_000) { runBlocking { repo.observeHolidays().first() }.isNotEmpty() }
        val saved = runBlocking { repo.observeHolidays().first() }.single()
        assertEquals(LocalDate.of(2026, 12, 18), saved.start)
        assertEquals(LocalDate.of(2026, 12, 18), saved.end)
        assertNull(saved.name)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}
