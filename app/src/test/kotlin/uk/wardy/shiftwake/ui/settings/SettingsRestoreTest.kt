package uk.wardy.shiftwake.ui.settings

import android.app.Application
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.MainDispatcherRule
import uk.wardy.shiftwake.PREF_SKIP_HOLIDAYS
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.backup.BackupReader
import uk.wardy.shiftwake.ui.Routes
import uk.wardy.shiftwake.ui.ShiftWakeNavHost
import uk.wardy.shiftwake.ui.importer.PREF_ROSTER_NAME
import uk.wardy.shiftwake.ui.onboarding.PREF_ONBOARDED
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class SettingsRestoreTest {
    @get:Rule(order = 0)
    val main = MainDispatcherRule()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val graph get() = (context as ShiftWakeApp).graph

    @Test
    fun settingsReflectRestore() {
        main.onFinished { graph.db.close() }
        graph.settings.edit()
            .putBoolean(PREF_ONBOARDED, true)
            .putString(PREF_ROSTER_NAME, "Jamie Rivers")
            .putBoolean(PREF_SKIP_HOLIDAYS, true)
            .commit()
        graph.clockBackupStore.enabled = true
        val bytes = ByteArrayOutputStream().also { runBlocking { graph.backupWriter.write(it) } }.toByteArray()

        // Different values on screen before the restore.
        graph.settings.edit().putString(PREF_ROSTER_NAME, "Someone Else").putBoolean(PREF_SKIP_HOLIDAYS, false).commit()
        graph.clockBackupStore.enabled = false

        lateinit var nav: NavHostController
        rule.setContent {
            nav = rememberNavController()
            ShiftWakeTheme { ShiftWakeNavHost(graph, nav = nav) }
        }
        rule.runOnUiThread { nav.navigate(Routes.SETTINGS) }
        rule.onNodeWithText("Someone Else").assertExists()
        rule.onNodeWithText("No alarms on holidays").assertIsOff()
        rule.onNodeWithText("Backup alarm in Clock app").assertIsOff()

        // The settings screen stays open while the backup is restored.
        runBlocking { graph.backupRestorer.restore(BackupReader.read(ByteArrayInputStream(bytes), graph.zone)) }
        rule.waitForIdle()

        rule.onNodeWithText("Jamie Rivers").assertExists()
        rule.onNodeWithText("Someone Else").assertDoesNotExist()
        rule.onNodeWithText("No alarms on holidays").assertIsOn()
        rule.onNodeWithText("Backup alarm in Clock app").assertIsOn()
    }
}
