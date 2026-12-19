package uk.wardy.shiftwake.ui.stats

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.core.pay.YearStats
import uk.wardy.shiftwake.core.pay.yearStats
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.ui.pay.PayPrefs
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

private const val KEY_YEAR = "year"

/** The Stats screen's state: the visible year and its totals. */
class StatsViewModel(
    repo: RotaRepository,
    prefs: PayPrefs,
    clock: Clock,
    private val zone: ZoneId,
    private val state: SavedStateHandle = SavedStateHandle(),
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val thisYear = LocalDate.now(clock.withZone(zone)).year

    private val _year = MutableStateFlow(state.get<Int>(KEY_YEAR) ?: thisYear)
    val year: StateFlow<Int> = _year.asStateFlow()

    /** The years the switcher reaches: every year with an override or holiday, and this year. */
    val years: StateFlow<IntRange> = combine(repo.observeOverrides(), repo.observeHolidays()) { overrides, holidays ->
        val data = overrides.map { it.date.year } + holidays.flatMap { listOf(it.start.year, it.end.year) } + thisYear
        data.min()..data.max()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, thisYear..thisYear)

    /** Shift colour (ARGB) by short code. */
    val colors: StateFlow<Map<String, Int>> = repo.observeShiftTypes()
        .map { types -> types.associate { it.shortCode to it.colorArgb } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Shift type name by short code. */
    val names: StateFlow<Map<String, String>> = repo.observeShiftTypes()
        .map { types -> types.associate { it.shortCode to it.name } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Null until the first calculation. */
    val stats: StateFlow<YearStats?> = combine(repo.observeResolver(), _year, prefs.flow) { resolver, year, settings ->
        yearStats(resolver, year, settings, zone)
    }.flowOn(computeDispatcher).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun move(by: Int) {
        val next = (_year.value + by).coerceIn(years.value)
        _year.value = next
        state[KEY_YEAR] = next
    }

    fun prevYear() = move(-1)
    fun nextYear() = move(1)

    companion object {
        fun factory(graph: AppGraph): ViewModelProvider.Factory = viewModelFactory {
            initializer { StatsViewModel(graph.repository, graph.payPrefs, graph.clock, graph.zone, createSavedStateHandle()) }
        }
    }
}
