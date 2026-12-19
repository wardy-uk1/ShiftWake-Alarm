package uk.wardy.shiftwake.ui.calendar

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.model.Source
import uk.wardy.shiftwake.core.rota.RotaResolver
import uk.wardy.shiftwake.data.RotaRepository
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** One day in the month grid. [codes] hold each shift's short code; overtime is marked with a leading "+". */
data class DayCell(
    val date: LocalDate,
    val codes: List<String>,
    val colors: List<Int>,
    val isToday: Boolean,
    val hasOverride: Boolean,
    val skipped: Boolean,
    val inMonth: Boolean,
    val holiday: Boolean = false,
    val holidayName: String? = null,
    val hasNote: Boolean = false,
)

/** The visible month as whole Monday-to-Sunday weeks. */
data class MonthUi(
    val month: YearMonth,
    val days: List<DayCell>,
    val canGoPrev: Boolean,
    val canGoNext: Boolean,
)

data class ShiftLine(
    val name: String,
    val colorArgb: Int,
    val start: LocalTime,
    val end: LocalTime,
    val overtime: Boolean,
)

/** What the day panel / sheet shows for one date. */
data class DayDetail(
    val date: LocalDate,
    val title: String,
    val shifts: List<ShiftLine>,
    val status: OverrideKind?,
    val source: String,
    val overridden: Boolean,
    val skipped: Boolean,
    /** True for a day off that comes from the cycle itself. */
    val cycleRest: Boolean,
    val holiday: Holiday? = null,
    /** True when a working shift falls on a holiday and the setting silences holiday alarms. */
    val holidayNoAlarm: Boolean = false,
    val note: String? = null,
)

private const val RANGE_MONTHS = 24L
private const val KEY_MONTH = "month"
private const val KEY_SELECTED = "selected"
internal const val FALLBACK_COLOR = 0xFF6B7280.toInt()
private val TITLE_FORMAT = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)
private val HEADER_DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
private val HEADER_DAY_TIME = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.UK)
private val HEADER_TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

