package uk.wardy.shiftwake.ui.onboarding

import android.app.Application
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.MainDispatcherRule
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.ui.ShiftWakeNavHost
import uk.wardy.shiftwake.ui.settings.BackupViewModel
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class WelcomeTest {
    @get:Rule(order = 0)
    val main = MainDispatcherRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val graph get() = (context as ShiftWakeApp).graph

    @Before
    fun setUp() {
        main.onFinished { graph.db.close() } // registered first, so it runs after the ViewModels are cancelled
    }

    private fun onboardingVm() = main.track(OnboardingViewModel(
        graph.repository, graph.settings, graph.clock, graph.zone, graph.sounds,
    ))

    private fun backupVm(bytes: () -> ByteArray) = main.track(BackupViewModel(
        graph.backupWriter, graph.backupRestorer, graph.settings, graph.zone, { LocalDate.of(2026, 12, 19) },
        openIn = { ByteArrayInputStream(bytes()) }, openOut = { null },
    ))

    private fun exportBackup(): ByteArray {
        val out = ByteArrayOutputStream()
        runBlocking { graph.backupWriter.write(out) }
        return out.toByteArray()
    }

    @Test
    fun firstLaunchOpensSetup() {
        // Fresh install: setup (the Welcome page) comes first, not the calendar.
        rule.setContent { ShiftWakeTheme { ShiftWakeNavHost(graph) } }
        rule.onNodeWithText("Shift alarms that follow your rota").assertIsDisplayed()
        rule.onNodeWithText("Import roster").assertDoesNotExist()
        rule.onNodeWithText("Set up").performClick()
        rule.onNodeWithText("Add shift type").assertExists()
    }

    @Test
    fun afterSetupAndOnRelaunchTheCalendarOpens() {
        runBlocking {
            val vm = onboardingVm()
            vm.append(graph.db.shiftTypes().getAll().first().id)
            assertTrue(vm.finish().isSuccess)
        }
        assertTrue(graph.settings.getBoolean(PREF_ONBOARDED, false))
        rule.setContent { ShiftWakeTheme { ShiftWakeNavHost(graph) } }
        rule.onNodeWithText("Import roster").assertIsDisplayed()
        rule.onNodeWithText("Set up").assertDoesNotExist()
    }

    @Test
    fun welcomeShowsSetupAndRestore() {
        rule.setContent { ShiftWakeTheme { OnboardingFlow(onboardingVm(), backupVm { ByteArray(0) }, onFinished = {}) } }
        rule.onNodeWithText("ShiftWake Alarm").assertIsDisplayed()
        rule.onNodeWithText("Shift alarms that follow your rota").assertIsDisplayed()
        rule.onNodeWithText("Set up").assertIsDisplayed()
        rule.onNodeWithText("Restore from a backup").assertIsDisplayed()
        rule.onNodeWithText("Set up").performClick()
        rule.onNodeWithText("Add shift type").assertExists()
    }

    /** The restore works on IO threads, so give them real time while the UI settles. */
    private fun awaitUntil(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!cond()) {
            rule.waitForIdle()
            check(System.currentTimeMillis() < end) { "Timed out" }
            Thread.sleep(10)
        }
    }

    private fun restoreWhileWelcomeShows(onboardedInBackup: Boolean): Boolean {
        if (onboardedInBackup) graph.settings.edit().putBoolean(PREF_ONBOARDED, true).commit()
        val bytes = exportBackup()
        graph.settings.edit().clear().commit()
        var finished = false
        val bvm = backupVm { bytes }
        rule.setContent { ShiftWakeTheme { OnboardingFlow(onboardingVm(), bvm, onFinished = { finished = true }) } }
        val msgs = java.util.concurrent.CopyOnWriteArrayList<String>()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { bvm.messages.collect { msgs += it } }
        rule.runOnUiThread { bvm.load(Uri.parse("content://test/backup")) }
        awaitUntil { msgs.isNotEmpty() || bvm.ui.value.pending != null }
        assertTrue(msgs.toString(), bvm.ui.value.pending != null)
        rule.runOnUiThread { bvm.confirmRestore() }
        awaitUntil { !bvm.ui.value.busy && bvm.ui.value.pending == null && bvm.restoredCount.value > 0 }
        rule.waitForIdle()
        return finished
    }

    @Test
    fun restoreFromWelcomeGoesToCalendar() {
        assertTrue(restoreWhileWelcomeShows(onboardedInBackup = true))
    }

    @Test
    fun restoreWithoutOnboardedContinuesSetup() {
        assertFalse(restoreWhileWelcomeShows(onboardedInBackup = false))
        rule.onNodeWithText("Add shift type").assertExists()
        assertEquals(false, graph.settings.getBoolean(PREF_ONBOARDED, false))
    }
}
