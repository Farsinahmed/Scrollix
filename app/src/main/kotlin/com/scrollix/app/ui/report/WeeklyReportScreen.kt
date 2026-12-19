package com.scrollix.app.ui.report

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.scrollix.core.domain.WeeklyReportCalculator
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeeklyReportScreen(
    viewModel: WeeklyReportViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val report = state.activeReport

    Scaffold(
        topBar = { TopAppBar(title = { Text("Weekly Digital Report") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !state.selectedPreviousWeek,
                    onClick = { viewModel.selectWeek(false) },
                    label = { Text("Current Week") },
                )
                FilterChip(
                    selected = state.selectedPreviousWeek,
                    onClick = { viewModel.selectWeek(true) },
                    label = { Text("Previous Week") },
                )
                OutlinedButton(onClick = { viewModel.refreshReport() }) {
                    Text("Refresh")
                }
            }

            if (state.observeOnly) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Collecting baseline: day ${state.baselineDayNumber} of 7",
                        modifier = Modifier.padding(12.dp),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            if (report == null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text("No report recorded for this week yet.", modifier = Modifier.padding(16.dp))
                }
            } else {
                WeeklyReportCalculator.partialWeekLabel(report.trackedDays)?.let { partialLabel ->
                    Text(partialLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                }

                MetricCard("Total Screen Time", formatDuration(report.totalMs), formatDelta(report.deltaTotalPct))
                MetricCard(
                    "Screen Time Saved",
                    report.savedMs?.let(::formatDuration) ?: "N/A",
                    formatDelta(report.deltaSavedPct),
                )
                MetricCard(
                    "Scrolls Avoided",
                    report.scrollsAvoided?.let { "$it scrolls (approx.)" } ?: "N/A",
                    formatDelta(report.deltaScrollsPct),
                )
                MetricCard(
                    "Focus Hours",
                    formatDuration(report.focusMs),
                    formatDelta(report.deltaFocusPct),
                    footnote = "Focus time counts only the time your phone was in use while an app was locked.",
                )

                if (state.dailyBars.isNotEmpty()) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Daily Usage (minutes)", fontWeight = FontWeight.SemiBold)
                            val primary = MaterialTheme.colorScheme.primary
                            val maxVal = (state.dailyBars.maxOfOrNull { it.minutes } ?: 1f).coerceAtLeast(1f)
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp),
                            ) {
                                val count = state.dailyBars.size.coerceAtLeast(1)
                                val slotW = size.width / count
                                val barW = slotW * 0.55f
                                state.dailyBars.forEachIndexed { idx, pt ->
                                    val barH = (pt.minutes / maxVal) * (size.height - 16f)
                                    val left = idx * slotW + (slotW - barW) / 2f
                                    drawRect(
                                        color = primary,
                                        topLeft = Offset(left, size.height - barH),
                                        size = Size(barW, barH),
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceAround,
                            ) {
                                state.dailyBars.forEach { pt ->
                                    Text(pt.dayLabel, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    delta: String,
    footnote: String? = null,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text("vs prev: $delta", style = MaterialTheme.typography.labelMedium)
            }
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (footnote != null) {
                Text(footnote, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalMin = ms / 60_000L
    val h = totalMin / 60L
    val m = totalMin % 60L
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

private fun formatDelta(pct: Double?): String =
    if (pct == null) "N/A" else String.format(Locale.US, "%+.1f%%", pct)
