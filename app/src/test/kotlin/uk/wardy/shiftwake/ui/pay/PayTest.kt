package uk.wardy.shiftwake.ui.pay

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class PayTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("pay-test", Context.MODE_PRIVATE)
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

    private fun vm() = PayViewModel(
        repo, PayPrefs(prefs), Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC), ZoneId.of("Europe/London"), SavedStateHandle(),
    )

    /** 13 Early 06:00-14:15 shifts (1-13 Dec) and one overtime Late (14 Dec, 13:00-21:00). */
    private fun fakeRota() = runBlocking {
        val types = repo.observeShiftTypes().first()
        val early = types.first { it.name == "Early" }
        val late = types.first { it.name == "Late" }
        repo.upsertShiftType(early.copy(start = LocalTime.of(6, 0), end = LocalTime.of(14, 15)))
        for (day in 1..13) {
            repo.setOverride(DayOverride(LocalDate.of(2026, 12, day), OverrideKind.SWAP, early.id, null, null, null, Source.MANUAL))
        }
        repo.setOverride(DayOverride(LocalDate.of(2026, 12, 14), OverrideKind.OVERTIME, late.id, null, null, null, Source.MANUAL))
    }

    @Test
    fun paySettingsPersist() {
        val store = PayPrefs(prefs)
        assertEquals(PaySettings(null, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null), store.load())
        store.save(PaySettings(1250, OvertimeMode.FIXED, BigDecimal("2.0"), 1875))
        assertEquals(1250L, prefs.getLong("pay_hourly_pence", -1))
        assertEquals("FIXED", prefs.getString("pay_overtime_mode", null))
        assertEquals("2.0", prefs.getString("pay_overtime_multiplier", null))
        assertEquals(1875L, prefs.getLong("pay_overtime_pence", -1))
        assertEquals(PaySettings(1250, OvertimeMode.FIXED, BigDecimal("2.0"), 1875), PayPrefs(prefs).load())
        // Clearing the rate removes the key.
        store.save(PaySettings(null, OvertimeMode.SAME, BigDecimal("1.5"), null))
        assertFalse(prefs.contains("pay_hourly_pence"))
        assertEquals(OvertimeMode.SAME, PayPrefs(prefs).load().overtimeMode)
    }

    @Test
    fun hugeDigitsRejectedNoCrash() {
        assertEquals(null, parsePoundsToPence("9".repeat(40)))
        assertEquals(null, parsePoundsToPence("9".repeat(25) + ".99"))
        assertEquals(null, parseMultiplier("9".repeat(40)))
    }

    @Test
    fun exponentRejected() {
        assertEquals(null, parsePoundsToPence("1E30"))
        assertEquals(null, parsePoundsToPence("1e2"))
        assertEquals(null, parsePoundsToPence("+12"))
        assertEquals(null, parseMultiplier("1E0"))
    }

    @Test
    fun poundSignAccepted() {
        assertEquals(1250L, parsePoundsToPence("£12.50"))
        assertEquals(1250L, parsePoundsToPence(" £ 12.5 "))
        assertEquals(null, parsePoundsToPence("££12"))
    }

    @Test
    fun zeroRateTreatedAsUnset() {
        PayPrefs(prefs).save(PaySettings(0, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null))
        assertFalse(prefs.contains("pay_hourly_pence"))
        assertEquals(null, PayPrefs(prefs).load().hourlyRatePence)
        // An already-stored 0 also loads as not set.
        prefs.edit().putLong("pay_hourly_pence", 0).commit()
        assertEquals(null, PayPrefs(prefs).load().hourlyRatePence)
        fakeRota()
        rule.setContent { ShiftWakeTheme { PayScreen(vm(), onBack = {}, onSettings = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Hours: 108h 15m (incl. 7h 30m overtime)") > 0 }
        rule.onNodeWithText("Set your hourly rate in Settings to see pay").assertIsDisplayed()
    }

    @Test
    fun summaryUpdatesWhenRateChanges() {
        fakeRota()
        val vm = vm()
        rule.setContent { ShiftWakeTheme { PayScreen(vm, onBack = {}, onSettings = {}) } }
        rule.waitUntil(5_000) { vm.summary.value != null }
        assertEquals(null, vm.summary.value?.totalPayPence)
        PayPrefs(prefs).save(PaySettings(1250, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null))
        rule.waitUntil(5_000) { vm.summary.value?.totalPayPence == 140001L }
        rule.onNodeWithText("Pay: £1,259.38 normal + £140.63 overtime = £1,400.01").assertIsDisplayed()
    }

    @Test
    fun twoSameCodeOvertimeShiftsRender() {
        runBlocking {
            val late = repo.observeShiftTypes().first().first { it.name == "Late" }
            repeat(2) {
                repo.setOverride(DayOverride(LocalDate.of(2026, 12, 5), OverrideKind.OVERTIME, late.id, null, null, null, Source.MANUAL))
            }
        }
        PayPrefs(prefs).save(PaySettings(1250, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null))
        rule.setContent { ShiftWakeTheme { PayScreen(vm(), onBack = {}, onSettings = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("+L") == 2 }
    }

    @Test
    fun payScreenFixedOvertimeWithoutRatePrompts() {
        fakeRota()
        PayPrefs(prefs).save(PaySettings(1250, OvertimeMode.FIXED, BigDecimal("1.5"), null))
        rule.setContent { ShiftWakeTheme { PayScreen(vm(), onBack = {}, onSettings = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Set your overtime rate in Settings") > 0 }
        rule.onNodeWithText("Set your hourly rate in Settings to see pay").assertDoesNotExist()
    }

    @Test
    fun payInputParsingAndFormatting() {
        assertEquals(1250L, parsePoundsToPence("12.5"))
        assertEquals(99_999L, parsePoundsToPence("999.99"))
        assertEquals(null, parsePoundsToPence("1000"))
        assertEquals(null, parsePoundsToPence("12.345"))
        assertEquals(null, parsePoundsToPence("-1"))
        assertEquals(null, parsePoundsToPence(""))
        assertEquals(BigDecimal("1.5"), parseMultiplier("1.5"))
        assertEquals(null, parseMultiplier("0.9"))
        assertEquals(null, parseMultiplier("3.1"))
        assertEquals("£1,358.01", formatPence(135_801))
        assertEquals("120h 45m", formatMinutes(7245))
    }

    @Test
    fun payScreenShowsMonthTotals() {
        fakeRota()
        PayPrefs(prefs).save(PaySettings(1250, OvertimeMode.MULTIPLIER, BigDecimal("1.5"), null))
        rule.setContent { ShiftWakeTheme { PayScreen(vm(), onBack = {}, onSettings = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Hours: 108h 15m (incl. 7h 30m overtime)") > 0 }
        rule.onNodeWithText("December 2026").assertIsDisplayed()
        rule.onNodeWithText("Hours: 108h 15m (incl. 7h 30m overtime)").assertIsDisplayed()
        rule.onNodeWithText("Overtime:", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Pay: £1,259.38 normal + £140.63 overtime = £1,400.01").assertIsDisplayed()
        // The month switcher moves to January, which has no shifts.
        rule.onNodeWithText("Next ›").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("January 2027") > 0 }
        rule.onNodeWithText("Hours: 0h 00m").assertIsDisplayed()
    }

    @Test
    fun payScreenWithoutRatePrompts() {
        fakeRota()
        var openedSettings = false
        rule.setContent { ShiftWakeTheme { PayScreen(vm(), onBack = {}, onSettings = { openedSettings = true }) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Hours: 108h 15m (incl. 7h 30m overtime)") > 0 }
        rule.onNodeWithText("Set your hourly rate in Settings to see pay").assertIsDisplayed()
        rule.onNodeWithText("Open settings").performClick()
        assertEquals(true, openedSettings)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodesWithText(text).fetchSemanticsNodes().size
}
