package uk.wardy.shiftwake.update

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.core.update.ReleaseInfo
import uk.wardy.shiftwake.ui.settings.CheckStatus
import uk.wardy.shiftwake.ui.settings.UpdateSettingsSection
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class UpdateScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val release = ReleaseInfo("1.1.0", "Fixes a thing.\nAdds another thing.", "https://github.com/x.apk", 1000, Instant.EPOCH)

    @Test
    fun updateScreenShowsNotesAndButtons() {
        var installs = 0
        var notNow = 0
        rule.setContent {
            ShiftWakeTheme {
                UpdateScreen(
                    UpdateUiState(current = "1.0.0", release = release), onInstall = { installs++ }, onNotNow = { notNow++ },
                    onOpenInstallSettings = {}, onBack = {},
                )
            }
        }
        rule.onNodeWithText("Version 1.0.0").assertIsDisplayed()
        rule.onNodeWithText("Latest: 1.1.0").assertIsDisplayed()
        rule.onNodeWithText("Fixes a thing.\nAdds another thing.").assertIsDisplayed()
        rule.onNodeWithText("Download & install").performClick()
        rule.onNodeWithText("Not now").performClick()
        assertEquals(1, installs)
        assertEquals(1, notNow)
    }

    @Test
    fun updateScreenShowsProgressAndErrorsInPlainEnglish() {
        rule.setContent {
            ShiftWakeTheme {
                UpdateScreen(
                    UpdateUiState(current = "1.0.0", release = release, progress = 0.5f, message = "Couldn't download the update. Check your connection and try again."),
                    onInstall = {}, onNotNow = {}, onOpenInstallSettings = {}, onBack = {},
                )
            }
        }
        rule.onNodeWithText("Couldn't download the update. Check your connection and try again.").assertIsDisplayed()
        rule.onNodeWithText("Downloading… 50%").assertIsDisplayed()
    }

    @Test
    fun updateScreenExplainsInstallPermission() {
        var opened = 0
        rule.setContent {
            ShiftWakeTheme {
                UpdateScreen(
                    UpdateUiState(current = "1.0.0", release = release, needsInstallPermission = true),
                    onInstall = {}, onNotNow = {}, onOpenInstallSettings = { opened++ }, onBack = {},
                )
            }
        }
        rule.onNodeWithText("Open settings").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun settingsSectionShowsVersionStatusAndPrivacyNote() {
        var checks = 0
        var auto: Boolean? = null
        var status by mutableStateOf(CheckStatus.IDLE)
        rule.setContent {
            ShiftWakeTheme {
                UpdateSettingsSection("1.0.0", "19 Dec 2026, 10:00", true, status, onCheck = { checks++ }, onAutoChange = { auto = it })
            }
        }
        rule.onNodeWithText("Version 1.0.0").assertIsDisplayed()
        rule.onNodeWithText("Last checked: 19 Dec 2026, 10:00").assertIsDisplayed()
        rule.onNodeWithText("ShiftWake only goes online to check GitHub for updates. Nothing about you or your rota is sent.").assertIsDisplayed()
        rule.onNodeWithText("Check for updates").performClick()
        assertEquals(1, checks)
        rule.onNodeWithText("Check automatically once a day").performClick()
        assertEquals(false, auto)
        status = CheckStatus.CHECKING
        rule.onNodeWithText("Checking…").assertIsDisplayed()
        status = CheckStatus.UP_TO_DATE
        rule.onNodeWithText("You're up to date").assertIsDisplayed()
        status = CheckStatus.FAILED
        rule.onNodeWithText("Couldn't check — try again later").assertIsDisplayed()
    }
}
