package uk.wardy.shiftwake.core.roster

import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Parses UK day-first roster text and rows into override [Candidate]s. Unparseable input is skipped. */
class RosterParser(private val types: List<ShiftType>, private val today: LocalDate) {

    private class Label(val regex: Regex, val kind: OverrideKind, val typeId: Long?)

    private class Outcome(val kind: OverrideKind, val typeId: Long?, val start: LocalTime?, val end: LocalTime?, val confidence: Confidence)

    private class Pending(val date: LocalDate, var raw: String, var outcome: Outcome?, val nextLineOnly: Boolean)

    private val labels: List<Label> = buildList {
        for (t in types.filter { it.isWorking }) {
            add(Label(word(t.name), OverrideKind.SWAP, t.id))
            add(Label(word(t.shortCode, ignoreCase = false), OverrideKind.SWAP, t.id))
        }
        for (w in listOf("Off", "RD", "Rest Day")) add(Label(word(w), OverrideKind.OFF, null))
        for (w in listOf("AL", "Leave")) add(Label(word(w), OverrideKind.LEAVE, null))
        add(Label(word("Sick"), OverrideKind.SICK, null))
    }

    fun parseLines(lines: List<TextLine>): List<Candidate> {
        val days = mutableListOf<Pending>()
        var current: Pending? = null
        for (line in lines) {
            val found = findDate(line.text)
            if (found != null) {
                val date = found.date
                val outcome = if (date == null) null else outcomeOf(found.rest)
                // A date followed by other words and no label or range may be noise (page numbers, print
                // dates), so only the immediately next line can complete it.
                current = if (date == null) null
                else Pending(date, line.text.trim(), outcome, outcome == null && hasWords(found.rest))
                    .also { days.add(it) }
            } else if (current != null && current.outcome == null) {
                val outcome = outcomeOf(line.text, strict = true)
                if (outcome != null) {
                    current.outcome = outcome
                    current.raw = current.raw + " " + line.text.trim()
                }
                if (current.nextLineOnly) current = null
            }
        }
        return days.mapNotNull { d -> d.outcome?.let { toCandidate(d.date, it, d.raw) } }
    }

