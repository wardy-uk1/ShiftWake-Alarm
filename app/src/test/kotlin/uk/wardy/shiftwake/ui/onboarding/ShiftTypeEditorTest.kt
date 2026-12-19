package uk.wardy.shiftwake.ui.onboarding

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.time.Clock
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ShiftTypeEditorTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: ShiftWakeDb
    private lateinit var repo: RotaRepository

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

    @Test
    fun shiftTypeEditorHasUnpaidBreak() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val vm = OnboardingViewModel(
            repo, context.getSharedPreferences("editor-test", 0), Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC),
            ZoneId.of("Europe/London"), SoundStore(context),
        )
        val early = runBlocking { repo.observeShiftTypes().first().first { it.name == "Early" } }
        assertEquals(30, early.unpaidBreakMinutes)
        rule.setContent {
            ShiftWakeTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { ShiftTypeEditor(early, vm, onClose = {}) }
            }
        }
        rule.onNodeWithText("Unpaid break").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("30 min").assertIsDisplayed()
        rule.onNode(hasContentDescription("Increase Unpaid break")).performScrollTo().performClick()
        rule.onNodeWithText("35 min").assertIsDisplayed()
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.waitUntil(5_000) { runBlocking { repo.observeShiftTypes().first().first { it.name == "Early" }.unpaidBreakMinutes } == 35 }
    }

    @Test
    fun unpaidBreakHiddenForNonWorkingTypes() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val vm = OnboardingViewModel(
            repo, context.getSharedPreferences("editor-test", 0), Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC),
            ZoneId.of("Europe/London"), SoundStore(context),
        )
        val off = runBlocking { repo.observeShiftTypes().first().first { it.name == "Off" } }
        rule.setContent {
            ShiftWakeTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { ShiftTypeEditor(off, vm, onClose = {}) }
            }
        }
        rule.onNodeWithText("Alarm before shift").assertExists()
        rule.onNodeWithText("Unpaid break").assertDoesNotExist()
    }
}
