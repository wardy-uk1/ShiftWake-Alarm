package uk.wardy.shiftwake.core.roster

import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import java.time.LocalDate
import java.time.LocalTime

sealed interface GridResult {
    /** Your row's days, one candidate per readable cell. */
    data class Found(val candidates: List<Candidate>) : GridResult

    /** No row of dates found: this isn't a grid roster. */
    data object NoGrid : GridResult

    /** A grid was found but no row matches the name; [names] are the names read from it. */
    data class NameNotFound(val names: List<String>) : GridResult
}

/**
 * Reads a roster grid (a header row of dates, one row per person, one cell per date) from positioned words and
 * returns only the row of [name].
 */
class GridRosterParser(private val types: List<ShiftType>, private val today: LocalDate) {

    private class DateToken(val date: LocalDate, val cx: Float, val cy: Float, val top: Float, val bottom: Float)

    private class Line(val words: List<OcrWord>) {
        val cy = words.map { it.centreY }.average().toFloat()
        val text = words.sortedBy { it.left }.joinToString(" ") { it.text.trim() }
    }

    private class NameRow(val text: String, val cy: Float)

    fun parse(rawWords: List<OcrWord>, name: String): GridResult {
        val words = rawWords.flatMap { splitBox(it) }
        val header = findHeader(words) ?: return GridResult.NoGrid
        val lineH = header.map { it.bottom - it.top }.sorted().let { it[it.size / 2] }.coerceAtLeast(1f)
        val xs = header.map { it.cx }
        val bands = xs.indices.map { i ->
            val lo = if (i == 0) xs[0] - (xs[1] - xs[0]) / 2 else (xs[i - 1] + xs[i]) / 2
            val hi = if (i == xs.lastIndex) xs[i] + (xs[i] - xs[i - 1]) / 2 else (xs[i] + xs[i + 1]) / 2
            lo to hi
        }
        val headerBottom = header.maxOf { it.bottom }
        val rows = nameRows(words.filter { it.right <= bands.first().first && it.centreY > headerBottom }, lineH)
        if (rows.isEmpty()) return GridResult.NameNotFound(emptyList())
        val pitch = rowPitch(rows, lineH)
        val index = bestMatch(rows.map { it.text }, name) ?: return GridResult.NameNotFound(rows.map { it.text })

        val top = if (index == 0) rows[0].cy - pitch / 2 else (rows[index - 1].cy + rows[index].cy) / 2
        val bottom = if (index == rows.lastIndex) rows[index].cy + pitch / 2 else (rows[index].cy + rows[index + 1].cy) / 2
        val candidates = header.indices.mapNotNull { i ->
            val cell = words.filter { it.centreX >= bands[i].first && it.centreX < bands[i].second && it.centreY >= top && it.centreY < bottom }
                .sortedWith(compareBy({ it.centreY.toInt() / (lineH * 0.6f).toInt().coerceAtLeast(1) }, { it.left }))
                .joinToString(" ") { it.text.trim() }
            parseCell(header[i].date, cell)
        }
        return GridResult.Found(candidates)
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

    /** The row of at least three dates that line up, left to right; null when there isn't one. */
    private fun findHeader(words: List<OcrWord>): List<DateToken>? {
        val tokens = dateTokens(words)
        if (tokens.size < 3) return null
        val h = tokens.map { it.bottom - it.top }.sorted().let { it[it.size / 2] }
        val best = tokens.map { t -> tokens.filter { Math.abs(it.cy - t.cy) <= h / 2 } }.maxByOrNull { it.size } ?: return null
        if (best.size < 3) return null
        return best.sortedBy { it.cx }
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
                val next = words.filter { it !== w && Math.abs(it.centreY - w.centreY) <= w.height / 2 && it.left >= w.right - 1 && it.left - w.right <= 2 * w.height }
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
        val all = lines.map { Line(it) }.filter { l -> IGNORED.none { l.text.contains(it, ignoreCase = true) } }
        if (all.isEmpty()) return emptyList()
        // Lines closer than 0.6 of a row are one wrapped name.
        val typical = typicalPitch(all.map { it.cy }, lineH)
        val groups = mutableListOf<MutableList<Line>>()
        for (l in all) {
            val last = groups.lastOrNull()
            if (last != null && l.cy - last.last().cy < 0.6f * typical) last.add(l) else groups.add(mutableListOf(l))
        }
        return groups.map { g -> NameRow(g.joinToString(" ") { it.text }, g.map { it.cy }.average().toFloat()) }
    }

    /** The usual gap between rows: the median of the larger gaps (wrapped lines make small ones). */
    private fun typicalPitch(centres: List<Float>, lineH: Float): Float {
        val gaps = centres.zipWithNext { a, b -> b - a }
        if (gaps.isEmpty()) return lineH * 2
        val big = gaps.filter { it >= 0.6f * gaps.max() }.sorted()
        return big[big.size / 2]
    }

    private fun rowPitch(rows: List<NameRow>, lineH: Float) = typicalPitch(rows.map { it.cy }, lineH)

    private fun bestMatch(rowNames: List<String>, name: String): Int? {
        val query = tokens(name)
        if (query.isEmpty()) return null
        var best: Int? = null
        var bestScore = Int.MAX_VALUE
        for ((i, row) in rowNames.withIndex()) {
            val score = score(tokens(row), query) ?: continue
            if (score < bestScore) { best = i; bestScore = score }
        }
        return best
    }

    private fun tokens(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** Lower is better; null when the names don't match. Tries the name as written and surname first. */
    private fun score(row: List<String>, query: List<String>): Int? {
        val tokenWise = if (row.size == query.size) listOfNotNull(tokenScore(row, query), tokenScore(row, query.reversed())) else emptyList()
        // OCR often drops the spaces and confuses letters: compare the names with spaces removed.
        val a = row.joinToString("")
        val glued = listOf(query, query.reversed()).map { it.joinToString("") }.map { levenshtein(a, it) }
            .filter { it <= maxOf(1, a.length / 6) }
        return (tokenWise + glued).minOrNull()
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
            if (d > (if (maxOf(a.length, b.length) >= 6) 2 else 1)) return null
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
        fun simple(kind: OverrideKind) = Candidate(date, kind, null, null, null, Confidence.HIGH, t)
        val letters = t.lowercase()
        when {
            LEAVE.containsMatchIn(letters) -> return simple(OverrideKind.LEAVE)
            SICK.containsMatchIn(letters) -> return simple(OverrideKind.SICK)
            OFF.containsMatchIn(letters) -> return simple(OverrideKind.OFF)
        }
        val times = TIME.findAll(t).mapNotNull { toTime(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.toList()
        if (times.size < 2) return null
        val o = matchRange(types, times[0], times[1])
        return Candidate(date, o.kind, o.typeId, o.start, o.end, o.confidence, t)
    }

    private fun toTime(hour: Int, minute: Int): LocalTime? = when {
        minute > 59 -> null
        hour == 24 && minute == 0 -> LocalTime.MIDNIGHT
        hour in 0..23 -> LocalTime.of(hour, minute)
        else -> null
    }

    private companion object {
        val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        val IGNORED = listOf("total", "preferred", "worker")
        val NUMERIC = Regex("(\\d{1,2})\\s*/\\s*(\\d{1,2})")
        val NAMED = Regex("(\\d{1,2})\\s*([A-Za-z]{3,9})\\.?")
        val DAY = Regex("\\d{1,2}")
        val MONTH = Regex("(?i)(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*")
        val TIME = Regex("(\\d{1,2}):(\\d{2})")
        val LEAVE = Regex("annual|leave|(?<![a-z])al(?![a-z])")
        val SICK = Regex("sick")
        val OFF = Regex("(?<![a-z])(off|rd|rest)(?![a-z])")
    }
}
