package uk.wardy.shiftwake.ring

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.PREF_THEME_MODE
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.ui.theme.Accent
import uk.wardy.shiftwake.ui.theme.OffWhite
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import uk.wardy.shiftwake.ui.theme.ThemeMode
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class RingScreenDarkTest {
    @get:Rule
    val rule = createComposeRule()

    private val ui = RingUi("Early", LocalDate.of(2026, 12, 19), LocalTime.of(4, 30), 0, true, 9)

    @Test
    fun ringScreenAlwaysDark() {
        val graph = (ApplicationProvider.getApplicationContext<Application>() as ShiftWakeApp).graph
        graph.settings.edit().putString(PREF_THEME_MODE, "light").commit()
        rule.setContent { ShiftWakeTheme(ThemeMode.LIGHT) { RingScreen(ui, onDismiss = {}, onSnooze = {}) } }
        // The ring text uses the dark scheme's colours (off-white time, amber label), not the light scheme's.
        assertEquals(OffWhite, textColor("04:30"))
        assertEquals(Accent, textColor("Early"))
    }

    private fun textColor(text: String): Color {
        val results = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.first().layoutInput.style.color
    }
}
