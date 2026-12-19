package uk.wardy.shiftwake.ui.onboarding

import android.content.SharedPreferences
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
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

/**
 * Shared by the first-run flow and the Settings screens that edit shift types and the cycle.
 * The cycle draft (pattern and anchor date) lives in [state], so it survives process death.
 */
class OnboardingViewModel(
    private val repo: RotaRepository,
    private val prefs: SharedPreferences,
    private val clock: Clock,
    private val zone: ZoneId,
    private val sounds: SoundStore,
    private val state: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    val types: StateFlow<List<ShiftType>> = repo.observeShiftTypes()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _pattern = MutableStateFlow(
        state.get<String>(KEY_PATTERN).orEmpty().split(",").filter { it.isNotEmpty() }.map { it.toLong() },
    )
    val pattern: StateFlow<List<Long>> = _pattern.asStateFlow()

    /** The date that is day 1 of the pattern; fixed when the user picks it, so midnight can't shift the cycle. */
    private val _anchor = MutableStateFlow(state.get<String>(KEY_ANCHOR)?.let(LocalDate::parse))
    val anchor: StateFlow<LocalDate?> = _anchor.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _nextAlarm = MutableStateFlow<String?>(null)

    /** Text for the done screen; set once [finish] has saved. */
    val nextAlarm: StateFlow<String?> = _nextAlarm.asStateFlow()

    private val drafts = mutableSetOf<String>()

    val today: LocalDate get() = LocalDate.now(clock.withZone(zone))

    /** True once setup has finished (or a restored backup says it had). */
    fun isOnboarded(): Boolean = prefs.getBoolean(PREF_ONBOARDED, false)

    /** Replaces the draft with the saved cycle (or an empty one); Settings does this each time it opens the cycle. */
    fun loadSaved(): Job = viewModelScope.launch {
        val saved = repo.currentCycle()?.takeIf { it.pattern.isNotEmpty() }
        setDraft(saved?.pattern.orEmpty(), saved?.anchorDate)
        _error.value = null
    }

    private fun setDraft(pattern: List<Long>, anchor: LocalDate?) {
        _pattern.value = pattern
        _anchor.value = anchor
        state[KEY_PATTERN] = pattern.joinToString(",")
        state[KEY_ANCHOR] = anchor?.toString()
    }

    /** [dayOfCycle] is 1-based, so day 1 means today is the anchor. */
    fun anchorFor(today: LocalDate, dayOfCycle: Int): LocalDate = today.minusDays((dayOfCycle - 1).toLong())

    /** 1-based "today is day N", always within the pattern, recomputed from the stored anchor. */
    fun dayOfCycle(pattern: List<Long>, anchor: LocalDate?): Int {
        if (pattern.isEmpty() || anchor == null) return 1
        val days = ChronoUnit.DAYS.between(anchor, today)
        return Math.floorMod(days, pattern.size.toLong()).toInt() + 1
    }

    fun append(typeId: Long) {
        if (_pattern.value.size >= MAX_PATTERN_DAYS) return
        _error.value = null
        setDraft(_pattern.value + typeId, _anchor.value ?: today)
    }

    fun removeAt(index: Int) {
        if (index !in _pattern.value.indices) return
        val rest = _pattern.value.filterIndexed { i, _ -> i != index }
        setDraft(rest, if (rest.isEmpty()) null else _anchor.value)
    }

    fun setDayOfCycle(day: Int) {
        val size = _pattern.value.size
        if (size == 0) return
        setDraft(_pattern.value, anchorFor(today, day.coerceIn(1, size)))
    }

    /** The next [PREVIEW_DAYS] days from today under the draft cycle. */
    fun preview(types: List<ShiftType>, pattern: List<Long>, anchor: LocalDate?): List<ResolvedDay> {
        val cycle = if (pattern.isEmpty()) null else Cycle(anchor ?: today, pattern)
        val resolver = RotaResolver(types.associateBy { it.id }, cycle, emptyMap(), emptySet())
        return (0 until PREVIEW_DAYS).map { resolver.resolveDay(today.plusDays(it.toLong())) }
    }

    /**
     * Saves the draft cycle and sets `onboarded`. On failure (empty pattern or a storage error) nothing is
     * marked done, [error] says why and the result is a failure; callers advance only on success.
     */
    suspend fun finish(): Result<Unit> {
        val pattern = _pattern.value
        if (pattern.isEmpty()) return fail("Add at least one day to your cycle.", null)
        return try {
            repo.setCycle(Cycle(_anchor.value ?: today, pattern))
            prefs.edit().putBoolean(PREF_ONBOARDED, true).apply()
            _error.value = null
            refreshNextAlarm()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail("Couldn't save your cycle. Please try again.", e)
        }
    }

    private fun fail(message: String, cause: Exception?): Result<Unit> {
        _error.value = message
        return Result.failure(cause ?: IllegalStateException(message))
    }

    suspend fun refreshNextAlarm() {
        _nextAlarm.value = try {
            describeNextAlarm()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "No upcoming alarm."
        }
    }

    private suspend fun describeNextAlarm(): String {
        val planned = nextAlarm(
            repo.currentResolver(), clock.instant().atZone(zone), zone,
            skipHolidays = prefs.getBoolean(uk.wardy.shiftwake.PREF_SKIP_HOLIDAYS, true),
        )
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
            t.isWorking && t.start == t.end -> "Start and end can't be the same"
            others.any { it.shortCode.equals(code, ignoreCase = true) } -> "Another shift type already uses \"$code\"."
            else -> null
        }
        if (problem != null) return problem
        val old = repo.observeShiftTypes().first().firstOrNull { it.id == t.id }
        repo.upsertShiftType(t.copy(name = name, shortCode = code))
        old?.ringtoneUri?.takeIf { it != t.ringtoneUri }?.let { discardSoundIfUnused(it) }
        discardDraftSounds()
        return null
    }

    /** Returns an error message, or null once deleted. */
    suspend fun deleteShiftType(id: Long): String? {
        val old = repo.observeShiftTypes().first().firstOrNull { it.id == id }
        return try {
            repo.deleteShiftType(id)
            val rest = _pattern.value.filter { it != id }
            setDraft(rest, if (rest.isEmpty()) null else _anchor.value)
            old?.ringtoneUri?.let { discardSoundIfUnused(it) }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalStateException) {
            "That shift type is used by your cycle or a day change, so it can't be deleted."
        } catch (_: Exception) {
            "Couldn't delete that shift type. Please try again."
        }
    }

    /** Copies picked music into protected storage. The failure message is shown to the user as is. */
    suspend fun importSound(source: Uri): Result<String> = withContext(Dispatchers.IO) {
        try {
            val uri = sounds.import(source)
            drafts += uri
            Result.success(uri)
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

    /**
     * Deletes sounds imported in an editor that were not saved on a shift type (except [keep]).
     * Every way out of the editor ends up here.
     */
    suspend fun discardDraftSounds(keep: String? = null) {
        val used = repo.observeShiftTypes().first().mapNotNull { it.ringtoneUri }.toSet()
        drafts.filter { it != keep && it !in used }.forEach { sounds.delete(it) }
        drafts.clear()
        if (keep != null && keep !in used) drafts += keep
    }

    /** Deletes copied files nothing references (leftovers from a killed editor). Drafts in progress are kept. */
    suspend fun sweepSounds() {
        val used = repo.observeShiftTypes().first().mapNotNull { it.ringtoneUri }.toSet()
        sounds.sweepUnused(used + drafts)
    }

    companion object {
        private const val KEY_PATTERN = "pattern"
        private const val KEY_ANCHOR = "anchor"

        fun factory(graph: AppGraph): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                OnboardingViewModel(graph.repository, graph.settings, graph.clock, graph.zone, graph.sounds, createSavedStateHandle())
            }
        }
    }
}
