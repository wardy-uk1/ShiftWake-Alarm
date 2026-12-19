package uk.wardy.shiftwake.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.core.pay.YearStats
import uk.wardy.shiftwake.ui.pay.formatMinutes
import uk.wardy.shiftwake.ui.pay.formatPence
import uk.wardy.shiftwake.ui.calendar.chipTextColor
import uk.wardy.shiftwake.ui.windowWidthClass
import java.time.format.TextStyle
import java.time.Month
import java.util.Locale

private val BAR_AREA_HEIGHT = 140.dp

/** Year totals: shifts by type, overtime, hours, holiday, leave, sick days, pay and hours per month. */
@Composable
fun StatsScreen(vm: StatsViewModel, onBack: () -> Unit, onSettings: () -> Unit) {
    val year by vm.year.collectAsState()
    val years by vm.years.collectAsState()
    val stats by vm.stats.collectAsState()
    val colors by vm.colors.collectAsState()
    val names by vm.names.collectAsState()
    val expanded = windowWidthClass() == WindowWidthSizeClass.Expanded

    Column(Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { TextButton(onClick = onBack) { Text("Back") } }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = if (expanded) 1000.dp else 600.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Stats", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    YearButton("‹", "Previous year", year > years.first, vm::prevYear)
                    Text(
                        year.toString(),
                        modifier = Modifier.weight(1f).semantics { heading() },
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    YearButton("›", "Next year", year < years.last, vm::nextYear)
                }
                stats?.let { s -> StatsCards(s, colors, names, expanded, onSettings) }
            }
        }
    }
}

@Composable
private fun YearButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = description
            role = Role.Button
            if (!enabled) disabled()
            onClick { onClick(); true }
        },
    ) { Text(label) }
}

/** "Early: 13 shifts" or "Overtime Late: 1 shift". */
private fun chipDescription(code: String, count: Int, names: Map<String, String>): String {
    val overtime = code.startsWith("+")
    val base = code.removePrefix("+")
    val name = names[base] ?: base
    return "${if (overtime) "Overtime " else ""}$name: $count ${if (count == 1) "shift" else "shifts"}"
}

@Composable
private fun StatsCards(s: YearStats, colors: Map<String, Int>, names: Map<String, String>, expanded: Boolean, onSettings: () -> Unit) {
    val cards: List<@Composable (Modifier) -> Unit> = listOf(
        { m -> ShiftsCard(s, colors, names, m) },
        { m -> ValueCard("Overtime shifts", s.countsByCode.filterKeys { it.startsWith("+") }.values.sum().toString(), m) },
        { m -> ValueCard("Total hours", formatMinutes(s.totalWorkedMinutes), m) },
        { m -> ValueCard("Holiday days", s.holidayDays.toString(), m) },
        { m -> ValueCard("Annual leave days", s.leaveDays.toString(), m) },
        { m -> ValueCard("Sick days", s.sickDays.toString(), m) },
        { m -> PayCard(s, onSettings, m) },
    )
    if (expanded) {
        cards.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                pair.forEach { it(Modifier.weight(1f)) }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    } else {
        cards.forEach { it(Modifier.fillMaxWidth()) }
    }
    MonthBars(s)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShiftsCard(s: YearStats, colors: Map<String, Int>, names: Map<String, String>, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Shifts by type", style = MaterialTheme.typography.titleMedium)
            if (s.countsByCode.isEmpty()) {
                Text("No shifts this year", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((code, count) in s.countsByCode) {
                        val argb = colors[code.removePrefix("+")]
                        val bg = argb?.let { Color(it) } ?: MaterialTheme.colorScheme.secondaryContainer
                        val fg = argb?.let { chipTextColor(it) } ?: MaterialTheme.colorScheme.onSecondaryContainer
                        Row(
                            Modifier
                                .testTag("shift-$code")
                                .clearAndSetSemantics { contentDescription = chipDescription(code, count, names) }
                                .background(bg, RoundedCornerShape(50))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(code, color = fg, style = MaterialTheme.typography.labelLarge)
                            Text(count.toString(), color = fg, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ValueCard(label: String, value: String, modifier: Modifier) {
    Card(modifier.testTag("stat-$label").semantics(mergeDescendants = true) {}) {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun PayCard(s: YearStats, onSettings: () -> Unit, modifier: Modifier) {
    val pay = s.totalPayPence
    if (pay != null) {
        ValueCard("Estimated pay", formatPence(pay), modifier)
    } else {
        Card(modifier) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Estimated pay", style = MaterialTheme.typography.titleMedium)
                val prompt = if (s.months.any { it.normalPayPence != null }) "Set your overtime rate in Settings" else "Set your hourly rate in Settings"
                Text(prompt, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onSettings) { Text("Open settings") }
            }
        }
    }
}

/** One bar per month, tall in proportion to the hours worked; each bar reads out as "March: 152 hours". */
@Composable
private fun MonthBars(s: YearStats) {
    val most = s.months.maxOf { it.normalMinutes + it.overtimeMinutes }.coerceAtLeast(1)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hours worked per month", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (m in s.months) {
                    val minutes = m.normalMinutes + m.overtimeMinutes
                    val name = Month.of(m.month.monthValue).getDisplayName(TextStyle.FULL, Locale.UK)
                    val hours = Math.round(minutes / 60.0)
                    val description = "$name: $hours ${if (hours == 1L) "hour" else "hours"}"
                    Column(
                        Modifier.weight(1f).clearAndSetSemantics { contentDescription = description },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.fillMaxWidth().height(BAR_AREA_HEIGHT), contentAlignment = Alignment.BottomCenter) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(minutes.toFloat() / most)
                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                            )
                        }
                        Text(name.first().toString(), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