    fun parseRows(rows: List<List<String>>, map: ColumnMap): List<Candidate> = rows.mapNotNull { row ->
        fun cell(i: Int?) = if (i == null) null else row.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() }
        val date = cell(map.date)?.let { findDate(it)?.date } ?: return@mapNotNull null
        val label = cell(map.label)?.let { matchLabel(it)?.second }
        val outcome = if (label != null) {
            labelOutcome(label)
        } else {
            val s = cell(map.start)?.let { parseTime(it) }
            val e = cell(map.end)?.let { parseTime(it, endOfDay = true) }
            if (s != null && e != null) rangeOutcome(s, e) else null
        }
        outcome?.let { toCandidate(date, it, row.joinToString(", ")) }
    }

    private fun toCandidate(date: LocalDate, o: Outcome, raw: String) =
        Candidate(date, o.kind, o.typeId, o.start, o.end, o.confidence, raw)

    private fun hasWords(text: String) = text.replace(WEEKDAY, "").any { it.isLetter() }

    /**
     * Label wins over a time range; no label and no range gives null. When [strict], the line must be
     * essentially just the label or range (no other letters), as for a continuation line.
     */
    private fun outcomeOf(text: String, strict: Boolean = false): Outcome? {
        val range = RANGE.find(text)
        val rest = if (range == null) text else text.removeRange(range.range)
        val label = matchLabel(rest)
        if (strict) {
            val left = if (label == null) rest else rest.removeRange(label.first)
            if (left.any { it.isLetter() }) return null
        }
        label?.let { return labelOutcome(it.second) }
        if (range == null) return null
        val s = toTime(range.groupValues[1], range.groupValues[2])
        val e = toTime(range.groupValues[3], range.groupValues[4], endOfDay = true)
        return if (s != null && e != null) rangeOutcome(s, e) else null
    }

    private fun matchLabel(text: String): Pair<IntRange, Label>? =
        labels.mapNotNull { l -> l.regex.find(text)?.let { it.range to l } }.minByOrNull { it.first.first }

    private fun labelOutcome(l: Label) = Outcome(l.kind, l.typeId, null, null, Confidence.HIGH)

    private fun rangeOutcome(start: LocalTime, end: LocalTime): Outcome {
        val best = types.filter { it.isWorking }
            .map { it to minuteDistance(it.start, start) }
            .filter { it.second <= 30 }
            .minByOrNull { it.second }
        return if (best != null) Outcome(OverrideKind.SWAP, best.first.id, null, null, Confidence.HIGH)
        else Outcome(OverrideKind.SWAP, null, start, end, Confidence.LOW)
    }

    private fun minuteDistance(a: LocalTime, b: LocalTime): Int {
        val d = abs(a.toSecondOfDay() - b.toSecondOfDay()) / 60
        return minOf(d, 1440 - d)
    }

    private class DateFound(val date: LocalDate?, val rest: String)

    /** First date in [text] (null date when it is invalid), plus the text with that date removed. */
    private fun findDate(text: String): DateFound? {
        val num = NUMERIC_DATE.find(text)
        val named = NAMED_DATE.find(text)
        val m = listOfNotNull(num, named).minByOrNull { it.range.first } ?: return null
        val rest = text.removeRange(m.range)
        val date = if (m === num) {
            makeDate(m.groupValues[1], m.groupValues[2], m.groupValues[3])
        } else {
            val month = MONTHS.indexOf(m.groupValues[2].lowercase().take(3)) + 1
            makeDate(m.groupValues[1], month.toString(), m.groupValues[3])
        }
        return DateFound(date, rest)
    }

    private fun makeDate(dayS: String, monthS: String, yearS: String): LocalDate? {
        val day = dayS.toIntOrNull() ?: return null
        val month = monthS.toIntOrNull() ?: return null
        if (yearS.isNotEmpty()) {
            val y = yearS.toInt().let { if (yearS.length == 2) 2000 + it else it }
            return runCatching { LocalDate.of(y, month, day) }.getOrNull()
        }
        return (today.year - 1..today.year + 1)
            .mapNotNull { y -> runCatching { LocalDate.of(y, month, day) }.getOrNull() }
            .minByOrNull { abs(ChronoUnit.DAYS.between(today, it)) }
    }

    private fun parseTime(text: String, endOfDay: Boolean = false): LocalTime? {
        val m = SINGLE_TIME.matchEntire(text.trim()) ?: return null
        return toTime(m.groupValues[1], m.groupValues[2], endOfDay)
    }

    /** With [endOfDay], "24:00" is accepted as the end of the day (00:00 the next day). */
    private fun toTime(h: String, m: String, endOfDay: Boolean = false): LocalTime? {
        val hour = h.toInt()
        val minute = m.toInt()
        if (endOfDay && hour == 24 && minute == 0) return LocalTime.MIDNIGHT
        return if (hour in 0..23 && minute in 0..59) LocalTime.of(hour, minute) else null
    }

    private companion object {
        val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

        /** Whole word, not touching letters, digits or a slash (so "N/A" and "E/L" never match N or E). */
        fun word(w: String, ignoreCase: Boolean = true) = Regex(
            "(?<![\\p{L}\\p{N}/])" + Regex.escape(w) + "(?![\\p{L}\\p{N}/])",
            if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet(),
        )

        val WEEKDAY = Regex("\\b(mon|tue|wed|thu|fri|sat|sun)[a-z]*\\b", RegexOption.IGNORE_CASE)

        val NUMERIC_DATE = Regex("(?<![\\d/])(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}|\\d{2}))?(?![\\d/:])")
        val NAMED_DATE = Regex(
            "(?<!\\d)(\\d{1,2})(?:st|nd|rd|th)?[ \\-]*(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\.?" +
                "(?:[ ,\\-]+(20\\d{2})(?![\\d:]|\\s*[-\\u2013\\u2014]\\s*\\d))?",
            RegexOption.IGNORE_CASE,
        )
        val RANGE = Regex("(?<![\\d:])(\\d{1,2}):?(\\d{2})\\s*[-\\u2013\\u2014]\\s*(\\d{1,2}):?(\\d{2})(?![\\d:])")
        val SINGLE_TIME = Regex("(\\d{1,2}):?(\\d{2})")
    }
}
