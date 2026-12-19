package uk.wardy.shiftwake.core.roster

import kotlin.test.Test
import kotlin.test.assertEquals

class CellNormaliserTest {
    @Test
    fun cellNormaliserFormats() {
        assertEquals("05:00", CellNormaliser.normalise("05:00:00"))
        assertEquals("05:00", CellNormaliser.normalise("5:00 AM"))
        assertEquals("17:00", CellNormaliser.normalise("5:00 PM"))
        assertEquals("00:30", CellNormaliser.normalise("12:30 AM"))
        assertEquals("12:15", CellNormaliser.normalise("12:15 pm"))
        assertEquals("17:00", CellNormaliser.normalise("17:00:00"))
        assertEquals("09:05", CellNormaliser.normalise("9:05"))
        assertEquals("24:00", CellNormaliser.normalise("24:00:00"))
        assertEquals("21/12/2026", CellNormaliser.normalise("2026-12-21"))
        assertEquals("21/12/2026", CellNormaliser.normalise("2026-12-21T00:00:00"))
        assertEquals("21/12/2026", CellNormaliser.normalise("2026-12-21 00:00:00"))
        assertEquals("Early", CellNormaliser.normalise("  Early "))
        assertEquals("01/02/2027", CellNormaliser.normalise("01/02/2027"))
        assertEquals("", CellNormaliser.normalise(""))
    }

    @Test
    fun excelSerialNumbers() {
        // 46377 = 21 Dec 2026 (days since 1899-12-30).
        assertEquals("21/12/2026", CellNormaliser.fromExcelSerial(46377.0))
        assertEquals("05:00", CellNormaliser.fromExcelSerial(5.0 / 24))
        assertEquals("17:30", CellNormaliser.fromExcelSerial(17.5 / 24))
    }
}
