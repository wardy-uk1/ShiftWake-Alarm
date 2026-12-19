package uk.wardy.shiftwake.core.roster

import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

sealed interface GridResult {
    /** Your row's days, one candidate per readable cell; [matchedName] is the row's name as printed. */
    data class Found(val candidates: List<Candidate>, val matchedName: String = "") : GridResult

    /** No row of dates found: this isn't a grid roster. */
    data object NoGrid : GridResult

    /** A grid was found but no row matches the name; [names] are the names read from it. */
    data class NameNotFound(val names: List<String>) : GridResult

    /** Several rows match the name equally well; the user must pick one of [names]. */
    data class Ambiguous(val names: List<String>) : GridResult

    /** The header's dates are not consecutive and evenly spaced, so columns can't be trusted. */
    data class Unreliable(val reason: String) : GridResult
}

/**
 * Reads a roster grid (a header row of dates, one row per person, one cell per date) from positioned words and
 * returns only the row of the user's name.
 */
class GridRosterParser(private val types: List<ShiftType>, private val today: LocalDate) {

    private class DateToken(val date: LocalDate, val cx: Float, val cy: Float, val top: Float, val bottom: Float)

    private class Column(val date: LocalDate, val cx: Float)

    private class Header(val columns: List<Column>, val lineH: Float, val bottom: Float) {
        val bands: List<Pair<Float, Float>> = columns.indices.map { i ->
            val xs = columns.map { it.cx }
            val lo = if (i == 0) xs[0] - (xs[1] - xs[0]) / 2 else (xs[i - 1] + xs[i]) / 2
            val hi = if (i == xs.lastIndex) xs[i] + (xs[i] - xs[i - 1]) / 2 else (xs[i] + xs[i + 1]) / 2
            lo to hi
        }
    }

    /** [header] is null when there are no usable dates; [problem] says why the dates can't be trusted. */
    private class HeaderOutcome(val header: Header?, val problem: String?)

    private class Line(val words: List<OcrWord>) {
        val cy = words.map { it.centreY }.average().toFloat()
        val text = words.sortedBy { it.left }.joinToString(" ") { it.text.trim() }
    }

    private class NameRow(val text: String, val cy: Float)

    /** True when some page has a row of dates (even one that can't be read reliably). No name is needed. */
    fun hasGrid(pages: List<List<OcrWord>>): Boolean = pages.any { findHeader(it.flatMap(::splitBox)) != null }

    fun parse(words: List<OcrWord>, name: String): GridResult = parsePages(listOf(words), name)

    /**
     * Reads every page for [name]. A page without a header of dates (a continuation of the same grid) reuses the
     * previous page's columns. Candidates from all pages are merged.
     */
    fun parsePages(pages: List<List<OcrWord>>, name: String): GridResult {
        var header: Header? = null
        val candidates = mutableListOf<Candidate>()
        var matched: String? = null
        val names = mutableListOf<String>()
        for (page in pages) {
            val words = page.flatMap(::splitBox)
            val outcome = findHeader(words)
            if (outcome != null) {
                outcome.problem?.let { return GridResult.Unreliable(it) }
                header = outcome.header
            }
            val h = header ?: continue
            val pageHeader = if (outcome != null) h else Header(h.columns, h.lineH, Float.NEGATIVE_INFINITY)
            when (val r = readRows(words, pageHeader, name)) {
                is GridResult.Found -> {
                    candidates.addAll(r.candidates)
                    if (matched == null) matched = r.matchedName
                }
                is GridResult.Ambiguous -> return r
                is GridResult.NameNotFound -> names.addAll(r.names)
                else -> Unit
            }
        }
        if (header == null) return GridResult.NoGrid
        return if (matched != null) GridResult.Found(candidates.distinct(), matched) else GridResult.NameNotFound(names)
    }

    private fun readRows(words: List<OcrWord>, header: Header, name: String): GridResult {
        val rows = nameRows(words.filter { it.right <= header.bands.first().first && it.centreY > header.bottom }, header.lineH)
        if (rows.isEmpty()) return GridResult.NameNotFound(emptyList())
        val pitch = medianGap(rows.map { it.cy }, header.lineH)
        val scores = rows.map { score(tokens(it.text), tokens(name)) }
        val best = scores.filterNotNull().minOrNull() ?: return GridResult.NameNotFound(rows.map { it.text })
        val tied = rows.indices.filter { scores[it] == best }
        if (tied.size > 1) return GridResult.Ambiguous(tied.map { rows[it].text })
        val index = tied.single()

        val top = if (index == 0) rows[0].cy - pitch / 2 else (rows[index - 1].cy + rows[index].cy) / 2
        val bottom = if (index == rows.lastIndex) rows[index].cy + pitch / 2 else (rows[index].cy + rows[index + 1].cy) / 2
        val lineH = header.lineH
        val candidates = header.columns.indices.mapNotNull { i ->
            val (lo, hi) = header.bands[i]
            val cell = words.filter { it.centreX >= lo && it.centreX < hi && it.centreY >= top && it.centreY < bottom }
                .sortedWith(compareBy({ it.centreY.toInt() / (lineH * 0.6f).toInt().coerceAtLeast(1) }, { it.left }))
                .joinToString(" ") { it.text.trim() }
            parseCell(header.columns[i].date, cell)
        }
        return GridResult.Found(candidates, rows[index].text)
    }

