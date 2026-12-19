package uk.wardy.shiftwake.widget

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetStyleTest {
    @Test
    fun shortWidgetsGetOneInlineRow() {
        val small = widgetStyle(110.dp, 40.dp)
        assertEquals(WidgetStyle(timeSp = 22, paddingDp = 6, lines = 0, showStart = false), small)
        assertEquals(WidgetStyle(timeSp = 22, paddingDp = 6, lines = 0, showStart = true), widgetStyle(250.dp, 59.dp))
    }

    @Test
    fun mediumHeightGetsOneLine() {
        assertEquals(WidgetStyle(timeSp = 30, paddingDp = 8, lines = 1, showStart = true), widgetStyle(250.dp, 60.dp))
        assertEquals(1, widgetStyle(250.dp, 99.dp).lines)
    }

    @Test
    fun tallWidgetsGetTwoLines() {
        assertEquals(WidgetStyle(timeSp = 44, paddingDp = 10, lines = 2, showStart = true), widgetStyle(250.dp, 100.dp))
    }

    @Test
    fun contentFitsEachHeight() {
        // time line height ~1.1 x sp, a 14sp line ~16dp, a 12sp line ~14dp, plus padding top and bottom.
        fun need(s: WidgetStyle) = s.timeSp * 1.1 + (if (s.lines >= 1) 16 else 0) + (if (s.lines >= 2) 14 else 0) + 2 * s.paddingDp
        assertTrue(need(widgetStyle(110.dp, 40.dp)) <= 40)
        assertTrue(need(widgetStyle(250.dp, 70.dp)) <= 70)
        assertTrue(need(widgetStyle(250.dp, 100.dp)) <= 100)
    }
}
