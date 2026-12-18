package uk.wardy.shiftwake.core.roster

import uk.wardy.shiftwake.core.model.OverrideKind
import java.time.LocalDate
import java.time.LocalTime

/** One line of text from a PDF or OCR source, in reading order. */
data class TextLine(val text: String, val top: Float = 0f)

enum class Confidence { HIGH, LOW }

/** A possible override found in a roster. [shiftTypeId] is null for OFF/LEAVE/SICK and for custom times. */
data class Candidate(
    val date: LocalDate,
    val kind: OverrideKind,
    val shiftTypeId: Long?,
    val start: LocalTime?,
    val end: LocalTime?,
    val confidence: Confidence,
    val raw: String,
)

/** Zero-based column indexes of a spreadsheet roster; null when the column is absent. */
data class ColumnMap(val date: Int, val start: Int?, val end: Int?, val label: Int?)
