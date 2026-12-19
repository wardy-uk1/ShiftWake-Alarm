package uk.wardy.shiftwake.ui.pay

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.core.pay.MonthSummary
import uk.wardy.shiftwake.core.pay.monthSummary
import uk.wardy.shiftwake.data.RotaRepository
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

private const val RANGE_MONTHS = 24L
private const val KEY_MONTH = "month"

/** The Hours & pay screen's state: the visible month (within 24 months of today) and its totals. */
class PayViewModel(
    repo: RotaRepository,
    private val prefs: PayPrefs,
    clock: Clock,
    private val zone: ZoneId,
    private val state: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val thisMonth = YearMonth.from(LocalDate.now(clock.withZone(zone)))
    private val first = thisMonth.minusMonths(RANGE_MONTHS)
    private val last = thisMonth.plusMonths(RANGE_MONTHS)

    private val _month = MutableStateFlow(state.get<String>(KEY_MONTH)?.let(YearMonth::parse)?.coerceIn(first, last) ?: thisMonth)
    val month: StateFlow<YearMonth> = _month.asStateFlow()

    /** The earliest and latest month the switcher reaches. */
    val range: ClosedRange<YearMonth> = first..last

    /** Null until the first calculation. */
    val summary: StateFlow<MonthSummary?> = combine(repo.observeResolver(), _month, prefs.flow) { resolver, ym, settings ->
        monthSummary(resolver, ym, settings, zone)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun move(by: Long) {
        val next = _month.value.plusMonths(by).coerceIn(first, last)
        _month.value = next
        state[KEY_MONTH] = next.toString()
    }

    fun prevMonth() = move(-1)
    fun nextMonth() = move(1)

    companion object {
        fun factory(graph: AppGraph): ViewModelProvider.Factory = viewModelFactory {
            initializer { PayViewModel(graph.repository, graph.payPrefs, graph.clock, graph.zone, createSavedStateHandle()) }
        }
    }
}