class CalendarViewModel(
    private val repo: RotaRepository,
    registered: StateFlow<CachedAlarm?>,
    private val clock: Clock,
    private val zone: ZoneId,
    private val state: SavedStateHandle = SavedStateHandle(),
    settled: StateFlow<Boolean> = MutableStateFlow(true),
    skipHolidays: Flow<Boolean> = flowOf(true),
) : ViewModel() {
    val today: LocalDate get() = LocalDate.now(clock.withZone(zone))
    private val thisMonth = YearMonth.from(today)
    private val first = thisMonth.minusMonths(RANGE_MONTHS)
    private val last = thisMonth.plusMonths(RANGE_MONTHS)

    private val _visibleMonth = MutableStateFlow(
        state.get<String>(KEY_MONTH)?.let(YearMonth::parse)?.coerceIn(first, last) ?: thisMonth,
    )
    val visibleMonth: StateFlow<YearMonth> = _visibleMonth.asStateFlow()

    private val _selected = MutableStateFlow(state.get<String>(KEY_SELECTED)?.let(LocalDate::parse))

    /** The tapped day, or null. Compact and Medium screens show a sheet while it is set. */
    val selected: StateFlow<LocalDate?> = _selected.asStateFlow()

    val types: StateFlow<List<ShiftType>> = repo.observeShiftTypes()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val holidays: StateFlow<List<Holiday>> = repo.observeHolidays()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val month: StateFlow<MonthUi> = combine(
        repo.observeResolver(), repo.observeShiftTypes(), _visibleMonth,
    ) { resolver, types, ym -> buildMonth(resolver, types, ym) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, buildMonth(null, emptyList(), _visibleMonth.value))

    /** The selected day, or today when nothing is selected (the two-pane panel). */
    val panel: StateFlow<DayDetail> = combine(
        repo.observeResolver(), repo.observeOverrides(), _selected, skipHolidays,
    ) { resolver, overrides, sel, skip ->
        buildDetail(resolver, overrides.filter { it.date == (sel ?: today) }, sel ?: today, skip)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, buildDetail(null, emptyList(), _selected.value ?: today))

    /** "Checking alarms…" until the scheduler has settled (first reschedule or cache restore) with nothing known. */
    val header: StateFlow<String> = combine(registered, settled, ::headerText)
        .stateIn(viewModelScope, SharingStarted.Eagerly, headerText(registered.value, settled.value))

    fun select(date: LocalDate?) {
        _selected.value = date
        state[KEY_SELECTED] = date?.toString()
    }

    fun prevMonth() = setMonth(_visibleMonth.value.minusMonths(1))
    fun nextMonth() = setMonth(_visibleMonth.value.plusMonths(1))
    fun goToToday() = setMonth(thisMonth)

    private fun setMonth(ym: YearMonth) {
        val clamped = ym.coerceIn(first, last)
        _visibleMonth.value = clamped
        state[KEY_MONTH] = clamped.toString()
    }

    fun swap(date: LocalDate, typeId: Long) = set(date, OverrideKind.SWAP, typeId)
    fun addOvertime(date: LocalDate, typeId: Long) = set(date, OverrideKind.OVERTIME, typeId)
    fun markLeave(date: LocalDate) = set(date, OverrideKind.LEAVE, null)
    fun markSick(date: LocalDate) = set(date, OverrideKind.SICK, null)
    fun markOff(date: LocalDate) = set(date, OverrideKind.OFF, null)

    private fun set(date: LocalDate, kind: OverrideKind, typeId: Long?) {
        viewModelScope.launch { repo.setOverride(DayOverride(date, kind, typeId, null, null, null, Source.MANUAL)) }
    }

    fun toggleSkip(date: LocalDate) {
        viewModelScope.launch {
            // Flip what the user sees; fall back to the stored state for a date outside the grid.
            val skipped = month.value.days.firstOrNull { it.date == date }?.skipped
                ?: repo.currentResolver().resolveDay(date).alarmSkipped
            repo.setSkip(date, !skipped)
        }
    }

    fun saveHoliday(h: Holiday) {
        viewModelScope.launch { repo.upsertHoliday(h) }
    }

    fun deleteHoliday(id: Long) {
        viewModelScope.launch { repo.deleteHoliday(id) }
    }

    fun saveNote(date: LocalDate, text: String) {
        viewModelScope.launch { repo.setNote(date, text) }
    }

    fun deleteNote(date: LocalDate) {
        viewModelScope.launch { repo.deleteNote(date) }
    }

    fun resetToCycle(date: LocalDate) {
        viewModelScope.launch { repo.clearOverrides(date) }
    }

    private fun headerText(alarm: CachedAlarm?, settled: Boolean): String {
        alarm ?: return if (settled) "No alarms set" else "Checking alarms…"
        val at = alarm.triggerAt.atZone(zone)
        val time = at.format(HEADER_TIME)
        return when {
            alarm.snoozeCount > 0 -> "Snoozed: ${alarm.label} · alarm $time"
            // The alarm rings the day before the shift (e.g. a 00:30 Night): name both days.
            at.toLocalDate() != alarm.shiftDate ->
                "Next: ${alarm.label} · ${alarm.shiftDate.format(HEADER_DATE)} · alarm ${at.format(HEADER_DAY_TIME)}"
            else -> "Next: ${alarm.label} · ${alarm.shiftDate.format(HEADER_DATE)} · alarm $time"
        }
    }

    private fun buildMonth(resolver: RotaResolver?, types: List<ShiftType>, ym: YearMonth): MonthUi {
        val today = this.today
        val start = ym.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val end = ym.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        val days = generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }.map { d ->
            val r = resolver?.resolveDay(d)
            val codes = mutableListOf<String>()
            val colors = mutableListOf<Int>()
            r?.shifts?.forEach {
                codes += if (it.isOvertime) "+${it.type.shortCode}" else it.type.shortCode
                colors += it.type.colorArgb
            }
            r?.status?.let { kind ->
                val fallback = when (kind) { OverrideKind.LEAVE -> "AL"; OverrideKind.SICK -> "S"; else -> "O" }
                val type = types.firstOrNull { it.shortCode == fallback }
                codes += type?.shortCode ?: fallback
                colors += type?.colorArgb ?: FALLBACK_COLOR
            }
            r?.restType?.let { codes += it.shortCode; colors += it.colorArgb }
            DayCell(
                date = d, codes = codes, colors = colors, isToday = d == today,
                hasOverride = r?.fromOverride == true, skipped = r?.alarmSkipped == true,
                inMonth = YearMonth.from(d) == ym,
                holiday = r?.holiday != null, holidayName = r?.holiday?.name,
                hasNote = r?.note != null,
            )
        }.toList()
        return MonthUi(ym, days, canGoPrev = ym > first, canGoNext = ym < last)
    }

    private fun buildDetail(
        resolver: RotaResolver?,
        overrides: List<DayOverride>,
        date: LocalDate,
        skipHolidays: Boolean = true,
    ): DayDetail {
        val r = resolver?.resolveDay(date)
        val source = when {
            overrides.isEmpty() -> "From your cycle"
            overrides.all { it.source == Source.IMPORT } -> "Imported"
            else -> "Changed by you"
        }
        return DayDetail(
            date = date,
            title = date.format(TITLE_FORMAT),
            shifts = r?.shifts?.map { ShiftLine(it.type.name, it.type.colorArgb, it.start, it.end, it.isOvertime) }.orEmpty(),
            status = r?.status,
            source = source,
            overridden = r?.fromOverride == true,
            skipped = r?.alarmSkipped == true,
            cycleRest = r?.restType != null,
            holiday = r?.holiday,
            holidayNoAlarm = skipHolidays && r?.holiday != null && r.shifts.isNotEmpty(),
            note = r?.note,
        )
    }

    companion object {
        fun factory(graph: AppGraph): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                CalendarViewModel(
                    graph.repository, graph.scheduler.registered, graph.clock, graph.zone, createSavedStateHandle(),
                    skipHolidays = graph.skipHolidaysFlow,
                )
            }
        }
    }
}
