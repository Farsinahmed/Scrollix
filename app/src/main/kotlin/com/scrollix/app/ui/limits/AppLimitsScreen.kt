package com.scrollix.app.ui.limits

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.core.model.CountingMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppLimitsScreen(
    viewModel: AppLimitsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val state by viewModel.uiState.collectAsState()

    DisposableEffect(Unit) {
        onDispose { viewModel.onLeaveScreen() }
    }

    val pendingCallback = state.requiresAuthFor
    LaunchedEffect(pendingCallback) {
        if (pendingCallback != null && activity != null) {
            DeviceAuthHelper.authenticate(
                activity = activity,
                title = "Confirm Limit Change",
                subtitle = "Authenticate to relax limits or disable tracking.",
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
            text = { Text("Enable a PIN, pattern, password, or biometric lock in Android Settings before raising limits or disabling tracking.") },
            confirmButton = {
                Button(onClick = {
                    viewModel.dismissBlocked()
                    context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                }) { Text("Open Security Settings") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissBlocked() }) { Text("Cancel") }
            },
        )
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("App Limits") }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.statusMessage?.let { msg ->
                item {
                    Text(msg, color = MaterialTheme.colorScheme.primary)
                }
            }

            items(state.rows, key = { it.app.packageName }) { row ->
                var timeText by remember(row.app.timeLimitMin) { mutableStateOf(row.app.timeLimitMin.toString()) }
                var scrollText by remember(row.app.scrollLimit) { mutableStateOf(row.app.scrollLimit.toString()) }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(row.app.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Switch(
                                checked = row.app.enabled,
                                onCheckedChange = { viewModel.setAppEnabled(row.app, it) },
                            )
                        }

                        OutlinedTextField(
                            value = timeText,
                            onValueChange = { timeText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Daily time limit (minutes)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (row.effectiveCountingMode == CountingMode.TIME_ONLY) {
                            Text(
                                text = "Scroll limit disabled (app is in TIME_ONLY mode)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            OutlinedTextField(
                                value = scrollText,
                                onValueChange = { scrollText = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Daily scroll limit (approx.)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Button(
                            onClick = {
                                val t = timeText.toIntOrNull() ?: row.app.timeLimitMin
                                val s = scrollText.toIntOrNull() ?: row.app.scrollLimit
                                viewModel.saveLimits(row.app, t, s)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Save Limits")
                        }
                    }
                }
            }
        }
    }
}
