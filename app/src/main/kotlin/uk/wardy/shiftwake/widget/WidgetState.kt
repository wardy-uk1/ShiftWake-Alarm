package uk.wardy.shiftwake.widget

import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.rota.RotaResolver
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the Home Screen widget shows; [alarmTime] and [startTime] are "HH:mm", or null with no alarm. */
data class WidgetState(
    val nextShiftLine: String,
    val alarmTime: String?,
    val startTime: String?,
    val tomorrowLine: String,
)

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

/**
 * The widget's content. The alarm part comes from what is actually [registered] with the system, never a
 * fresh calculation, so the widget cannot claim an alarm that is not held. [resolver] only supplies
 * tomorrow's line; it is null while the database is locked (before first unlock), leaving that line empty.
 */
fun widgetState(
    registered: CachedAlarm?,
    resolver: RotaResolver?,
    now: ZonedDateTime,
    zone: ZoneId,
    skipHolidays: Boolean = true,
): WidgetState {
    val tomorrowDate = now.withZoneSameInstant(zone).toLocalDate().plusDays(1)
    // Redundant when the next shift is tomorrow: the shift line already says so.
    val tomorrow = if (registered?.shiftDate == tomorrowDate) "" else resolver?.let { tomorrowLine(it, tomorrowDate, skipHolidays) } ?: ""
    if (registered == null) return WidgetState("No alarms set", null, null, tomorrow)
    val line = if (registered.snoozeCount > 0) {
        "Snoozed: ${registered.label}"
    } else {
        "${registered.label} · ${registered.shiftDate.format(DAY)}"
    }
    return WidgetState(
        nextShiftLine = line,
        alarmTime = registered.triggerAt.atZone(zone).format(TIME),
        startTime = registered.shiftStart.format(TIME),
        tomorrowLine = tomorrow,
    )
}

/** Like the calendar: shift names (overtime joined with "+"), else the rest type's short code or the status. */
private fun tomorrowLine(resolver: RotaResolver, date: java.time.LocalDate, skipHolidays: Boolean): String {
    val day = resolver.resolveDay(date)
    val what = when {
        skipHolidays && day.holiday != null -> "Holiday"
        day.shifts.isNotEmpty() -> day.shifts.joinToString(" + ") { it.type.name }
        day.status == OverrideKind.LEAVE -> "AL"
        day.status == OverrideKind.SICK -> "S"
        day.status != null -> "Off"
        day.restType != null -> day.restType!!.shortCode.let { if (it == "O") "Off" else it }
        else -> return ""
    }
    return "Tomorrow: $what"
}
