package uk.wardy.shiftwake.ui.importer

import android.app.Application
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import androidx.lifecycle.viewModelScope
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.core.roster.TextLine
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import uk.wardy.shiftwake.importer.DataStoreColumnMaps
import uk.wardy.shiftwake.importer.Extracted
import uk.wardy.shiftwake.importer.ImportSource
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.io.File
import java.time.Clock
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ReviewScreenSizesTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: ShiftWakeDb
    private lateinit var vm: ImportViewModel
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = ShiftWakeDb.createInMemory(context)
        scope = CoroutineScope(Dispatchers.IO + Job())
        val store = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "cols.preferences_pb") }
        val source = object : ImportSource {
            override suspend fun extract(uri: Uri) = Extracted.Lines((21..30).map { TextLine("$it/12 E") })
        }
        vm = ImportViewModel(
            RotaRepository(db), { source }, DataStoreColumnMaps(store),
            Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC), ZoneId.of("Europe/London"),
        )
        vm.load(Uri.parse("content://test/roster"))
        runBlocking { withTimeout(10_000) { vm.state.first { it is ImportUi.Review } } }
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        scope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun visibleRows(): Int {
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        return rule.onAllNodes(SemanticsMatcher("include switch") {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { d -> d.startsWith("Include") } == true
        }).fetchSemanticsNodes().count { root.contains(it.boundsInRoot.center) }
    }

    private fun show() = rule.setContent { ShiftWakeTheme { ReviewScreen(vm, onBack = {}) } }

    private fun check(minRows: Int) {
        show()
        rule.onNodeWithTag(SAVE_IMPORT_TAG).assertIsDisplayed()
        val n = visibleRows()
        assertTrue("only $n rows visible", n >= minRows)
    }

    @Test @Config(qualifiers = "w640dp-h360dp-land")
    fun phoneLandscapeShowsThreeRows() = check(3)

    @Test @Config(qualifiers = "w360dp-h640dp")
    fun phonePortrait() = check(3)

    @Test @Config(qualifiers = "w800dp-h1280dp")
    fun tabletPortrait() = check(3)

    @Test @Config(qualifiers = "w1280dp-h800dp-land")
    fun tabletLandscape() = check(3)
}
