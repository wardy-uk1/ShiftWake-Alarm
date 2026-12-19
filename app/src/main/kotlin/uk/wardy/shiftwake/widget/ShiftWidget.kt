package uk.wardy.shiftwake.widget

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.width
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import kotlinx.coroutines.CancellationException
import uk.wardy.shiftwake.MainActivity
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.core.rota.RotaResolver

/**
 * Next alarm and shift at a glance. Follows the system light/dark theme; 2x1 shows the alarm time and shift
 * name only, 4x1 adds the start time, and 4x2 shows everything.
 */
class ShiftWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE, FULL))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val graph = (context.applicationContext as ShiftWakeApp).graph
        val resolver: RotaResolver? = try {
            graph.repository.currentResolver()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "Database unavailable (locked?); widget uses the cached alarm only")
            null
        }
        val state = widgetState(graph.scheduler.registered.value, resolver, graph.clock.instant().atZone(graph.zone), graph.zone, graph.skipHolidays())
        provideContent { GlanceTheme { WidgetContent(state) } }
    }

    @Composable
    private fun WidgetContent(state: WidgetState) {
        val size = LocalSize.current
        val context = LocalContext.current
        val style = widgetStyle(size.width, size.height)
        val time = state.alarmTime ?: "--:--"
        val label = if (style.showStart) shiftLine(state) else state.nextShiftLine.substringBefore(" ·")
        val timeStyle = TextStyle(
            color = GlanceTheme.colors.primary, fontSize = style.timeSp.sp, fontWeight = FontWeight.Bold,
        )
        val lineStyle = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 14.sp)
        val modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(24.dp)
            .padding(style.paddingDp.dp)
            .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
        if (style.lines == 0) {
            Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
                Text(text = time, style = timeStyle, maxLines = 1)
                Spacer(GlanceModifier.width(8.dp))
                Text(text = label, style = lineStyle, maxLines = 1)
            }
        } else {
            Column(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
                Text(text = time, style = timeStyle, maxLines = 1)
                Text(text = label, style = lineStyle, maxLines = 1)
                if (style.lines >= 2 && state.tomorrowLine.isNotEmpty()) {
                    Text(
                        text = state.tomorrowLine,
                        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    private fun shiftLine(state: WidgetState) =
        if (state.startTime != null) "${state.nextShiftLine} · starts ${state.startTime}" else state.nextShiftLine

    private companion object {
        const val TAG = "ShiftWidget"
        val SMALL = DpSize(110.dp, 40.dp)
        val WIDE = DpSize(250.dp, 40.dp)
        val FULL = DpSize(250.dp, 110.dp)
    }
}
