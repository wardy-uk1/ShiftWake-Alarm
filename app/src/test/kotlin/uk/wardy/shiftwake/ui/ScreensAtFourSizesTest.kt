package uk.wardy.shiftwake.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavHostController
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.ui.onboarding.PREF_ONBOARDED
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class ScreensAtFourSizesTest {
    @get:Rule
    val rule = createComposeRule()

    private val graph get() = (ApplicationProvider.getApplicationContext<Application>() as ShiftWakeApp).graph

    @Before
    fun onboarded() {
        graph.settings.edit().putBoolean(PREF_ONBOARDED, true).commit()
    }

    /** The action is on screen, or scrolling its screen brings it into view (not every screen scrolls). */
    private fun reach(text: String) {
        val node = rule.onNodeWithText(text)
        runCatching { node.performScrollTo() }
        node.assertIsDisplayed()
    }

    private fun all() {
        lateinit var nav: NavHostController
        rule.setContent {
            nav = rememberNavController()
            ShiftWakeTheme { ShiftWakeNavHost(graph, nav = nav) }
        }
        reach("Import roster")
        for ((route, primary) in listOf(Routes.SETTINGS to "Permissions", Routes.SETTINGS_SHIFT_TYPES to "Add shift type")) {
            rule.runOnUiThread { nav.navigate(route) }
            rule.waitForIdle()
            reach(primary)
        }
    }

    @Test @Config(qualifiers = "w360dp-h640dp")
    fun phonePortrait() = all()

    @Test @Config(qualifiers = "w640dp-h360dp-land")
    fun phoneLandscape() = all()

    @Test @Config(qualifiers = "w800dp-h1280dp")
    fun tabletPortrait() = all()

    @Test @Config(qualifiers = "w1280dp-h800dp-land")
    fun tabletLandscape() = all()
}
