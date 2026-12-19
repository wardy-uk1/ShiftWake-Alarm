package uk.wardy.shiftwake.widget

import androidx.compose.ui.unit.Dp

/**
 * How the widget is laid out at a given size. [lines] counts the text lines under the time (0 = the shift
 * label sits inline beside it); [showStart] adds the start time once the widget is wide enough.
 */
data class WidgetStyle(val timeSp: Int, val paddingDp: Int, val lines: Int, val showStart: Boolean)

/** Chooses text sizes and lines so nothing clips: short widgets get one tight row, tall ones two lines. */
fun widgetStyle(width: Dp, height: Dp): WidgetStyle {
    val showStart = width.value >= 250f
    return when {
        height.value < 60f -> WidgetStyle(timeSp = 22, paddingDp = 6, lines = 0, showStart = showStart)
        height.value < 100f -> WidgetStyle(timeSp = 30, paddingDp = 8, lines = 1, showStart = showStart)
        else -> WidgetStyle(timeSp = 44, paddingDp = 10, lines = 2, showStart = showStart)
    }
}
