package uk.wardy.shiftwake.ui.calendar

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.core.model.Cycle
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

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = ShiftWakeDb.createInMemory(context)
        val repo = RotaRepository(db)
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

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}
