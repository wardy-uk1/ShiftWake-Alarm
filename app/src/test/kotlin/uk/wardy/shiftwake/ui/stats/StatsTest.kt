package uk.wardy.shiftwake.ui.stats

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.Source
import uk.wardy.shiftwake.core.pay.OvertimeMode
import uk.wardy.shiftwake.core.pay.PaySettings
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import uk.wardy.shiftwake.ui.pay.PayPrefs
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
@OptIn(ExperimentalCoroutinesApi::class)
class StatsTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("stats-test", Context.MODE_PRIVATE)
    private lateinit var db: ShiftWakeDb
    private lateinit var repo: RotaRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        prefs.edit().clear().commit()
        db = ShiftWakeDb.createInMemory(context)
        repo = RotaRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
        prefs.edit().clear().commit()
        Dispatchers.resetMain()
    }

    private fun vm() = StatsViewModel(
        repo, PayPrefs(prefs), Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC), ZoneId.of("Europe/London"), SavedStateHandle(), UnconfinedTestDispatcher(),
    )

    /** 13 Early shifts (1-13 Dec 2026), one overtime Late (14 Dec), 2 leave days, 1 sick day, and one Early in 2025. */
    private fun fixture() = runBlocking {
        val types = repo.observeShiftTypes().first()
        val early = types.first { it.name == "Early" }
        val late = types.first { it.name == "Late" }
        repo.upsertShiftType(early.copy(start = LocalTime.of(6, 0), end = LocalTime.of(14, 15)))
        for (day in 1..13) {
            repo.setOverride(DayOverride(LocalDate.of(2026, 12, day), OverrideKind.SWAP, early.id, null, null, null, Source.MANUAL))
        }
        repo.setOverride(DayOverride(LocalDate.of(2026, 12, 14), OverrideKind.OVERTIME, late.id, null, null, null, Source.MANUAL))
        repo.setOverride(DayOverride(LocalDate.of(2026, 12, 20), OverrideKind.LEAVE, null, null, null, null, Source.MANUAL))
        repo.setOverride(DayOverride(LocalDate.of(2026, 12, 21), OverrideKind.LEAVE, null, null, null, null, Source.MANUAL))
        repo.setOverride(DayOverride(LocalDate.of(2026, 12, 22), OverrideKind.SICK, null, null, null, null, Source.MANUAL))
        repo.setOverride(DayOverride(LocalDate.of(2025, 6, 2), OverrideKind.SWAP, early.id, null, null, null, Source.MANUAL))
    }

    private fun show(vm: StatsViewModel) {
        rule.setContent { ShiftWakeTheme { StatsScreen(vm, onBack = {}, onSettings = {}) } }
        rule.waitUntil(5_000) { vm.stats.value != null }
        rule.waitForIdle()
    }

    @Test
    fun statsScreenShowsCounts() {
        fixture()
        PayPrefs(prefs).save(PaySettings(1250, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null))
        show(vm())
        rule.onNodeWithText("2026").assertIsDisplayed()
        rule.onNodeWithTag("shift-E").assertIsDisplayed()
        rule.onNodeWithTag("shift-E").assertContentDescriptionEquals("Early: 13 shifts")
        rule.onNodeWithTag("shift-+L").assertContentDescriptionEquals("Overtime Late: 1 shift")
        rule.onNodeWithTag("stat-Overtime shifts").assertTextEquals("Overtime shifts", "1")
        rule.onNodeWithTag("stat-Total hours").assertTextEquals("Total hours", "108h 15m")
        rule.onNodeWithTag("stat-Holiday days").assertTextEquals("Holiday days", "0")
        rule.onNodeWithTag("stat-Annual leave days").assertTextEquals("Annual leave days", "2")
        rule.onNodeWithTag("stat-Sick days").assertTextEquals("Sick days", "1")
        rule.onNodeWithTag("stat-Estimated pay").assertTextEquals("Estimated pay", "£1,400.01")
    }

    @Test
    fun statsWithoutRatePromptsForRate() {
        fixture()
        show(vm())
        rule.onNodeWithText("Set your hourly rate in Settings").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun fixedOvertimeWithoutRatePromptsForOvertimeRate() {
        fixture()
        PayPrefs(prefs).save(PaySettings(1250, OvertimeMode.FIXED, BigDecimal("1.5"), null))
        show(vm())
        rule.onNodeWithText("Set your overtime rate in Settings").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Set your hourly rate in Settings").assertDoesNotExist()
    }

    @Test
    fun statsYearSwitch() {
        fixture()
        show(vm())
        rule.onNodeWithContentDescription("Next year").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Previous year").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("2025").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("shift-E").assertContentDescriptionEquals("Early: 1 shift")
        rule.onNodeWithTag("stat-Annual leave days").assertTextEquals("Annual leave days", "0")
        rule.onNodeWithContentDescription("Previous year").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Next year").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("2026").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("shift-E").assertContentDescriptionEquals("Early: 13 shifts")
    }

    @Test
    fun statsBarsHaveDescriptions() {
        fixture()
        show(vm())
        rule.onNodeWithContentDescription("December: 108 hours").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("March: 0 hours").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("January: 0 hours").performScrollTo().assertIsDisplayed()
    }
}

