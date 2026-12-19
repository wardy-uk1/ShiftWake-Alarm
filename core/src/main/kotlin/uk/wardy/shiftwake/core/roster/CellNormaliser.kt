package uk.wardy.shiftwake.core.roster

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Turns spreadsheet cell text into the plain forms [RosterParser.parseRows] reads: dates as dd/MM/yyyy and
 * times as HH:mm. Anything else (labels, other date styles) is returned trimmed and unchanged.
 */
object CellNormaliser {
    private val ISO_DATE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})(?:[T ].*)?$")
    private val TIME = Regex("^(\\d{1,2}):(\\d{2})(?::\\d{2}(?:\\.\\d+)?)?\\s*([AaPp][Mm])?$")
    private val EXCEL_EPOCH: LocalDate = LocalDate.of(1899, 12, 30)
    private val EXCEL_EPOCH_1904: LocalDate = LocalDate.of(1904, 1, 1)

    fun normalise(raw: String): String {
        val text = raw.trim()
        ISO_DATE.matchEntire(text)?.let { m ->
            return "${m.groupValues[3]}/${m.groupValues[2]}/${m.groupValues[1]}"
        }
        TIME.matchEntire(text)?.let { m ->
            var hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].toInt()
            val meridiem = m.groupValues[3].lowercase()
            if (meridiem.isNotEmpty()) {
                if (hour !in 1..12 || minute > 59) return text
                hour = hour % 12 + if (meridiem == "pm") 12 else 0
            } else if (hour > 24 || minute > 59 || (hour == 24 && minute != 0)) {
                return text
            }
            return "%02d:%02d".format(hour, minute)
        }
        return text
    }

    /** An Excel serial number: 1 or more is a date (any time part is dropped) (dd/MM/yyyy); a value below 1 is a time (HH:mm). */
    fun fromExcelSerial(value: Double, date1904: Boolean = false): String {
        val days = floor(value).toLong()
        if (days >= 1) {
            val date = (if (date1904) EXCEL_EPOCH_1904 else EXCEL_EPOCH).plus(days, ChronoUnit.DAYS)
            return "%02d/%02d/%04d".format(date.dayOfMonth, date.monthValue, date.year)
        }
        val minutes = (value * 1440).roundToLong().coerceIn(0, 1440)
        return if (minutes == 1440L) "24:00" else LocalTime.ofSecondOfDay(minutes * 60).let { "%02d:%02d".format(it.hour, it.minute) }
    }
}
