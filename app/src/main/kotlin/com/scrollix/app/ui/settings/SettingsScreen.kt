package com.scrollix.app.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.core.data.export.ExportFormat
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.CountingMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onOpenDebug: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val state by viewModel.uiState.collectAsState()

    var unlockText by remember(state.settings.unlockDurationMin) {
        mutableStateOf(state.settings.unlockDurationMin.toString())
    }
    var breakText by remember(state.settings.breakReminderMin) {
        mutableStateOf(state.settings.breakReminderMin.toString())
    }
    var thresholdsText by remember(state.settings.warningThresholds) {
        mutableStateOf(state.settings.warningThresholds.joinToString(","))
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showEnforceConfirm by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { viewModel.onLeaveScreen() }
    }

    val pendingCallback = state.pendingAuthCallback
    LaunchedEffect(pendingCallback) {
        if (pendingCallback != null && activity != null) {
            DeviceAuthHelper.authenticate(
                activity = activity,
                title = "Confirm Protected Setting",
                subtitle = "Authenticate to apply protected changes.",
                onSuccess = { pendingCallback() },
                onFailed = {},
                onCancelled = { viewModel.clearAuthRequest() },
                onLockedOut = { viewModel.clearAuthRequest() },
            )
        }
    }

    if (state.blockedNoDeviceLock) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissBlocked() },
            title = { Text("Screen Lock Required") },
            text = { Text("Set a PIN, pattern, password, or biometric in Android Settings to perform protected actions.") },
            confirmButton = {
                Button(onClick = {
                    viewModel.dismissBlocked()
                    context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                }) { Text("Open Security Settings") }
            },
            dismissButton = { TextButton(onClick = { viewModel.dismissBlocked() }) { Text("Cancel") } },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete all local data?") },
            text = { Text("This deletes all usage history, sessions, baselines, reports, and unlock reasons.") },
            confirmButton = {
                Button(onClick = {
                    showDeleteConfirm = false
                    viewModel.deleteAllDataNow()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } },
        )
    }

    if (showEnforceConfirm) {
        AlertDialog(
            onDismissRequest = { showEnforceConfirm = false },
            title = { Text("Start enforcing now?") },
            text = { Text("Permanently exits observe-only baseline mode for this install.") },
            confirmButton = {
                Button(onClick = {
                    showEnforceConfirm = false
                    viewModel.startEnforcingNow()
                }) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { showEnforceConfirm = false }) { Text("Cancel") } },
        )
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Settings") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.statusMessage?.let { msg ->
                Text(msg, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Timers & Warnings", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = unlockText,
                        onValueChange = { unlockText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Unlock duration (minutes, gated)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = {
                        unlockText.toIntOrNull()?.let { viewModel.setUnlockDuration(it) }
                    }) { Text("Save Unlock Duration") }

                    OutlinedTextField(
                        value = breakText,
                        onValueChange = { breakText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Break reminder interval (minutes)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = {
                        breakText.toIntOrNull()?.let { viewModel.setBreakReminder(it) }
                    }) { Text("Save Break Interval") }

                    OutlinedTextField(
                        value = thresholdsText,
                        onValueChange = { thresholdsText = it },
                        label = { Text("Warning thresholds (%)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { viewModel.setWarningThresholds(thresholdsText) }) {
                        Text("Save Thresholds")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Per-App Counting Mode & Sensitivity", fontWeight = FontWeight.Bold)
                    AppCatalog.orderedApps.forEach { app ->
                        val curMode = state.settings.perAppCountingMode[app.packageName] ?: CountingMode.AUTO
                        val curDeb = state.settings.perAppScrollDebounceMs[app.packageName] ?: app.defaultThresholdConfig.debounceMs
                        var debText by remember(curDeb) { mutableStateOf(curDeb.toString()) }

                        Text(app.displayName, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CountingMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = curMode == mode,
                                    onClick = { viewModel.setPerAppCountingMode(app.packageName, mode) },
                                    label = { Text(mode.name) },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = debText,
                                onValueChange = { debText = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Debounce ms") },
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(onClick = {
                                debText.toLongOrNull()?.let { viewModel.setPerAppDebounce(app.packageName, it) }
                            }) { Text("Apply") }
                        }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Data, Clock & Enforcement", fontWeight = FontWeight.Bold)
                    if (!state.settings.skipObserveBaseline) {
                        OutlinedButton(
                            onClick = { showEnforceConfirm = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Start enforcing now") }
                    }
                    OutlinedButton(
                        onClick = { viewModel.resyncDateTracking() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Re-sync date tracking (gated)") }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.exportData(ExportFormat.CSV) { context.startActivity(it) } },
                            modifier = Modifier.weight(1f),
                        ) { Text("Export CSV") }
                        OutlinedButton(
                            onClick = { viewModel.exportData(ExportFormat.JSON) { context.startActivity(it) } },
                            modifier = Modifier.weight(1f),
                        ) { Text("Export JSON") }
                    }

                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Delete all data now") }

                    OutlinedButton(
                        onClick = onOpenDebug,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Debug & Calibration") }
                }
            }
        }
    }
}
