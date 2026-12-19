package uk.wardy.shiftwake.ui.holidays

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.data.RotaRepository
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** Holidays that have not finished yet (soonest first) and ones that have (most recent first). */
data class HolidayGroups(val upcoming: List<Holiday>, val past: List<Holiday>)

/** A holiday is upcoming until the day after its last day; one running today is upcoming. */
fun splitHolidays(all: List<Holiday>, today: LocalDate): HolidayGroups {
    val (past, upcoming) = all.partition { it.end.isBefore(today) }
    return HolidayGroups(
        upcoming = upcoming.sortedWith(compareBy({ it.start }, { it.id })),
        past = past.sortedWith(compareByDescending<Holiday> { it.end }.thenByDescending { it.id }),
    )
}

class HolidaysViewModel(
    private val repo: RotaRepository,
    private val clock: Clock,
    private val zone: ZoneId,
) : ViewModel() {
    val today: LocalDate get() = LocalDate.now(clock.withZone(zone))

    val holidays: StateFlow<List<Holiday>> = repo.observeHolidays()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun save(h: Holiday) {
        viewModelScope.launch { repo.upsertHoliday(h) }
    }

    /** Re-saving a deleted holiday keeps its id, so Undo restores it exactly. */
    fun delete(h: Holiday) {
        viewModelScope.launch { repo.deleteHoliday(h.id) }
    }

    companion object {
        fun factory(graph: AppGraph): ViewModelProvider.Factory = viewModelFactory {
            initializer { HolidaysViewModel(graph.repository, graph.clock, graph.zone) }
        }
    }
}