    /** An OCR box holding several words becomes one word each, with the box's width shared out by letters. */
    private fun splitBox(w: OcrWord): List<OcrWord> {
        val parts = w.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size <= 1) return listOf(w)
        val total = parts.sumOf { it.length } + parts.size - 1
        val unit = (w.right - w.left) / total
        var at = 0
        return parts.map { p ->
            val word = OcrWord(p, w.left + at * unit, w.top, w.left + (at + p.length) * unit, w.bottom)
            at += p.length + 1
            word
        }
    }

    // ---- header ----

    /** The row of at least three dates that line up, checked and completed; null when there isn't one. */
    private fun findHeader(words: List<OcrWord>): HeaderOutcome? {
        val tokens = dateTokens(words)
        if (tokens.size < 3) return null
        val h = tokens.map { it.bottom - it.top }.sorted().let { it[it.size / 2] }
        val best = tokens.map { t -> tokens.filter { abs(it.cy - t.cy) <= h / 2 } }.maxByOrNull { it.size } ?: return null
        if (best.size < 3) return null
        return validate(best.sortedBy { it.cx }, h)
    }

    /** Dates must be consecutive days at even spacing; one missing day is filled in, anything else is unreliable. */
    private fun validate(tokens: List<DateToken>, lineH: Float): HeaderOutcome {
        val spacing = tokens.zipWithNext { a, b -> b.cx - a.cx }.sorted().let { it[it.size / 2] }
        val columns = mutableListOf(Column(tokens[0].date, tokens[0].cx))
        for ((a, b) in tokens.zipWithNext()) {
            val gap = b.cx - a.cx
            val days = ChronoUnit.DAYS.between(a.date, b.date)
            when {
                days == 1L && abs(gap - spacing) <= 0.35f * spacing -> Unit
                days == 2L && abs(gap - 2 * spacing) <= 0.35f * spacing ->
                    columns.add(Column(a.date.plusDays(1), (a.cx + b.cx) / 2))
                else -> return HeaderOutcome(null, "dates are not consecutive and evenly spaced")
            }
            columns.add(Column(b.date, b.cx))
        }
        return HeaderOutcome(Header(columns, lineH.coerceAtLeast(1f), tokens.maxOf { it.bottom }), null)
    }

    private fun dateTokens(words: List<OcrWord>): List<DateToken> {
        val out = mutableListOf<DateToken>()
        val used = mutableSetOf<OcrWord>()
        for (w in words) {
            if (w in used) continue
            val text = w.text.trim()
            var date = NUMERIC.matchEntire(text)?.let { nearestYearDate(today, it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
            var box = w
            if (date == null) NAMED.matchEntire(text)?.let { m -> date = namedDate(m.groupValues[1], m.groupValues[2]) }
            if (date == null && DAY.matches(text)) {
                // "30" and "Nov" as two words on the same line.
                val next = words.filter { it !== w && abs(it.centreY - w.centreY) <= w.height / 2 && it.left >= w.right - 1 && it.left - w.right <= 2 * w.height }
                    .minByOrNull { it.left }
                val month = next?.text?.trim()?.removeSuffix(".")
                if (next != null && month != null && MONTH.matches(month)) {
                    date = namedDate(text, month)
                    if (date != null) {
                        used.add(next)
                        box = OcrWord(text + " " + month, w.left, minOf(w.top, next.top), next.right, maxOf(w.bottom, next.bottom))
                    }
                }
            }
            date?.let { out.add(DateToken(it, box.centreX, box.centreY, box.top, box.bottom)) }
        }
        return out
    }

    private fun namedDate(day: String, month: String): LocalDate? {
        val m = MONTHS.indexOf(month.lowercase().take(3)) + 1
        return if (m == 0) null else nearestYearDate(today, day.toInt(), m)
    }

    // ---- names ----

    private fun nameRows(nameWords: List<OcrWord>, lineH: Float): List<NameRow> {
        val lines = mutableListOf<MutableList<OcrWord>>()
        for (w in nameWords.sortedBy { it.centreY }) {
            val last = lines.lastOrNull()
            if (last != null && w.centreY - last.map { it.centreY }.average() <= lineH / 2) last.add(w) else lines.add(mutableListOf(w))
        }
        val all = lines.map { Line(it) }.filter { l ->
            IGNORED.none { l.text.contains(it, ignoreCase = true) } && l.text.trim().lowercase() !in IGNORED_LINES
        }
        if (all.isEmpty()) return emptyList()
        // Lines closer than 0.6 of a row are one wrapped name.
        val pitch = medianGap(all.map { it.cy }, lineH)
        val groups = mutableListOf<MutableList<Line>>()
        for (l in all) {
            val last = groups.lastOrNull()
            if (last != null && l.cy - last.last().cy < 0.6f * pitch) last.add(l) else groups.add(mutableListOf(l))
        }
        return groups.map { g -> NameRow(g.joinToString(" ") { it.text }, g.map { it.cy }.average().toFloat()) }
    }

    /** The usual gap between rows: the median of the positive gaps, so one odd gap (a footer) can't skew it. */
    private fun medianGap(centres: List<Float>, lineH: Float): Float {
        val gaps = centres.zipWithNext { a, b -> b - a }.filter { it > 0f }.sorted()
        return if (gaps.isEmpty()) lineH * 2 else gaps[gaps.size / 2]
    }

    private fun tokens(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** Lower is better; null when the names don't match. Tries the name as written and surname first. */
    private fun score(row: List<String>, query: List<String>): Int? {
        if (row.isEmpty() || query.isEmpty()) return null
        if (row.size == query.size) {
            return listOfNotNull(tokenScore(row, query), tokenScore(row, query.reversed())).minOrNull()
        }
        // OCR often drops the spaces: compare the names with spaces removed.
        val a = row.joinToString("")
        return listOf(query, query.reversed()).map { levenshtein(a, it.joinToString("")) }
            .filter { it <= maxOf(1, a.length / 8) }.minOrNull()
    }

    /** Tokens of up to 3 letters must match exactly, 4-5 letters allow one slip, 6 or more allow two. */
    private fun tolerance(a: String, b: String) = when (maxOf(a.length, b.length)) {
        in 0..3 -> 0
        in 4..5 -> 1
        else -> 2
    }

    private fun tokenScore(row: List<String>, query: List<String>): Int? {
        var total = 0
        var full = 0
        for (i in row.indices) {
            val a = row[i]
            val b = query[i]
            if (a.length == 1 || b.length == 1) {
                if (a[0] != b[0]) return null
                total += 1
                continue
            }
            val d = levenshtein(a, b)
            if (d > tolerance(a, b)) return null
            total += d
            full++
        }
        return if (full == 0) null else total
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    // ---- cells ----

    private fun parseCell(date: LocalDate, text: String): Candidate? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val times = TIME.findAll(t).mapNotNull { clockTime(it.groupValues[1].toInt(), it.groupValues[2].toInt(), endOfDay = true) }.toList()
        val kind = when {
            LEAVE.containsMatchIn(t) -> OverrideKind.LEAVE
            SICK.containsMatchIn(t) -> OverrideKind.SICK
            OFF.containsMatchIn(t) -> OverrideKind.OFF
            else -> null
        }
        // A cell that says both "off" and a time range is a misread, never a day off.
        if (kind != null) return if (times.size >= 2) null else Candidate(date, kind, null, null, null, Confidence.HIGH, t)
        if (times.size < 2) return null
        val o = matchRange(types, times[0], times[1])
        return Candidate(date, o.kind, o.typeId, o.start, o.end, o.confidence, t)
    }

    private companion object {
        val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        val IGNORED = listOf("total", "preferred", "worker")
        val IGNORED_LINES = setOf("name", "remarks")
        val NUMERIC = Regex("(\\d{1,2})\\s*/\\s*(\\d{1,2})")
        val NAMED = Regex("(\\d{1,2})\\s*([A-Za-z]{3,9})\\.?")
        val DAY = Regex("\\d{1,2}")
        val MONTH = Regex("(?i)(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*")
        val TIME = Regex("(\\d{1,2}):(\\d{2})")
        val LEAVE = anyWord(LEAVE_WORDS + "Annual")
        val SICK = anyWord(listOf(SICK_WORD))
        val OFF = anyWord(OFF_WORDS + "Rest")

        fun anyWord(words: List<String>) = Regex(words.joinToString("|") { wordPattern(it).pattern }, RegexOption.IGNORE_CASE)
    }
}
