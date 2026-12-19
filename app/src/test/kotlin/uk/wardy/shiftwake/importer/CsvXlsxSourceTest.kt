package uk.wardy.shiftwake.importer

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.roster.ColumnMap
import uk.wardy.shiftwake.core.roster.RosterParser
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class CsvXlsxSourceTest {
    private val source = CsvXlsxSource { null }

    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes()

    @Test
    fun csvParsesRows() {
        val rows = source.parse(fixture("roster.csv"))
        assertEquals(
            listOf(
                listOf("Date", "Start", "End", "Shift"),
                listOf("21/12/2026", "05:00", "13:00", ""),
                listOf("22/12/2026", "", "", "Annual, Leave"),
                listOf("23/12/2026", "17:00", "24:00", ""),
            ),
            rows,
        )
    }

    @Test
    fun xlsxParsesRows() {
        val rows = source.parse(fixture("roster.xlsx"))
        assertEquals(
            listOf(
                listOf("Date", "Start", "End", "Shift"),
                listOf("21/12/2026", "05:00", "13:00"),
                listOf("22/12/2026", "", "", "Annual Leave"),
                listOf("23/12/2026", "17:00", "24:00", "Early"),
            ),
            rows,
        )
    }

    @Test
    fun xlsxRowsFeedTheParser() {
        val types = listOf(
            ShiftType(1, "Early", "E", 0, LocalTime.of(5, 0), LocalTime.of(13, 0), 60, null, true, 9, 3, true),
        )
        val parser = RosterParser(types, LocalDate.of(2026, 12, 18))
        val found = parser.parseRows(source.parse(fixture("roster.xlsx")), ColumnMap(0, 1, 2, 3))
        assertEquals(listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 22), LocalDate.of(2026, 12, 23)), found.map { it.date })
        assertEquals(listOf(OverrideKind.SWAP, OverrideKind.LEAVE, OverrideKind.SWAP), found.map { it.kind })
        // Without the label column, 17:00-24:00 is no known type: it keeps its times, 24:00 ending the day.
        val byTimes = parser.parseRows(source.parse(fixture("roster.xlsx")), ColumnMap(0, 1, 2, null))
        assertEquals(LocalTime.of(17, 0), byTimes.single { it.date.dayOfMonth == 23 }.start)
        assertEquals(LocalTime.MIDNIGHT, byTimes.single { it.date.dayOfMonth == 23 }.end)
    }

    @Test
    fun ocrBoxesOnOneRowAreJoined() {
        val lines = groupIntoRows(
            listOf(
                OcrBox("E", 300, 102, 130),
                OcrBox("22/12", 10, 160, 190),
                OcrBox("21/12", 10, 100, 130),
            ),
        )
        assertEquals(listOf("21/12 E", "22/12"), lines.map { it.text })
    }
}
