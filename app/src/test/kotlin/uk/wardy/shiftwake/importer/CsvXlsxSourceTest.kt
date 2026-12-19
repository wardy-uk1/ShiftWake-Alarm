package uk.wardy.shiftwake.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    // ---- crafted workbooks
    private val ns = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"

    private fun zip(files: Map<String, ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            files.forEach { (n, b) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(b); z.closeEntry() }
        }
        return out.toByteArray()
    }

    private fun sheet(rows: String) = """<worksheet xmlns="$ns"><sheetData>$rows</sheetData></worksheet>""".toByteArray()

    private fun workbook(attrs: String = "", first: String = "rId1") =
        """<workbook xmlns="$ns" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><workbookPr $attrs/><sheets><sheet name="A" sheetId="1" r:id="$first"/></sheets></workbook>""".toByteArray()

    private fun rels(vararg pairs: Pair<String, String>) =
        ("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            pairs.joinToString("") { "<Relationship Id=\"${it.first}\" Target=\"${it.second}\"/>" } + "</Relationships>").toByteArray()

    @Test
    fun oversizedZipEntryRejected() {
        // 31 MB of one repeated byte compresses to a few dozen KB, so only the bounded copy can stop it.
        val bomb = zip(mapOf("xl/worksheets/sheet1.xml" to ByteArray(31 * 1024 * 1024) { 'a'.code.toByte() }))
        assertTrue(bomb.size < 1024 * 1024)
        val e = org.junit.Assert.assertThrows(ImportException::class.java) { source.parse(bomb) }
        assertEquals("That file is too big to import", e.message)
    }

    @Test
    fun tooManyRowsTruncated() {
        val csv = buildString {
            append("Date,Start,End\n")
            repeat(2_500) { append("21/12/2026,05:00,13:00,${(1..70).joinToString(",")}\n") }
        }
        val rows = source.parse(csv.toByteArray())
        assertEquals(MAX_ROWS, rows.size)
        assertEquals(MAX_COLUMNS, rows[1].size)
    }

    @Test
    fun columnsPastZAndEmptyCellsAndRichText() {
        val shared = """<sst xmlns="$ns"><si><t>Plain</t></si><si><r><t>Rich </t></r><r><t>Text</t></r><rPh><t>PHONETIC</t></rPh></si></sst>"""
        val rows = """<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1"/><c r="AA1" t="s"><v>1</v></c><c r="XFD1" t="s"><v>0</v></c></row>"""
        val bytes = zip(
            mapOf(
                "xl/worksheets/sheet1.xml" to sheet(rows),
                "xl/sharedStrings.xml" to shared.toByteArray(),
            ),
        )
        val row = source.parse(bytes).single()
        assertEquals(27, row.size) // A..AA; the XFD cell is past the column cap and dropped
        assertEquals("Plain", row[0])
        assertEquals("", row[1])
        assertEquals("Rich Text", row[26])
    }

    @Test
    fun sheetChosenByWorkbookOrderNotFileName() {
        val bytes = zip(
            mapOf(
                "xl/workbook.xml" to workbook(first = "rId9"),
                "xl/_rels/workbook.xml.rels" to rels("rId1" to "worksheets/sheet1.xml", "rId9" to "worksheets/sheet2.xml"),
                "xl/worksheets/sheet1.xml" to sheet("""<row r="1"><c r="A1" t="inlineStr"><is><t>wrong</t></is></c></row>"""),
                "xl/worksheets/sheet2.xml" to sheet("""<row r="1"><c r="A1" t="inlineStr"><is><t>right</t></is></c></row>"""),
            ),
        )
        assertEquals(listOf(listOf("right")), source.parse(bytes))
    }

    @Test
    fun date1904Respected() {
        // The same serial is 21 Dec 2026 in the 1904 system and 20 Dec 2022 in the 1900 system.
        fun parse(attrs: String) = source.parse(
            zip(
                mapOf(
                    "xl/workbook.xml" to workbook(attrs),
                    "xl/_rels/workbook.xml.rels" to rels("rId1" to "worksheets/sheet1.xml"),
                    "xl/worksheets/sheet1.xml" to sheet("""<row r="1"><c r="A1" s="0"><v>44915</v></c></row>"""),
                    "xl/styles.xml" to """<styleSheet xmlns="$ns"><cellXfs count="1"><xf numFmtId="14"/></cellXfs></styleSheet>""".toByteArray(),
                ),
            ),
        ).single().single()
        assertEquals("21/12/2026", parse("""date1904="1""""))
        assertEquals("21/12/2026", parse("""date1904="true""""))
        assertEquals("20/12/2022", parse(""))
    }
}
