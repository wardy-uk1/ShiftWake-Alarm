package uk.wardy.shiftwake.ring

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class RingScreenAdaptiveTest {
    @get:Rule
    val rule = createComposeRule()

    private val ui = RingUi("Early", LocalDate.of(2026, 12, 19), LocalTime.of(4, 30), 0, true, 9)

    private fun show() = rule.setContent { RingScreen(ui, onDismiss = {}, onSnooze = {}) }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun ringScreenFitsShortLandscape() {
        show()
        rule.onNodeWithText("Dismiss").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("Snooze 9 min").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun ringScreenTwoPaneOnExpandedLandscape() {
        show()
        val time = rule.onNodeWithText("04:30").getUnclippedBoundsInRoot()
        val dismiss = rule.onNodeWithText("Dismiss").getUnclippedBoundsInRoot()
        assertTrue("time $time dismiss $dismiss", time.right <= dismiss.left)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun ringScreenStacksOnPhonePortrait() {
        show()
        val time = rule.onNodeWithText("04:30").getUnclippedBoundsInRoot()
        val dismiss = rule.onNodeWithText("Dismiss").getUnclippedBoundsInRoot()
        assertTrue("time $time dismiss $dismiss", time.bottom <= dismiss.top)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp")
    fun ringButtonsCappedAt480OnTablet() {
        show()
        val d = rule.onNodeWithText("Dismiss").getUnclippedBoundsInRoot()
        assertTrue("width ${d.right - d.left}", d.right - d.left <= 480.dp)
    }

    @Test
    @Config(qualifiers = "w900dp-h400dp-land", fontScale = 1.5f)
    fun ringTwoPaneShortTallFontScale() {
        show()
        rule.onNodeWithText("Dismiss").performScrollTo().assertIsDisplayed()
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        rule.onNodeWithText("04:30").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(results)
        assertEquals(1, results.first().lineCount)
    }
}
