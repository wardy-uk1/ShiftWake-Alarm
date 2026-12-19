package uk.wardy.shiftwake.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** Chip text colour chosen for contrast against the user's chip colour (chip colours are user data). */
internal fun chipTextColor(chipArgb: Int): Color {
    val l = Color(chipArgb).luminance()
    // WCAG contrast of black text is (l + 0.05) / 0.05; of white text 1.05 / (l + 0.05). Take the higher.
    return if ((l + 0.05f) / 0.05f >= 1.05f / (l + 0.05f)) Color.Black else Color.White
}

private val DAY_NAMES = listOf(
    DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
    DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY,
)

@Composable
fun MonthGrid(
    month: MonthUi,
    selected: java.time.LocalDate?,
    onDay: (java.time.LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            DAY_NAMES.forEach {
                Text(
                    it.getDisplayName(TextStyle.SHORT, Locale.UK),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        month.days.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                week.forEach { DayCellView(it, it.date == selected, onDay) }
            }
        }
    }
}

@Composable
private fun RowScope.DayCellView(cell: DayCell, isSelected: Boolean, onDay: (java.time.LocalDate) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val desc = buildString {
        append(cell.date.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)))
        if (cell.codes.isNotEmpty()) append(", ").append(cell.codes.joinToString(" "))
        if (cell.hasOverride) append(", changed")
        if (cell.holiday) append(", holiday").also { cell.holidayName?.let { n -> append(' ').append(n) } }
        if (cell.hasNote) append(", has note")
        if (cell.skipped) append(", alarm skipped")
        if (cell.isToday) append(", today")
    }
    val border = when {
        cell.isToday -> BorderStroke(2.dp, scheme.primary)
        isSelected -> BorderStroke(1.dp, scheme.onSurfaceVariant)
        else -> BorderStroke(1.dp, scheme.surfaceVariant)
    }
    Column(
        Modifier
            .weight(1f)
            .heightIn(min = 60.dp)
            .background(if (cell.holiday) scheme.tertiaryContainer else Color.Transparent, RoundedCornerShape(8.dp))
            .border(border, RoundedCornerShape(8.dp))
            .clickable { onDay(cell.date) }
            .semantics(mergeDescendants = true) { contentDescription = desc }
            .padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                cell.date.dayOfMonth.toString(),
                modifier = Modifier.alpha(if (cell.inMonth) 1f else 0.4f),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurface,
            )
            if (cell.hasOverride) Box(Modifier.size(6.dp).background(scheme.primary, CircleShape))
            if (cell.holiday) Text("H", style = MaterialTheme.typography.labelSmall, color = scheme.onTertiaryContainer)
            if (cell.hasNote) Text("✎", fontSize = 10.sp, color = scheme.secondary)
            if (cell.skipped) Text("🔔", fontSize = 10.sp, textDecoration = TextDecoration.LineThrough)
        }
        cell.codes.forEachIndexed { i, code ->
            val color = cell.colors.getOrElse(i) { FALLBACK_COLOR }
            Text(
                code,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(color), RoundedCornerShape(4.dp))
                    .padding(vertical = 1.dp),
                textAlign = TextAlign.Center,
                fontSize = 11.sp,
                maxLines = 1,
                color = chipTextColor(color),
            )
        }
    }
}
