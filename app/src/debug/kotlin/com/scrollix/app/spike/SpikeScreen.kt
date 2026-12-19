package com.scrollix.app.spike

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.scrollix.core.model.AppCatalog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpikeScreen(launchedFromOverlay: Boolean) {
    val context = LocalContext.current
    val uiState by SpikeDiagnosticsStore.state.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Scrollix Device Spike (Debug)") })
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (launchedFromOverlay) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Overlay Unlock tap launched MainActivity successfully.",
                            modifier = Modifier.padding(12.dp),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Service connected: ${if (uiState.serviceConnected) "yes" else "no"}",
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Scroll events enabled: ${if (uiState.scrollEventsEnabled) "yes" else "no"}",
                        )
                        Text(
                            text = "Current foreground: ${uiState.activePackage ?: "none"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    context.startActivity(
                                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        },
                                    )
                                },
                            ) {
                                Text("Accessibility")
                            }
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val summary = SpikeDiagnosticsStore.formatSummary(launchedFromOverlay)
                                    cm.setPrimaryClip(ClipData.newPlainText("Scrollix Spike Summary", summary))
                                    Toast.makeText(context, "Summary copied to clipboard", Toast.LENGTH_SHORT).show()
                                },
                            ) {
                                Text("Copy summary")
                            }
                            OutlinedButton(onClick = { SpikeDiagnosticsStore.reset() }) {
                                Text("Reset")
                            }
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Overlay Launch Test", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Tap 'Overlay in 3s', switch to any app, wait for the overlay, then tap 'Unlock'.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = uiState.serviceConnected,
                                onClick = { SpikeAccessibilityService.instance?.showOverlayDelayed(3_000L) },
                            ) {
                                Text("Overlay in 3s")
                            }
                            OutlinedButton(
                                enabled = uiState.serviceConnected,
                                onClick = { SpikeAccessibilityService.instance?.showOverlayNow() },
                            ) {
                                Text("Show Now")
                            }
                        }
                    }
                }
            }

            items(AppCatalog.orderedApps, key = { it.packageName }) { app ->
                val stats = uiState.perApp[app.packageName] ?: SpikeAppStats(app.packageName, app.displayName)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${stats.displayName} (${stats.packageName})", fontWeight = FontWeight.SemiBold)
                        Text("Window-state events: ${stats.windowStateEvents}")
                        Text("Scroll events / min: ${stats.scrollEventsLastMinute} (total: ${stats.scrollEventsTotal})")
                        Text("Samples -> VERTICAL: ${stats.verticalCount}, HORIZONTAL: ${stats.horizontalCount}, DIAGONAL: ${stats.diagonalCount}, UNKNOWN: ${stats.unknownCount}")
                        Text("|dy| min / max: ${stats.minAbsDy ?: "-"} / ${stats.maxAbsDy ?: "-"}")
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}
