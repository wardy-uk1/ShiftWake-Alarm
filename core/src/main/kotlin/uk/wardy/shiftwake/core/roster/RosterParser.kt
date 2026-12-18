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

    private class Pending(val date: LocalDate, var raw: String, var outcome: Outcome?)

    private val labels: List<Label> = buildList {
        for (t in types.filter { it.isWorking }) {
            add(Label(word(t.name), OverrideKind.SWAP, t.id))
            add(Label(word(t.shortCode), OverrideKind.SWAP, t.id))
        }
        for (w in listOf("Off", "RD")) add(Label(word(w), OverrideKind.OFF, null))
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
                current = if (date == null) null else Pending(date, line.text.trim(), outcomeOf(found.rest)).also { days.add(it) }
            } else if (current != null && current.outcome == null) {
                val outcome = outcomeOf(line.text)
                if (outcome != null) {
                    current.outcome = outcome
                    current.raw = current.raw + " " + line.text.trim()
                }
            }
        }
        return days.mapNotNull { d -> d.outcome?.let { toCandidate(d.date, it, d.raw) } }
    }

    fun parseRows(rows: List<List<String>>, map: ColumnMap): List<Candidate> = rows.mapNotNull { row ->
        fun cell(i: Int?) = if (i == null) null else row.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() }
        val date = cell(map.date)?.let { findDate(it)?.date } ?: return@mapNotNull null
        val label = cell(map.label)?.let { matchLabel(it) }
        val outcome = if (label != null) {
            labelOutcome(label)
        } else {
            val s = cell(map.start)?.let { parseTime(it) }
            val e = cell(map.end)?.let { parseTime(it) }
            if (s != null && e != null) rangeOutcome(s, e) else null
        }
        outcome?.let { toCandidate(date, it, row.joinToString(", ")) }
    }

    private fun toCandidate(date: LocalDate, o: Outcome, raw: String) =
        Candidate(date, o.kind, o.typeId, o.start, o.end, o.confidence, raw)

    /** Label wins over a time range; no label and no range gives null. */
    private fun outcomeOf(text: String): Outcome? {
        val range = RANGE.find(text)
        val rest = if (range == null) text else text.removeRange(range.range)
        matchLabel(rest)?.let { return labelOutcome(it) }
        if (range == null) return null
        val s = toTime(range.groupValues[1], range.groupValues[2])
        val e = toTime(range.groupValues[3], range.groupValues[4])
        return if (s != null && e != null) rangeOutcome(s, e) else null
    }

    private fun matchLabel(text: String): Label? =
        labels.mapNotNull { l -> l.regex.find(text)?.let { it.range.first to l } }.minByOrNull { it.first }?.second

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

    private fun parseTime(text: String): LocalTime? {
        val m = SINGLE_TIME.matchEntire(text.trim()) ?: return null
        return toTime(m.groupValues[1], m.groupValues[2])
    }

    private fun toTime(h: String, m: String): LocalTime? {
        val hour = h.toInt()
        val minute = m.toInt()
        return if (hour in 0..23 && minute in 0..59) LocalTime.of(hour, minute) else null
    }

    private companion object {
        val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

        fun word(w: String) = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(w) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)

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
