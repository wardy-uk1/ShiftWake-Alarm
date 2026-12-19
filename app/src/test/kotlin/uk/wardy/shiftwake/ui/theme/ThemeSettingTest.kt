package uk.wardy.shiftwake.ui.theme

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.PREF_THEME_MODE
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.ui.settings.AppearanceSetting
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class ThemeSettingTest {
    @get:Rule
    val rule = createComposeRule()

    private val graph get() = (ApplicationProvider.getApplicationContext<Application>() as ShiftWakeApp).graph
    private var background: Color = Color.Unspecified

    @Before
    fun reset() {
        graph.settings.edit().remove(PREF_THEME_MODE).commit()
    }

    private fun show() = rule.setContent {
        val mode by graph.themeModeFlow.collectAsState(ThemeMode.SYSTEM)
        ShiftWakeTheme(mode) {
            background = MaterialTheme.colorScheme.background
            AppearanceSetting(mode) { graph.setThemeMode(it) }
        }
    }

    /** Picks a segment through its click action (Robolectric's touch injection misses the right-hand segment). */
    private fun choose(label: String) {
        rule.onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    @Test
    fun themeSettingPersistsAndApplies() {
        show()
        choose("🌙 Dark")
        assertEquals(Color(0xFF000000), background)
        assertEquals("dark", graph.settings.getString(PREF_THEME_MODE, null))
        choose("☀ Light")
        assertEquals(Color(0xFFFFFFFF), background)
        assertEquals("light", graph.settings.getString(PREF_THEME_MODE, null))
    }

    @Test
    @Config(qualifiers = "+night")
    fun followPhoneUsesNightQualifier() {
        show()
        choose("☀ Light")
        assertEquals(Color(0xFFFFFFFF), background)
        choose("Follow phone")
        assertEquals(Color(0xFF000000), background)
        assertEquals("system", graph.settings.getString(PREF_THEME_MODE, null))
    }

    @Test
    @Config(qualifiers = "+notnight")
    fun followPhoneUsesLightByDay() {
        show()
        rule.waitForIdle()
        assertEquals(ThemeMode.SYSTEM, graph.themeMode())
        assertEquals(Color(0xFFFFFFFF), background)
    }

    @Test
    fun appearanceLabelsHaveSunAndMoon() {
        show()
        rule.onNodeWithText("Appearance").assertIsDisplayed()
        rule.onNodeWithText("☀ Light").assertIsDisplayed()
        rule.onNodeWithText("🌙 Dark").assertIsDisplayed()
        rule.onNodeWithText("Follow phone").assertIsDisplayed()
    }

    @Test
    fun noHardcodedColoursInUi() {
        val allowed = setOf("MonthGrid.kt", "ReviewScreen.kt") // the contrast picker and the amber "check" tag
        val root = File("src/main/kotlin")
        val offenders = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "/ui/" in it.invariantSeparatorsPath && it.name !in allowed }
            .flatMap { f -> f.readLines().withIndex().filter { Regex("""Color\.(Black|White)\b""").containsMatchIn(it.value) }.map { "${f.name}:${it.index + 1}" } }
            .toList()
        assertEquals("Hard-coded colours: $offenders", emptyList<String>(), offenders)
    }
}
