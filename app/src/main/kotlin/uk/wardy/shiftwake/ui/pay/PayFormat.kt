package uk.wardy.shiftwake.ui.pay

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

const val MAX_RATE_PENCE = 99_999L

/** "7h 45m" (minutes always two digits). */
fun formatMinutes(minutes: Long): String = "${minutes / 60}h ${"%02d".format(minutes % 60)}m"

/** "£1,234.56", UK style. */
fun formatPence(pence: Long): String =
    "£" + DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.UK)).format(BigDecimal(pence).movePointLeft(2))

/** Plain pounds for a text field: "12.5" becomes "12.50". */
fun penceToField(pence: Long): String = BigDecimal(pence).movePointLeft(2).setScale(2).toPlainString()

/**
 * Parses pounds typed as "12", "12.5" or "12.50" into pence. Null for blank or invalid input or one that
 * is outside 0 to 999.99 (or has more than two decimals).
 */
fun parsePoundsToPence(text: String): Long? {
    val value = text.trim().toBigDecimalOrNull() ?: return null
    if (value.scale() > 2 || value.signum() < 0) return null
    val pence = value.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
    return pence.takeIf { it <= MAX_RATE_PENCE }
}

/** Parses an overtime multiplier of 1.0 to 3.0 (up to two decimals), else null. */
fun parseMultiplier(text: String): BigDecimal? {
    val value = text.trim().toBigDecimalOrNull() ?: return null
    return value.takeIf { it.scale() <= 2 && it >= BigDecimal.ONE && it <= BigDecimal(3) }
}
