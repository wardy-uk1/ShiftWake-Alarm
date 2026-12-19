package uk.wardy.shiftwake.core.roster

import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class GridRosterParserTest {
    private fun type(id: Long, name: String, code: String, s: String, e: String, working: Boolean) = ShiftType(
        id = id, name = name, shortCode = code, colorArgb = 0, start = LocalTime.parse(s), end = LocalTime.parse(e),
        alarmOffsetMinutes = 60, ringtoneUri = null, vibrate = true, snoozeMinutes = 9, maxSnoozes = 3,
        isWorking = working,
    )

    private val types = listOf(
        type(1, "Early", "E", "06:00", "14:15", true),
        type(2, "Late", "L", "14:00", "22:15", true),
        type(4, "Off", "O", "00:00", "00:00", false),
    )
    private val today = LocalDate.of(2026, 12, 19)
    private val parser = GridRosterParser(types, today)

    // ---- A synthetic roster laid out like the real screenshot: 14 date columns, 58px rows, centred names. ----

    private val dateLabels = listOf(
        "30 Nov" to "Mon", "01 Dec" to "Tue", "02 Dec" to "Wed", "03 Dec" to "Thu", "04 Dec" to "Fri",
        "05 Dec" to "Sat", "06 Dec" to "Sun", "07 Dec" to "Mon", "08 Dec" to "Tue", "09 Dec" to "Wed",
        "10 Dec" to "Thu", "11 Dec" to "Fri", "12 Dec" to "Sat", "13 Dec" to "Sun",
    )
    private val colX = List(14) { 490f + it * 76f }

    private fun word(text: String, cx: Float, cy: Float): OcrWord {
        val w = text.length * 9f
        return OcrWord(text, cx - w / 2, cy - 10f, cx + w / 2, cy + 10f)
    }

    private val off = listOf("OFF")
    private val early = listOf("06:00", "14:15")
    private val annual = listOf("Annual", "Leave", "(10.71)")
    private val night = listOf("12:00", "00:00", "+1")

    private val userDays = listOf(off, early, early, early, off, off, off, early, early, early, off, off, off, early)
    private val leaveDays = List(14) { if (it in 1..3) annual else off }
    private val plusDays = List(14) { if (it in 7..9) night else off }
    private val otherDays = List(14) { early }

    private class Person(val name: List<String>, val days: List<List<String>>)

    private fun people(userName: String = "Jamie Rivers") = listOf(
        Person(listOf("Sam Example"), otherDays),
        Person(listOf("Jo Tester"), leaveDays),
        Person(userName.split("|"), userDays),
        Person(listOf("Priya Sample"), plusDays),
        Person(listOf("Fake Foxtrot"), otherDays),
        Person(listOf("Lee Demo-Long", "Surname"), List(14) { listOf("12:00", "20:00") }),
    )

    private fun grid(
        people: List<Person> = people(),
        splitDates: Boolean = true,
        header: Boolean = true,
        footer: Boolean = false,
    ): List<OcrWord> {
        val words = mutableListOf<OcrWord>()
        if (header) words += headerWords(splitDates)
        // People.
        for ((r, p) in people.withIndex()) {
            val cy = 378f + r * 58f
            val nameTop = cy - (p.name.size - 1) * 12f
            for ((k, line) in p.name.withIndex()) for ((j, t) in line.split(" ").withIndex()) {
                words += word(t, 40f + j * 70f + t.length * 4f, nameTop + k * 24f)
            }
            for ((i, cell) in p.days.withIndex()) {
                val top = cy - (cell.count { it != "+1" } - 1) * 10.5f
                var line = 0
                for (t in cell) {
                    if (t == "+1") words += word(t, colX[i] + 24f, top + (line - 1) * 21f - 6f)
                    else words += word(t, colX[i], top + (line++) * 21f)
                }
            }
        }
        if (footer) {
            val y = 378f + people.size * 58f + 400f
            for ((j, t) in listOf("Page", "1", "of", "2").withIndex()) words += word(t, 40f + j * 50f, y)
        }
        return words
    }

    private fun headerWords(splitDates: Boolean): List<OcrWord> {
        val words = mutableListOf<OcrWord>()
        // Phone status bar and app title bar.
        words += word("07:35", 130f, 20f)
        for ((i, t) in listOf("Rota_Team", "30", "Nov_13", "Dec").withIndex()) words += word(t, 230f + i * 110f, 78f)
        words += word("PNG", 190f, 116f)
        // Header.
        words += word("Preferred", 100f, 232f); words += word("Name", 170f, 232f)
        words += word("Worker", 300f, 232f); words += word("Remarks", 370f, 232f)
        for ((i, d) in dateLabels.withIndex()) {
            if (splitDates) {
                val (day, month) = d.first.split(" ")
                words += word(day, colX[i] - 22f, 222f)
                words += word(month, colX[i] + 14f, 222f)
            } else {
                words += word(d.first, colX[i], 222f)
            }
            words += word(d.second, colX[i], 246f)
        }
        // Summary rows.
        words += word("Total", 330f, 307f); words += word("Workers", 400f, 307f)
        words += word("Total", 330f, 335f); words += word("Absences", 400f, 335f)
        for (i in 0 until 14) {
            words += word("51", colX[i], 307f)
            words += word("4", colX[i], 335f)
        }
        return words
    }

    private fun found(r: GridResult) = assertIs<GridResult.Found>(r).candidates

    @Test
    fun headerDetectedFromSplitDateWords() {
        val c = found(parser.parse(grid(splitDates = true), "Jamie Rivers"))
        assertEquals(14, c.size)
        assertEquals(LocalDate.of(2026, 11, 30), c.first().date)
        assertEquals(LocalDate.of(2026, 12, 13), c.last().date)
        // The same grid with whole "30 Nov" words reads the same.
        assertEquals(c, found(parser.parse(grid(splitDates = false), "Jamie Rivers")))
    }

    @Test
    fun findsJamieRiversRowOnly() {
        val c = found(parser.parse(grid(), "Jamie Rivers"))
        assertEquals(14, c.size)
        val working = setOf(1, 2, 3, 7, 8, 9, 13)
        for ((i, cand) in c.withIndex()) {
            assertEquals(LocalDate.of(2026, 11, 30).plusDays(i.toLong()), cand.date)
            if (i in working) {
                assertEquals(OverrideKind.SWAP, cand.kind)
                assertEquals(1L, cand.shiftTypeId)
                assertEquals(Confidence.HIGH, cand.confidence)
            } else {
                assertEquals(OverrideKind.OFF, cand.kind)
                assertEquals(null, cand.shiftTypeId)
            }
        }
        assertEquals(7, c.count { it.kind == OverrideKind.OFF })
    }

    @Test
    fun plusOneEndMeansNextDay() {
        val c = found(parser.parse(grid(), "Priya Sample"))
        val shift = c.first { it.kind == OverrideKind.SWAP }
        assertEquals(LocalDate.of(2026, 12, 7), shift.date)
        assertEquals(LocalTime.of(12, 0), shift.start)
        // End 00:00 is not after the start, which the rota resolver reads as the next day.
        assertEquals(LocalTime.MIDNIGHT, shift.end)
        assertEquals(3, c.count { it.kind == OverrideKind.SWAP })
    }

    @Test
    fun plusOneOcrVariantsAreStripped() {
        for (variant in listOf("00:00+1", "00:00*1", "00:00\u207A1", "00:00'1")) {
            val words = grid().map { if (it.text == "00:00") it.copy(text = variant) else it }
            val shift = found(parser.parse(words, "Priya Sample")).first { it.kind == OverrideKind.SWAP }
            assertEquals(LocalTime.MIDNIGHT, shift.end, variant)
        }
    }

    @Test
    fun annualLeaveCellIsLeave() {
        val c = found(parser.parse(grid(), "Jo Tester"))
        assertEquals(listOf(1, 2, 3), c.indices.filter { c[it].kind == OverrideKind.LEAVE })
    }

    @Test
    fun totalsRowsIgnored() {
        val r = assertIs<GridResult.NameNotFound>(parser.parse(grid(), "Nobody Here"))
        assertTrue(r.names.none { it.contains("Total", ignoreCase = true) || it.contains("Preferred") || it.contains("Worker") })
        // The summary numbers (51, 4) never become candidates.
        assertTrue(found(parser.parse(grid(), "Sam Example")).all { it.kind == OverrideKind.SWAP })
    }

    @Test
    fun fuzzyNameMatch() {
        val expected = found(parser.parse(grid(), "Jamie Rivers"))
        // OCR error in the roster's name.
        assertEquals(expected, found(parser.parse(grid(people("Jamie Rivrs")), "Jamie Rivers")))
        // Different forms of the typed name.
        assertEquals(expected, found(parser.parse(grid(), "Rivers, Jamie")))
        assertEquals(expected, found(parser.parse(grid(), "Rivers J")))
        assertEquals(expected, found(parser.parse(grid(), "jamie  RIVERS")))
        // The roster writes surname first.
        assertEquals(expected, found(parser.parse(grid(people("Rivers, Jamie")), "Jamie Rivers")))
    }

    @Test
    fun wrappedNameRowHandled() {
        val c = found(parser.parse(grid(), "Lee Demo-Long Surname"))
        assertEquals(14, c.size)
        assertTrue(c.all { it.kind == OverrideKind.SWAP && it.start == LocalTime.NOON && it.end == LocalTime.of(20, 0) })
        // The row after the wrapped one is not confused with it, nor the one before.
        assertEquals(OverrideKind.OFF, found(parser.parse(grid(), "Priya Sample")).first().kind)
    }

    @Test
    fun nameNotFoundListsNames() {
        val r = assertIs<GridResult.NameNotFound>(parser.parse(grid(), "Nobody Here"))
        assertEquals(
            listOf("Sam Example", "Jo Tester", "Jamie Rivers", "Priya Sample", "Fake Foxtrot", "Lee Demo-Long Surname"),
            r.names,
        )
    }

    @Test
    fun noHeaderFallsBack() {
        val noDates = grid().filter { it.top > 270f || it.text in setOf("Preferred", "Name") }
        assertEquals(GridResult.NoGrid, parser.parse(noDates, "Jamie Rivers"))
        assertEquals(GridResult.NoGrid, parser.parse(emptyList(), "Jamie Rivers"))
    }

    @Test
    fun wordsJoinIntoLinesForTheLineParser() {
        val lines = listOf(word("22/12", 40f, 100f), word("E", 200f, 102f), word("21/12", 40f, 60f)).toLines()
        assertEquals(listOf("21/12", "22/12 E"), lines.map { it.text })
    }

    private fun realOcrWords(): List<OcrWord> =
        javaClass.getResourceAsStream("/rosters/grid_real_ocr.tsv")!!.bufferedReader().readLines().filter { it.isNotBlank() }.map { line ->
            val f = line.split("\t")
            OcrWord(f[0], f[1].toFloat(), f[2].toFloat(), f[3].toFloat(), f[4].toFloat())
        }

    @Test
    fun realOcrFixtureFindsUsersFourteenDays() {
        val c = found(parser.parse(realOcrWords(), "Jamie Rivers"))
        assertEquals(14, c.size)
        val working = setOf(1, 2, 3, 7, 8, 9, 13)
        for ((i, cand) in c.withIndex()) {
            assertEquals(LocalDate.of(2026, 11, 30).plusDays(i.toLong()), cand.date)
            if (i in working) {
                assertEquals(OverrideKind.SWAP, cand.kind, "day $i")
                assertEquals(1L, cand.shiftTypeId)
                assertEquals(Confidence.HIGH, cand.confidence)
            } else {
                assertEquals(OverrideKind.OFF, cand.kind, "day $i")
            }
        }
    }

    private fun shape(c: List<Candidate>) = c.joinToString("") {
        when (it.kind) { OverrideKind.OFF -> "O"; OverrideKind.LEAVE -> "L"; OverrideKind.SWAP -> "W"; else -> "?" }
    }

    @Test
    fun gluedNamesMatch() {
        val words = realOcrWords()
        fun person(name: String): List<Candidate> = found(parser.parse(words, name))
        val a = person("Test Person A")
        assertEquals("WWWOOOOWWWWOOO", shape(a))
        assertEquals(LocalTime.of(8, 0), a.first().start)
        assertEquals(LocalTime.of(20, 0), a.first().end)
        val b = person("TestPersonB")
        assertEquals("OLLLOOOWWWOOOW", shape(b))
        assertEquals(LocalTime.NOON, b.first { it.kind == OverrideKind.SWAP }.start)
        assertEquals(LocalTime.MIDNIGHT, b.first { it.kind == OverrideKind.SWAP }.end)
        val c = person("Test Person C")
        assertEquals("WOOOWWWOOOWWWO", shape(c))
        assertEquals(LocalTime.of(4, 0), c.first().start)
        assertEquals(LocalTime.of(16, 0), c.first().end)
        // One slip in the glued name.
        assertEquals(shape(c), shape(person("TestPersonCC")))
        assertIs<GridResult.NameNotFound>(parser.parse(words, "Nobody Here"))
    }

    @Test
    fun matchedNameIsReturnedAsPrinted() {
        assertEquals("Jamie Rivers", assertIs<GridResult.Found>(parser.parse(grid(), "rivers, jamie")).matchedName)
    }

    @Test
    fun footerGapDoesNotMergeRows() {
        val c = found(parser.parse(grid(footer = true), "Jamie Rivers"))
        assertEquals(14, c.size)
        assertEquals("OWWWOOOWWWOOOW", shape(c))
    }

    private val others = listOf(Person(listOf("Sam Example"), otherDays), Person(listOf("Jo Tester"), leaveDays))

    @Test
    fun twoPagePdfFindsUserOnPage1() {
        val pages = listOf(grid(), grid(people = others, header = false))
        assertEquals("OWWWOOOWWWOOOW", shape(found(parser.parsePages(pages, "Jamie Rivers"))))
    }

    @Test
    fun continuationPageWithoutHeaderUsesPreviousColumns() {
        val jamie = Person(listOf("Jamie Rivers"), userDays)
        val pages = listOf(grid(people = others), grid(people = listOf(jamie, others[0]), header = false))
        val c = found(parser.parsePages(pages, "Jamie Rivers"))
        assertEquals("OWWWOOOWWWOOOW", shape(c))
        assertEquals(LocalDate.of(2026, 11, 30), c.first().date)
        // A name that is on neither page is still not found.
        assertIs<GridResult.NameNotFound>(parser.parsePages(pages, "Nobody Here"))
    }

    private fun near(w: OcrWord, x: Float, y: Float) = w.centreY == y && Math.abs(w.centreX - x) < 50f

    @Test
    fun missingHeaderDateSynthesised() {
        val words = grid().filterNot { near(it, colX[3], 222f) }
        val c = found(parser.parse(words, "Jamie Rivers"))
        assertEquals(14, c.size)
        assertEquals(LocalDate.of(2026, 12, 3), c[3].date)
        assertEquals(OverrideKind.SWAP, c[3].kind)
    }

    @Test
    fun inconsistentHeaderIsUnreliable() {
        val words = grid().map { if (it.text == "04" && near(it, colX[4], 222f)) it.copy(text = "09") else it }
        assertIs<GridResult.Unreliable>(parser.parse(words, "Jamie Rivers"))
    }

    @Test
    fun mixedCellGivesNoCandidate() {
        val days = userDays.toMutableList().also { it[4] = listOf("OFF", "06:00", "14:15") }
        val c = found(parser.parse(grid(people = listOf(Person(listOf("Jamie Rivers"), days))), "Jamie Rivers"))
        assertEquals(13, c.size)
        assertTrue(c.none { it.date == LocalDate.of(2026, 12, 4) })
    }

    @Test
    fun shortNamesNeedExact() {
        val grid = grid(people = listOf(Person(listOf("Ju Lo"), otherDays), Person(listOf("Jo Li"), leaveDays)))
        assertEquals("OLLLOOOOOOOOOO", shape(found(parser.parse(grid, "Jo Li"))))
        assertIs<GridResult.NameNotFound>(parser.parse(grid(people = listOf(Person(listOf("Ju Lo"), otherDays))), "Jo Li"))
    }

    @Test
    fun similarNamesPickExact() {
        val both = grid(people = listOf(Person(listOf("Jamie Riverse"), otherDays), Person(listOf("Jamie Rivers"), userDays)))
        val r = assertIs<GridResult.Found>(parser.parse(both, "Jamie Rivers"))
        assertEquals("Jamie Rivers", r.matchedName)
        assertEquals("OWWWOOOWWWOOOW", shape(r.candidates))
    }

    @Test
    fun tieIsAmbiguous() {
        val both = grid(people = listOf(Person(listOf("Jamie Riverse"), otherDays), Person(listOf("Jamie Riverss"), userDays)))
        assertEquals(listOf("Jamie Riverse", "Jamie Riverss"), assertIs<GridResult.Ambiguous>(parser.parse(both, "Jamie Rivers")).names)
    }

    @Test
    fun titleBarWithTwoDatesIsNotTheHeader() {
        val words = grid() + listOf(word("30 Nov", 400f, 78f), word("13 Dec", 600f, 78f))
        assertEquals(found(parser.parse(grid(), "Jamie Rivers")), found(parser.parse(words, "Jamie Rivers")))
    }

    @Test
    fun hasGridNeedsNoName() {
        assertTrue(parser.hasGrid(listOf(grid())))
        assertTrue(!parser.hasGrid(listOf(listOf(word("21/12", 40f, 60f), word("E", 200f, 61f)))))
    }
}
