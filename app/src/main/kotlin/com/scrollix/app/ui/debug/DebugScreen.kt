package com.scrollix.app.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.ScrollThresholdConfig

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugScreen(
    viewModel: DebugViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val pkg = state.selectedPackage
    val defaultCfg = AppCatalog.findByPackage(pkg)?.defaultThresholdConfig ?: ScrollThresholdConfig()
    val curMinDy = state.settings.perAppMinVerticalDeltaPx[pkg] ?: defaultCfg.minVerticalDeltaPx
    val curAllowUnknown = state.settings.perAppAllowUnknownDirection[pkg] ?: defaultCfg.allowUnknownDirection

    var minDyText by remember(pkg, curMinDy) { mutableStateOf(curMinDy.toString()) }
    var realCountText by remember { mutableStateOf("") }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Debug & Calibration") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.dualServiceDebugWarning?.let { warning ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = warning,
                        modifier = Modifier.padding(12.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("scroll events enabled: ${if (state.scrollEventsEnabled) "yes" else "no"}", fontWeight = FontWeight.SemiBold)
                    Text("Delivered scroll events / min: ${state.deliveredScrollEventsPerMin}")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppCatalog.orderedApps.forEach { app ->
                    FilterChip(
                        selected = pkg == app.packageName,
                        onClick = { viewModel.selectPackage(app.packageName) },
                        label = { Text(app.displayName) },
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Direction & Threshold Config", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = minDyText,
                        onValueChange = { minDyText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("minVerticalDeltaPx") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("allowUnknownDirection")
                        Switch(
                            checked = curAllowUnknown,
                            onCheckedChange = {
                                viewModel.updateThresholdControls(minDyText.toIntOrNull() ?: curMinDy, it)
                            },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            viewModel.updateThresholdControls(minDyText.toIntOrNull() ?: curMinDy, curAllowUnknown)
                        }) { Text("Save") }
                        OutlinedButton(onClick = { viewModel.resetThresholds() }) {
                            Text("Reset")
                        }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Simulate Scroll Events", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.simulateScrolls(5) }) { Text("Simulate 5") }
                        OutlinedButton(onClick = { viewModel.simulateScrolls(20) }) { Text("Simulate 20") }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Scroll Calibration (20s)", fontWeight = FontWeight.Bold)
                    Text("Start calibration, switch to the selected app and scroll for 20s, then enter your real swipe count.")
                    Button(
                        enabled = !state.calibrationRunning,
                        onClick = { viewModel.startCalibration() },
                    ) {
                        Text(if (state.calibrationRunning) "Calibrating (${state.calibrationSecondsLeft}s)..." else "Start 20s Calibration")
                    }
                    state.calibrationCountedDelta?.let { counted ->
                        Text("Scrollix counted: $counted scrolls (approx.)")
                        OutlinedTextField(
                            value = realCountText,
                            onValueChange = { realCountText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Real scroll count") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = {
                            realCountText.toIntOrNull()?.let { viewModel.submitRealCalibrationCount(it) }
                        }) { Text("Compare & Classify") }
                    }
                    state.calibrationResult?.let { rel ->
                        val note = if (rel == ScrollReliability.UNRELIABLE) {
                            "Scroll counting unreliable for this app (scroll limit disabled; time limit stays active)."
                        } else {
                            "Classification: ${rel.name}"
                        }
                        Text(note, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Event Diagnostics (20s)", fontWeight = FontWeight.Bold)
                    Button(
                        enabled = state.diagnosticsSecondsLeft == 0,
                        onClick = { viewModel.startEventDiagnostics() },
                    ) {
                        Text(if (state.diagnosticsSecondsLeft > 0) "Listening (${state.diagnosticsSecondsLeft}s)..." else "Start 20s Diagnostics")
                    }
                    val d = state.diagnostics
                    Text("Window state changed: ${d.windowStateEvents}")
                    Text("Scroll events: ${d.scrollEvents}")
                    Text("VERTICAL: ${d.verticalSamples}, HORIZONTAL: ${d.horizontalSamples}, DIAGONAL: ${d.diagonalSamples}, UNKNOWN: ${d.unknownSamples}")
                    Text("|dy| min / max: ${d.minAbsDy ?: "-"} / ${d.maxAbsDy ?: "-"}")
                }
            }
        }
    }
}
