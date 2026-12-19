package uk.wardy.shiftwake.ui.pay

import java.math.BigDecimal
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

private val POUNDS = Regex("""^£?\s*(\d{1,3}(?:\.\d{1,2})?)$""")
private val MULTIPLIER = Regex("""^\d(?:\.\d{1,2})?$""")

/**
 * Parses pounds typed as "12", "12.5", "12.50" or "£12.50" into pence. Null for anything else: blank, signs,
 * exponents, more than 3 whole digits or 2 decimals. Zero is returned as 0 (callers treat it as not set).
 */
fun parsePoundsToPence(text: String): Long? {
    val digits = POUNDS.matchEntire(text.trim())?.groupValues?.get(1) ?: return null
    return BigDecimal(digits).movePointRight(2).longValueExact()
}

/** Parses an overtime multiplier of 1.0 to 3.0 (up to two decimals), else null. */
fun parseMultiplier(text: String): BigDecimal? {
    val t = text.trim()
    if (!MULTIPLIER.matches(t)) return null
    return BigDecimal(t).takeIf { it >= BigDecimal.ONE && it <= BigDecimal(3) }
}
