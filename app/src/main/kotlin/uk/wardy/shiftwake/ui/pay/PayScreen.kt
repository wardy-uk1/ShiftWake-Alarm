package uk.wardy.shiftwake.ui.pay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import uk.wardy.shiftwake.core.pay.DayPay
import uk.wardy.shiftwake.core.pay.MonthSummary
import uk.wardy.shiftwake.ui.ScreenScaffold
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MONTH_TITLE = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
private val DAY_FORMAT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

/** Hours & pay for one month: a month switcher, the totals and the list of worked shifts. Estimates only. */
@Composable
fun PayScreen(vm: PayViewModel, onBack: () -> Unit, onSettings: () -> Unit, onStats: () -> Unit = {}) {
    val month by vm.month.collectAsState()
    val summary by vm.summary.collectAsState()
    ScreenScaffold(title = "Hours & pay", onBack = onBack, scroll = false) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = vm::prevMonth, enabled = month > vm.range.start) { Text("‹ Prev") }
            Text(
                month.format(MONTH_TITLE),
                modifier = Modifier.weight(1f).semantics { heading() },
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleLarge,
            )
            TextButton(onClick = vm::nextMonth, enabled = month < vm.range.endInclusive) { Text("Next ›") }
        }
        summary?.let { s ->
            SummaryCard(s, onSettings, onStats)
            if (s.days.isEmpty()) {
                Text("No worked shifts this month", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(s.days, key = { i, d -> "${d.date}-$i" }) { _, d -> DayRow(d) }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(s: MonthSummary, onSettings: () -> Unit, onStats: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val total = s.normalMinutes + s.overtimeMinutes
            val hours = "Hours: ${formatMinutes(total)}" +
                if (s.overtimeMinutes > 0) " (incl. ${formatMinutes(s.overtimeMinutes)} overtime)" else ""
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(hours, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onStats) { Text("Stats") }
            }
            val pay = s.totalPayPence
            val normalPay = s.normalPayPence
            if (normalPay == null) {
                Text("Set your hourly rate in Settings to see pay", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onSettings) { Text("Open settings") }
            } else if (pay == null) {
                Text("Pay: ${formatPence(normalPay)} normal", style = MaterialTheme.typography.titleMedium)
                Text("Set your overtime rate in Settings", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onSettings) { Text("Open settings") }
            } else {
                Text(
                    "Pay: ${formatPence(normalPay)} normal + ${formatPence(s.overtimePayPence ?: 0)} overtime = ${formatPence(pay)}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "Estimates only — before tax and deductions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DayRow(d: DayPay) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(d.date.format(DAY_FORMAT), Modifier.weight(2f))
            Text(if (d.isOvertime) "+${d.shiftCode}" else d.shiftCode, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
            Text(formatMinutes(d.paidMinutes), Modifier.weight(1.5f))
            Text(d.payPence?.let(::formatPence).orEmpty(), Modifier.weight(1.5f), textAlign = TextAlign.End)
        }
        HorizontalDivider()
    }
}
