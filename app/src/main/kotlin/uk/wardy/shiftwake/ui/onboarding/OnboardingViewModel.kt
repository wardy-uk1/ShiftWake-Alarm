package uk.wardy.shiftwake.ui.onboarding

import android.content.SharedPreferences
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.core.alarm.nextAlarm
import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.ResolvedDay
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.rota.RotaResolver
import uk.wardy.shiftwake.data.RotaRepository
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

const val PREF_ONBOARDED = "onboarded"
const val MAX_PATTERN_DAYS = 56
const val PREVIEW_DAYS = 14

/** Shared by the first-run flow and the Settings screens that edit shift types and the cycle. */
class OnboardingViewModel(
    private val repo: RotaRepository,
    private val prefs: SharedPreferences,
    private val clock: Clock,
    private val zone: ZoneId,
    private val sounds: SoundStore,
) : ViewModel() {
    val types: StateFlow<List<ShiftType>> = repo.observeShiftTypes()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _pattern = MutableStateFlow<List<Long>>(emptyList())
    val pattern: StateFlow<List<Long>> = _pattern.asStateFlow()

    private val _dayOfCycle = MutableStateFlow(1)

    /** 1-based: "Today is day N of my cycle". */
    val dayOfCycle: StateFlow<Int> = _dayOfCycle.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _nextAlarm = MutableStateFlow<String?>(null)

    /** Text for the done screen; set once [finish] has saved. */
    val nextAlarm: StateFlow<String?> = _nextAlarm.asStateFlow()

    val today: LocalDate get() = LocalDate.now(clock.withZone(zone))

    init {
        // Editing later from Settings starts from the saved cycle.
        viewModelScope.launch {
            repo.currentCycle()?.takeIf { it.pattern.isNotEmpty() }?.let { c ->
                _pattern.value = c.pattern
                val days = ChronoUnit.DAYS.between(c.anchorDate, today)
                _dayOfCycle.value = Math.floorMod(days, c.pattern.size.toLong()).toInt() + 1
            }
        }
    }

    /** [dayOfCycle] is 1-based, so day 1 means today is the anchor. */
    fun anchorFor(today: LocalDate, dayOfCycle: Int): LocalDate = today.minusDays((dayOfCycle - 1).toLong())

    fun append(typeId: Long) {
        if (_pattern.value.size < MAX_PATTERN_DAYS) _pattern.value = _pattern.value + typeId
        clampDay()
    }

    fun removeAt(index: Int) {
        if (index in _pattern.value.indices) _pattern.value = _pattern.value.filterIndexed { i, _ -> i != index }
        clampDay()
    }

    fun clearPattern() {
        _pattern.value = emptyList()
        clampDay()
    }

    fun setDayOfCycle(day: Int) {
        _dayOfCycle.value = day.coerceIn(1, _pattern.value.size.coerceAtLeast(1))
    }

    private fun clampDay() = setDayOfCycle(_dayOfCycle.value)

    /** The next [PREVIEW_DAYS] days from today under the draft cycle. */
    fun preview(types: List<ShiftType>, pattern: List<Long>, dayOfCycle: Int): List<ResolvedDay> {
        val cycle = if (pattern.isEmpty()) null else Cycle(anchorFor(today, dayOfCycle), pattern)
        val resolver = RotaResolver(types.associateBy { it.id }, cycle, emptyMap(), emptySet())
        return (0 until PREVIEW_DAYS).map { resolver.resolveDay(today.plusDays(it.toLong())) }
    }

    /** Saves the draft cycle and sets `onboarded`; an empty pattern is rejected with a message in [error]. */
    fun finish(): Job = viewModelScope.launch {
        val pattern = _pattern.value
        if (pattern.isEmpty()) {
            _error.value = "Add at least one day to your cycle."
            return@launch
        }
        _error.value = null
        repo.setCycle(Cycle(anchorFor(today, _dayOfCycle.value), pattern))
        prefs.edit().putBoolean(PREF_ONBOARDED, true).apply()
        _nextAlarm.value = describeNextAlarm()
    }

    private suspend fun describeNextAlarm(): String {
        val planned = nextAlarm(repo.currentResolver(), clock.instant().atZone(zone), zone)
            ?: return "No upcoming alarm."
        val whenText = planned.triggerAt.format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK))
        return "$whenText (${planned.shift.type.name})"
    }

    /** Returns an error message, or null once saved. */
    suspend fun saveShiftType(t: ShiftType): String? {
        val name = t.name.trim()
        val code = t.shortCode.trim()
        val others = repo.observeShiftTypes().first().filter { it.id != t.id }
        val problem = when {
            name.isEmpty() -> "Give the shift type a name."
            code.isEmpty() -> "Give the shift type a short code."
            code.length > 2 -> "The short code can be 1 or 2 characters."
            others.any { it.shortCode.equals(code, ignoreCase = true) } -> "Another shift type already uses \"$code\"."
            else -> null
        }
        if (problem != null) return problem
        val old = repo.observeShiftTypes().first().firstOrNull { it.id == t.id }
        repo.upsertShiftType(t.copy(name = name, shortCode = code))
        old?.ringtoneUri?.takeIf { it != t.ringtoneUri }?.let { discardSoundIfUnused(it) }
        return null
    }

    /** Returns an error message, or null once deleted. */
    suspend fun deleteShiftType(id: Long): String? {
        val old = repo.observeShiftTypes().first().firstOrNull { it.id == id }
        return try {
            repo.deleteShiftType(id)
            _pattern.value = _pattern.value.filter { it != id }
            old?.ringtoneUri?.let { discardSoundIfUnused(it) }
            null
        } catch (_: IllegalStateException) {
            "That shift type is used by your cycle or a day change, so it can't be deleted."
        }
    }

    /** Copies picked music into protected storage. The failure message is shown to the user as is. */
    suspend fun importSound(source: Uri): Result<String> = withContext(Dispatchers.IO) {
        try {
            Result.success(sounds.import(source))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SoundTooBigException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Couldn't read that file.", e))
        }
    }

    fun soundName(uri: String?): String? = sounds.nameOf(uri)

    /** Deletes a copied sound file that no shift type uses (e.g. an import abandoned in the editor). */
    suspend fun discardSoundIfUnused(uri: String) {
        if (repo.observeShiftTypes().first().none { it.ringtoneUri == uri }) sounds.delete(uri)
    }

    companion object {
        fun factory(graph: AppGraph): ViewModelProvider.Factory = viewModelFactory {
            initializer { OnboardingViewModel(graph.repository, graph.settings, graph.clock, graph.zone, graph.sounds) }
        }
    }
}
