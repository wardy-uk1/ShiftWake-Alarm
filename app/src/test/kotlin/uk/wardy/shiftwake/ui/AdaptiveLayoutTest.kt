package uk.wardy.shiftwake.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.foundation.layout.WindowInsets
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class AdaptiveLayoutTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun layoutUsesCentredColumnOnExpanded() {
        rule.setContent { ShiftWakeTheme { AdaptiveColumn { Text("hello") } } }
        rule.onNodeWithTag(ADAPTIVE_COLUMN_TAG).assertWidthIsEqualTo(600.dp)
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp")
    fun layoutUsesCentredColumnOnMedium() {
        rule.setContent { ShiftWakeTheme { AdaptiveColumn { Text("hello") } } }
        rule.onNodeWithTag(ADAPTIVE_COLUMN_TAG).assertWidthIsEqualTo(600.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutFillsWidthOnCompact() {
        rule.setContent { ShiftWakeTheme { AdaptiveColumn { Text("hello") } } }
        rule.onNodeWithTag(ADAPTIVE_COLUMN_TAG).assertWidthIsEqualTo(360.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun scaffoldKeepsClearOfInsets() {
        rule.setContent {
            ShiftWakeTheme { ScreenScaffold(title = "T", onBack = {}, insets = WindowInsets(top = 40.dp)) { Text("x") } }
        }
        val top = rule.onNodeWithText("Back").getUnclippedBoundsInRoot().top
        assertTrue("top was $top", top >= 40.dp)
    }
}
