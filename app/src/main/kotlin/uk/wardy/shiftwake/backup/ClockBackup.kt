package uk.wardy.shiftwake.backup

import uk.wardy.shiftwake.alarm.CachedAlarm
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** A backup alarm ShiftWake asked the Clock app to hold: its label, local time and the instant it should ring. */
data class BackupRecord(val label: String, val hour: Int, val minute: Int, val instant: Instant)

/** One thing to ask of the Clock app. */
sealed interface BackupOp {
    data class Set(val label: String, val hour: Int, val minute: Int, val instant: Instant) : BackupOp
    data class Dismiss(val label: String) : BackupOp
}

/** Pure decision logic for the Clock-app backup alarm; no Android types. */
object ClockBackup {
    const val LABEL_PREFIX = "ShiftWake: "
    val DELAY: Duration = Duration.ofMinutes(2)

    /** A Clock one-off alarm set by hour/minute rings at the next occurrence, so the target must be under 24 h away. */
    val HORIZON: Duration = Duration.ofHours(24)

    /** How long before the trigger the backup check alarm re-evaluates (the target is then 23 h 2 min away). */
    val CHECK_LEAD: Duration = Duration.ofHours(23)

    /** The backup that should exist now, or null if none (disabled, snooze, catch-up, no alarm, or too far away). */
    fun desired(
        registered: CachedAlarm?, now: Instant, zone: ZoneId, enabled: Boolean, fullScreenAllowed: Boolean = true,
    ): BackupRecord? {
        // Without full-screen intents a ring can show as a heads-up only, so ShiftWake could not dismiss the backup.
        if (!enabled || !fullScreenAllowed || registered == null) return null
        val regular = registered.snoozeCount == 0 &&
            registered.triggerAt == registered.originalTriggerAt &&
            registered.triggerAt.isAfter(now)
        if (!regular) return null
        val target = registered.triggerAt.plus(DELAY)
        if (!Duration.between(now, target).minus(HORIZON).isNegative) return null
        val local = target.atZone(zone)
        // The Clock app rings at the next wall-clock h:m, which on a DST-change night is not 24 h of elapsed time.
        val nowLocal = now.atZone(zone).toLocalDateTime()
        var next = nowLocal.toLocalDate().atTime(local.hour, local.minute)
        if (!next.isAfter(nowLocal)) next = next.plusDays(1)
        if (next != local.toLocalDateTime()) return null
        return BackupRecord(LABEL_PREFIX + registered.label, local.hour, local.minute, target)
    }

    /** Operations to bring the Clock app in line with the registered alarm; [record] is what is currently set. */
    fun plan(
        registered: CachedAlarm?, now: Instant, zone: ZoneId, record: BackupRecord?, enabled: Boolean,
        fullScreenAllowed: Boolean = true,
    ): List<BackupOp> {
        val want = desired(registered, now, zone, enabled, fullScreenAllowed)
        if (want == null) return listOfNotNull(record?.let { BackupOp.Dismiss(it.label) })
        if (record != null && record.instant == want.instant && record.label == want.label) return emptyList()
        return listOfNotNull(record?.let { BackupOp.Dismiss(it.label) }) +
            BackupOp.Set(want.label, want.hour, want.minute, want.instant)
    }

    /** When the inexact "backup check" should fire for [registered], or null if the backup is already due or not applicable. */
    fun checkAt(registered: CachedAlarm?, now: Instant, enabled: Boolean): Instant? {
        if (!enabled || registered == null) return null
        val regular = registered.snoozeCount == 0 && registered.triggerAt == registered.originalTriggerAt
        val at = registered.triggerAt.minus(CHECK_LEAD)
        return at.takeIf { regular && it.isAfter(now) }
    }
}
