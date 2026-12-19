package uk.wardy.shiftwake.ui.settings

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.PREF_SKIP_HOLIDAYS
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.awaitJobs
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.ui.theme.ShiftWakeTheme
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class HolidaySettingsTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun switchShowsTextAndReportsChange() {
        var value = true
        var reported: Boolean? = null
        rule.setContent {
            ShiftWakeTheme { SkipHolidaysSwitch(checked = value, onChange = { reported = it; value = it }) }
        }
        rule.onNodeWithText("No alarms on holidays").assertIsDisplayed()
        rule.onNodeWithText("Alarms won't ring on days you've marked as holiday").assertIsDisplayed()
        rule.onNodeWithText("No alarms on holidays").performClick()
        assertEquals(false, reported)
    }

    @Test
    fun settingToggleReschedules() = runBlocking {
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val graph = (context as ShiftWakeApp).graph
        val prefs = graph.settings
        prefs.edit().remove(PREF_SKIP_HOLIDAYS).commit()
        graph.snoozes.clear()
        try {
            // Default is on.
            assertTrue(graph.skipHolidays())
            val early = graph.db.shiftTypes().getAll().first { it.name == "Early" }.id
            graph.repository.setCycle(Cycle(LocalDate.of(2026, 12, 19), listOf(early)))
            graph.repository.upsertHoliday(Holiday(0, LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 19), null))
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            // Only the setAlarmClock alarm (it has a show intent), not the inexact backup-check alarm.
            val triggers = { shadowOf(alarmManager).scheduledAlarms.filter { it.showIntent != null }.map { it.triggerAtMs } }

            awaitJobs(graph.requestReschedule())
            assertEquals(listOf(Instant.parse("2026-12-20T04:00:00Z").toEpochMilli()), triggers())

            // Turning the setting off saves it and re-plans: the holiday's alarm is back.
            awaitJobs(graph.setSkipHolidays(false))
            assertEquals(false, prefs.getBoolean(PREF_SKIP_HOLIDAYS, true))
            assertEquals(listOf(Instant.parse("2026-12-19T04:00:00Z").toEpochMilli()), triggers())

            awaitJobs(graph.setSkipHolidays(true))
            assertEquals(listOf(Instant.parse("2026-12-20T04:00:00Z").toEpochMilli()), triggers())
        } finally {
            prefs.edit().remove(PREF_SKIP_HOLIDAYS).commit()
            graph.db.close()
        }
    }
}
