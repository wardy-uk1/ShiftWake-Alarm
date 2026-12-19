package uk.wardy.shiftwake.core.roster

import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RosterParserTest {
    private fun type(id: Long, name: String, code: String, s: String, e: String, working: Boolean) = ShiftType(
        id = id, name = name, shortCode = code, colorArgb = 0, start = LocalTime.parse(s), end = LocalTime.parse(e),
        alarmOffsetMinutes = 60, ringtoneUri = null, vibrate = true, snoozeMinutes = 9, maxSnoozes = 3,
        isWorking = working,
    )

    private val types = listOf(
        type(1, "Early", "E", "05:00", "13:00", true),
        type(2, "Late", "L", "13:00", "21:00", true),
        type(3, "Night", "N", "21:00", "05:00", true),
        type(4, "Off", "O", "00:00", "00:00", false),
        type(5, "Leave", "AL", "00:00", "00:00", false),
        type(6, "Sick", "S", "00:00", "00:00", false),
    )
    private val today = LocalDate.of(2026, 12, 18)
    private val parser = RosterParser(types, today)

    private fun parse(vararg lines: String) = parser.parseLines(lines.map { TextLine(it) })

    @Test
    fun dayFirstDates() {
        val c = parse("01/02 E").single()
        assertEquals(LocalDate.of(2027, 2, 1), c.date)
    }

    @Test
    fun explicitYearsAndMonthNames() {
        val c = parse("18/12/2026 E", "19/12/26 L", "Fri 18 Dec 2026 N", "20-Dec Off", "21 December AL")
        assertEquals(
            listOf(18, 19, 18, 20, 21).map { LocalDate.of(2026, 12, it) },
            c.map { it.date },
        )
    }

    @Test
    fun yearRolloverWithoutYear() {
        val c = parse("Wed 30 Dec 0500-1300", "Sat 2 Jan 1300-2100")
        assertEquals(listOf(LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 2)), c.map { it.date })
    }

    @Test
    fun matchesTypeByStartTime() {
        val c = parse("19/12 05:10-13:00").single()
        assertEquals(OverrideKind.SWAP, c.kind)
        assertEquals(1L, c.shiftTypeId)
        assertEquals(Confidence.HIGH, c.confidence)
    }

    @Test
    fun unmatchedRangeIsCustomLow() {
        val c = parse("20/12 09:00-17:00").single()
        assertEquals(OverrideKind.SWAP, c.kind)
        assertNull(c.shiftTypeId)
        assertEquals(LocalTime.of(9, 0), c.start)
        assertEquals(LocalTime.of(17, 0), c.end)
        assertEquals(Confidence.LOW, c.confidence)
    }

    @Test
    fun labelsMapToKinds() {
        val c = parse("21/12 OFF", "22/12 AL", "23/12 Sick", "24/12 E")
        assertEquals(
            listOf(OverrideKind.OFF, OverrideKind.LEAVE, OverrideKind.SICK, OverrideKind.SWAP),
            c.map { it.kind },
        )
        assertEquals(listOf(null, null, null, 1L), c.map { it.shiftTypeId })
        assertTrue(c.all { it.confidence == Confidence.HIGH })
    }

    @Test
    fun restDayAndWordBoundaries() {
        assertEquals(OverrideKind.OFF, parse("21/12 rd").single().kind)
        assertEquals(emptyList(), parse("21/12 Earlier maybe EL"))
    }

    @Test
    fun noiseLinesDoNotBecomeCandidates() {
        assertEquals(emptyList(), parse("Page 1/2", "Early Turn Roster"))
        assertEquals(emptyList(), parse("Roster w/c 14/12/2026", "E = Early, L = Late, N = Night, RD = Rest Day"))
        assertEquals(emptyList(), parse("Printed 18/12/2026 09:41"))
        assertEquals(emptyList(), parse("Printed 18/12/2026 09:41", "Late turn notes"))
        assertEquals(emptyList(), parse("Sat 19 Dec", "E = Early, L = Late"))
    }

    @Test
    fun dateLineWithWordsThenRange() {
        val c = parse("Sat 19 Dec Shift", "05:00-13:00").single()
        assertEquals(1L, c.shiftTypeId)
        assertEquals(Confidence.HIGH, c.confidence)
    }

    @Test
    fun dateLineWithWordsThenLabel() {
        assertEquals(OverrideKind.OFF, parse("Mon 21 Dec Rest Day", "RD").single().kind)
        assertEquals(OverrideKind.OFF, parse("Mon 21 Dec Day", "RD").single().kind)
    }

    @Test
    fun restDayAlias() {
        assertEquals(OverrideKind.OFF, parse("Tue 22 Dec Rest Day").single().kind)
    }

    @Test
    fun pendingDayClosesAfterOneLine() {
        assertEquals(emptyList(), parse("Sat 19 Dec Shift", "Roster notes", "05:00-13:00"))
    }

    @Test
    fun shortCodesAreCaseSensitiveAndIgnoreSlashes() {
        assertEquals(emptyList(), parse("Mon 14/12 N/A"))
        assertEquals(emptyList(), parse("Mon 14/12", "n/a"))
        assertEquals(emptyList(), parse("Mon 14/12", "N/A"))
        assertEquals(emptyList(), parse("Mon 14/12 E/L"))
        assertEquals(emptyList(), parse("Mon 14/12 n"))
        assertEquals(3L, parse("Mon 14/12 N").single().shiftTypeId)
    }

    @Test
    fun nightRangeAcrossMidnight() {
        val c = parse("25/12 2100-0500").single()
        assertEquals(3L, c.shiftTypeId)
        assertEquals(Confidence.HIGH, c.confidence)
    }

    @Test
    fun timesOnFollowingLineBelongToDate() {
        val c = parse("Sat 19 Dec", "05:00-13:00", "Sun 20 Dec", "Off")
        assertEquals(listOf(1L, null), c.map { it.shiftTypeId })
        assertEquals(listOf(OverrideKind.SWAP, OverrideKind.OFF), c.map { it.kind })
    }

    @Test
    fun invalidDatesAreSkipped() {
        assertEquals(emptyList(), parse("31/02 E", "31/02/2026 E"))
        assertEquals(1, parse("31/02 E", "01/03 E").size)
    }

    @Test
    fun csvRowsWithColumnMap() {
        val rows = listOf(
            listOf("Date", "Start", "End", "Shift"),
            listOf("19/12/2026", "05:00", "13:00", ""),
            listOf("20/12/2026", "0900", "1700", ""),
            listOf("21/12/2026", "", "", "Sick"),
            listOf("not a date", "05:00", "13:00", ""),
        )
        val c = parser.parseRows(rows, ColumnMap(date = 0, start = 1, end = 2, label = 3))
        assertEquals(3, c.size)
        assertEquals(1L, c[0].shiftTypeId)
        assertEquals(Confidence.HIGH, c[0].confidence)
        assertNull(c[1].shiftTypeId)
        assertEquals(LocalTime.of(9, 0), c[1].start)
        assertEquals(Confidence.LOW, c[1].confidence)
        assertEquals(OverrideKind.SICK, c[2].kind)
    }

    @Test
    fun garbageLinesIgnored() {
        val c = parse("ACME GROUND SERVICES - AIRPORT", "Rivers, Jamie", "Week 51", "Total hours: 40:00", "")
        assertEquals(emptyList(), c)
    }

    @Test
    fun fixtureGeneric() {
        val text = javaClass.getResource("/rosters/generic_week.txt")!!.readText()
        val c = parser.parseLines(text.lines().map { TextLine(it) })
        assertEquals(7, c.size)
        assertEquals(LocalDate.of(2026, 12, 14), c.first().date)
        assertEquals(LocalDate.of(2026, 12, 20), c.last().date)
    }

    @Test
    fun midnight2400EndAccepted() {
        val line = parse("22/12/2026 13:00-24:00").single()
        assertEquals(LocalDate.of(2026, 12, 22), line.date)
        assertEquals(2L, line.shiftTypeId) // 13:00 start matches Late
        val rows = parser.parseRows(
            listOf(listOf("23/12/2026", "16:00", "24:00")),
            ColumnMap(date = 0, start = 1, end = 2, label = null),
        ).single()
        assertEquals(LocalTime.of(16, 0), rows.start)
        assertEquals(LocalTime.MIDNIGHT, rows.end)
        assertNull(rows.shiftTypeId)
        // A start of 24:00 is still invalid.
        assertTrue(parse("24/12/2026 24:00-08:00").isEmpty())
    }
}
