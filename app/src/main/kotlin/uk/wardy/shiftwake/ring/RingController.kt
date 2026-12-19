package uk.wardy.shiftwake.ring

import kotlinx.coroutines.CancellationException
import uk.wardy.shiftwake.alarm.Snooze
import uk.wardy.shiftwake.alarm.SnoozeStore
import uk.wardy.shiftwake.core.rota.RotaResolver
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

/** What the ringing needs from the shift type; [ringtoneUri] null means the default alarm sound. */
data class RingConfig(
    val label: String,
    val ringtoneUri: String?,
    val vibrate: Boolean,
    val snoozeMinutes: Int,
    val maxSnoozes: Int,
) {
    companion object {
        const val DEFAULT_LABEL = "Shift alarm"

        /** Used whenever the shift type cannot be read (database locked before first unlock). */
        fun fallback(label: String?) = RingConfig(label ?: DEFAULT_LABEL, null, true, 9, 3)
    }
}

/** Reads the ring config for a shift; any failure to read the rota (e.g. locked boot) yields the fallback. */
suspend fun loadRingConfig(
    resolver: suspend () -> RotaResolver,
    shiftDate: LocalDate,
    shiftStart: LocalTime,
    fallbackLabel: String?,
): RingConfig = try {
    val type = resolver().resolveDay(shiftDate).shifts.firstOrNull { it.start == shiftStart }?.type
    if (type == null) RingConfig.fallback(fallbackLabel)
    else RingConfig(type.name, type.ringtoneUri, type.vibrate, type.snoozeMinutes, type.maxSnoozes)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    RingConfig.fallback(fallbackLabel)
}

/**
 * Snooze/dismiss logic, free of Android services so it works (and tests) without the database:
 * [registerSnooze] registers the snooze with AlarmManager and the cache, [reschedule] re-plans.
 */
class RingController(
    private val snoozes: SnoozeStore,
    private val registerSnooze: suspend (Snooze, String) -> Unit,
    private val reschedule: () -> Unit,
    private val clock: Clock,
) {
    /** Clears the pending snooze only if it belongs to the ringing shift, then re-plans. */
    suspend fun dismiss(shiftDate: LocalDate, shiftStart: LocalTime) {
        snoozes.get()?.let { if (it.shiftDate == shiftDate && it.shiftStart == shiftStart) snoozes.clear() }
        reschedule()
    }

    /** Snoozes unless [currentCount] has reached [RingConfig.maxSnoozes]; returns whether it snoozed. */
    suspend fun snooze(
        config: RingConfig,
        currentCount: Int,
        shiftDate: LocalDate,
        shiftStart: LocalTime,
    ): Boolean {
        if (currentCount >= config.maxSnoozes) return false
        val snooze = Snooze(
            clock.instant().plus(Duration.ofMinutes(config.snoozeMinutes.toLong())),
            shiftDate, shiftStart, currentCount + 1,
        )
        snoozes.set(snooze.at, snooze.shiftDate, snooze.shiftStart, snooze.snoozeCount)
        registerSnooze(snooze, config.label)
        reschedule()
        return true
    }
}
