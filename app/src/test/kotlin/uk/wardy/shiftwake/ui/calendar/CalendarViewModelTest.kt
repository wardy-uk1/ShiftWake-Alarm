package uk.wardy.shiftwake.ui.calendar

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import androidx.compose.ui.graphics.luminance
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.Source
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModelTest {
    private val zone = ZoneId.of("Europe/London")
    private val clock = Clock.fixed(TestShiftWakeApp.TEST_NOW, ZoneOffset.UTC)
    private val registered = MutableStateFlow<CachedAlarm?>(null)
    private lateinit var db: ShiftWakeDb
    private lateinit var repo: RotaRepository
    private lateinit var vm: CalendarViewModel
    private var early = 0L
    private var late = 0L

    private val fri18 = LocalDate.of(2026, 12, 18)
    private val mon21 = LocalDate.of(2026, 12, 21)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = ShiftWakeDb.createInMemory(context)
        repo = RotaRepository(db)
        runBlocking {
            val types = db.shiftTypes().getAll()
            early = types.first { it.name == "Early" }.id
            late = types.first { it.name == "Late" }.id
            val off = types.first { it.name == "Off" }.id
            // Fri 18 Early, Sat 19 Late, Sun 20 Off, Mon 21 Early ...
            repo.setCycle(Cycle(fri18, listOf(early, late, off)))
        }
        vm = CalendarViewModel(repo, registered, clock, zone, SavedStateHandle())
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun cell(date: LocalDate, until: (DayCell) -> Boolean = { true }): DayCell = runBlocking {
        withTimeout(10_000) {
            vm.month.first { m -> m.days.firstOrNull { it.date == date }?.let(until) == true }
                .days.first { it.date == date }
        }
    }

    @Test
    fun monthStartsMonday() {
        val days = runBlocking { vm.month.first().days }
        assertEquals(LocalDate.of(2026, 11, 30), days.first().date)
        assertFalse(days.first().inMonth)
        assertEquals(LocalDate.of(2027, 1, 3), days.last().date)
        assertEquals(0, days.size % 7)
        assertTrue(cell(fri18).isToday)
    }

    @Test
    fun overrideDotShown() {
        assertFalse(cell(mon21) { it.codes == listOf("E") }.hasOverride)
        vm.swap(mon21, late)
        val c = cell(mon21) { it.hasOverride }
        assertEquals(listOf("L"), c.codes)
        assertFalse(cell(fri18).hasOverride)
    }

    @Test
    fun resetToCycleClearsOverrides() {
        vm.swap(mon21, late)
        vm.addOvertime(mon21, late)
        cell(mon21) { it.hasOverride }
        vm.resetToCycle(mon21)
        val c = cell(mon21) { !it.hasOverride }
        assertEquals(listOf("E"), c.codes)
    }

    @Test
    fun headerShowsNextAlarm() {
        registered.value = CachedAlarm(Instant.parse("2026-12-19T04:00:00Z"), LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 0, "Early")
        assertEquals("Next: Early · Sat 19 Dec · alarm 04:00", runBlocking { vm.header.first { it.startsWith("Next") } })
    }

    @Test
    fun noAlarmsHeader() {
        assertEquals("No alarms set", vm.header.value)
    }

    @Test
    fun snoozeHeaderText() {
        registered.value = CachedAlarm(Instant.parse("2026-12-19T04:09:00Z"), LocalDate.of(2026, 12, 19), LocalTime.of(5, 0), 1, "Early")
        assertEquals("Snoozed: Early · alarm 04:09", runBlocking { vm.header.first { it.startsWith("Snoozed") } })
    }

    @Test
    fun skipToggles() {
        assertFalse(cell(mon21).skipped)
        vm.toggleSkip(mon21)
        assertTrue(cell(mon21) { it.skipped }.skipped)
        vm.toggleSkip(mon21)
        assertFalse(cell(mon21) { !it.skipped }.skipped)
    }

    @Test
    fun overtimeShownWithPlus() {
        vm.addOvertime(mon21, late)
        assertEquals(listOf("E", "+L"), cell(mon21) { it.codes.size == 2 }.codes)
    }

    @Test
    fun leaveShowsAL() {
        vm.markLeave(mon21)
        assertEquals(listOf("AL"), cell(mon21) { it.codes == listOf("AL") }.codes)
        vm.markSick(mon21)
        assertEquals(listOf("S"), cell(mon21) { it.codes == listOf("S") }.codes)
    }

    @Test
    fun monthRangeIsLimitedToTwoYears() {
        repeat(30) { vm.nextMonth() }
        assertEquals(java.time.YearMonth.of(2028, 12), vm.visibleMonth.value)
        repeat(60) { vm.prevMonth() }
        assertEquals(java.time.YearMonth.of(2024, 12), vm.visibleMonth.value)
        vm.goToToday()
        assertEquals(java.time.YearMonth.of(2026, 12), vm.visibleMonth.value)
    }

    @Test
    fun dayDetailDescribesSource() {
        val d1 = runBlocking { withTimeout(10_000) { vm.panel.first { it.shifts.isNotEmpty() } } }
        assertEquals("Friday 18 December", d1.title)
        assertEquals("From your cycle", d1.source)
        runBlocking { repo.setOverride(DayOverride(fri18, OverrideKind.SWAP, late, null, null, null, Source.IMPORT)) }
        val d2 = runBlocking { withTimeout(10_000) { vm.panel.first { it.overridden } } }
        assertEquals("Imported", d2.source)
    }

    @Test
    fun cycleOffDayShowsO() {
        val c = cell(LocalDate.of(2026, 12, 20)) { it.codes == listOf("O") }
        assertFalse(c.hasOverride)
        val d = runBlocking { vm.select(LocalDate.of(2026, 12, 20)); withTimeout(10_000) { vm.panel.first { it.date == LocalDate.of(2026, 12, 20) && it.cycleRest } } }
        assertTrue(d.shifts.isEmpty())
    }

    @Test
    fun alarmOnPreviousDayShowsItsOwnDay() {
        registered.value = CachedAlarm(Instant.parse("2026-12-18T23:00:00Z"), LocalDate.of(2026, 12, 19), LocalTime.of(0, 30), 0, "Night")
        assertEquals("Next: Night · Sat 19 Dec · alarm Fri 23:00", runBlocking { vm.header.first { it.startsWith("Next") } })
    }

    @Test
    fun headerChecksUntilSettled() {
        val settled = MutableStateFlow(false)
        val v = CalendarViewModel(repo, registered, clock, zone, SavedStateHandle(), settled)
        try {
            assertEquals("Checking alarms…", v.header.value)
            settled.value = true
            assertEquals("No alarms set", runBlocking { v.header.first { it != "Checking alarms…" } })
        } finally {
            v.viewModelScope.cancel()
        }
    }

    @Test
    fun chipTextContrastAtLeast4_5() {
        listOf(0xFF26A69A, 0xFFFFB300, 0xFF6B7280, 0xFF1E3A8A, 0xFFF5F5F5, 0xFF000000).forEach { argb ->
            val bg = androidx.compose.ui.graphics.Color(argb.toInt()).luminance()
            val fg = chipTextColor(argb.toInt()).luminance()
            val ratio = (maxOf(bg, fg) + 0.05f) / (minOf(bg, fg) + 0.05f)
            assertTrue("#${argb.toString(16)} ratio $ratio", ratio >= 4.5f)
        }
    }
}
