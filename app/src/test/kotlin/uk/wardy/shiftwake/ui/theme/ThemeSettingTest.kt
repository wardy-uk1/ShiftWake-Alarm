package uk.wardy.shiftwake.ui.theme

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    /**
     * Robolectric does not measure real glyph widths (TextLayoutResult.hasVisualOverflow is true for any short
     * text), so this checks the text stays on one line without hitting maxLines and that its option has room
     * for the label at normal font sizes (at least 120dp wide; the old 360dp segmented row gave 107dp).
     */
    private fun assertNoTruncation(vararg labels: String) {
        for (label in labels) {
            val results = mutableListOf<TextLayoutResult>()
            val node = rule.onNodeWithText(label)
            node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
            assertEquals("$label wraps", 1, results.first().lineCount)
            assertFalse("$label hits maxLines", results.first().multiParagraph.didExceedMaxLines)
            val box = node.getUnclippedBoundsInRoot()
            assertTrue("$label has only ${box.right - box.left}", box.right - box.left >= 120.dp)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun appearanceNoTruncationAt360() {
        show()
        choose("Follow phone")
        assertNoTruncation("Follow phone", "☀ Light", "🌙 Dark")
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp")
    fun appearanceNoTruncationOnMedium() {
        show()
        choose("Follow phone")
        assertNoTruncation("Follow phone", "☀ Light", "🌙 Dark")
    }

    @Test
    fun lightPrimaryHasReadableContrastWithWhite() {
        fun lin(c: Float) = if (c <= 0.03928f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        val p = LightPrimary
        val lum = 0.2126f * lin(p.red) + 0.7152f * lin(p.green) + 0.0722f * lin(p.blue)
        val contrast = 1.05f / (lum + 0.05f)
        assertTrue("contrast $contrast", contrast >= 4.5f)
        assertEquals(Color(0xFF9E5F00), p)
    }

    @Test
    fun noHardcodedColoursInUi() {
        val root = listOf("app/src/main/kotlin", "src/main/kotlin").map { File(it) }.first { it.isDirectory }
        val files = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "/ui/" in it.invariantSeparatorsPath }
            .toList()
        assertTrue("only ${files.size} ui files scanned", files.size >= 20)
        // Exact file + line allow-list: the contrast picker and the amber "check" tag.
        val allowed = listOf(
            "MonthGrid.kt" to "Color.Black else Color.White",
            "ReviewScreen.kt" to "private val AMBER = Color(0xFFFFB300)",
            "ReviewScreen.kt" to """Tag("check", AMBER, Color.Black)""",
        )
        val pattern = Regex("""Color\.(Black|White)\b|Color\(0x""")
        val offenders = files.flatMap { f ->
            val inTheme = "/ui/theme/" in f.invariantSeparatorsPath
            f.readLines().withIndex().filter { (_, line) ->
                pattern.containsMatchIn(line) && !inTheme && allowed.none { (name, text) -> f.name == name && text in line }
            }.map { "${f.name}:${it.index + 1}" }
        }
        assertEquals("Hard-coded colours: $offenders", emptyList<String>(), offenders)
    }
}
