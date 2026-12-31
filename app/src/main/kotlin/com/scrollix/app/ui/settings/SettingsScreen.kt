package com.scrollix.app.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.app.ui.components.FocusShieldSticker
import com.scrollix.app.ui.components.MindfulClockLeafSticker
import com.scrollix.app.ui.components.ScrollixBrandTopBar
import com.scrollix.app.ui.components.WellDoneSproutSticker
import com.scrollix.app.ui.theme.ScrollixColors
import com.scrollix.core.data.export.ExportFormat

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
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

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onResumeRefresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onLeaveScreen()
        }
    }

    val pendingCallback = state.pendingAuthCallback
    LaunchedEffect(pendingCallback) {
        if (pendingCallback != null && activity != null) {
            DeviceAuthHelper.authenticate(
                activity = activity,
                title = "Confirm Settings Change",
                subtitle = "Authenticate with your screen lock to apply protected changes.",
                onSuccess = { pendingCallback() },
                onFailed = {},
                onCancelled = { viewModel.clearAuthRequest() },
                onLockedOut = { viewModel.clearAuthRequest() },
            )
        }
    }

    if (state.promptShortcutAccessibility) {
        AlertDialog(
            onDismissRequest = { viewModel.cancelPendingShortcutPermission() },
            title = { Text("Enable Accessibility for Shortcut") },
            text = {
                Text(
                    "Scrollix displays the slim edge handle safely via Android Accessibility without requiring Display Over Other Apps permission. Turn on \"Use Scrollix\" and leave Android's \"Scrollix shortcut\" toggle off.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.dismissShortcutAccessibilityPrompt()
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelPendingShortcutPermission() }) { Text("Not now") }
            },
        )
    }

    if (state.promptNotifications) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissNotificationsPrompt() },
            title = { Text("Notifications Disabled") },
            text = { Text("Enable notifications so Scrollix can alert you for break reminders and usage warnings.") },
            confirmButton = {
                Button(onClick = {
                    viewModel.dismissNotificationsPrompt()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            },
                        )
                    }
                }) { Text("Allow Notifications") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissNotificationsPrompt() }) { Text("Not now") }
            },
        )
    }

    if (state.blockedNoDeviceLock) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissBlocked() },
            title = { Text("Screen Lock Required") },
            text = { Text("Set a PIN, pattern, password, or biometric in Android Settings to change protected preferences.") },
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
            title = { Text("Delete all app data?") },
            text = { Text("This deletes your local usage history, sessions, baselines, reports, and unlock reasons.") },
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
            text = { Text("Permanently switches from baseline observation to active limit enforcement for this install.") },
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
        containerColor = ScrollixColors.CrispBackground,
        topBar = {
            ScrollixBrandTopBar(
                title = "Settings",
                subtitle = "Preferences & Data Privacy",
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            state.statusMessage?.let { msg ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = ScrollixColors.MintSoft),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, ScrollixColors.BorderMint),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        WellDoneSproutSticker(size = 30.dp)
                        Text(
                            text = msg,
                            color = ScrollixColors.EmeraldPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                border = BorderStroke(1.dp, ScrollixColors.BorderMint),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FocusShieldSticker(size = 40.dp)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "Quick Usage Shortcut",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = ScrollixColors.InkDark,
                        )
                        Text(
                            text = "Show a slim edge handle docked on the screen side to check live limits. Leave Android's \"Scrollix shortcut\" toggle off in Accessibility Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ScrollixColors.InkMuted,
                        )
                        Text(
                            text = when {
                                state.settings.floatingShortcutEnabled && state.accessibilityEnabled -> "Active on screen edge"
                                state.settings.floatingShortcutEnabled && !state.accessibilityEnabled -> "Turn on Accessibility to display handle"
                                else -> "Off"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.settings.floatingShortcutEnabled && state.accessibilityEnabled) {
                                ScrollixColors.EmeraldPrimary
                            } else {
                                ScrollixColors.InkMuted
                            },
                        )
                    }
                    Switch(
                        checked = state.settings.floatingShortcutEnabled,
                        onCheckedChange = { viewModel.toggleFloatingShortcut(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = ScrollixColors.EmeraldPrimary,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = ScrollixColors.BorderMint,
                        ),
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                border = BorderStroke(1.dp, ScrollixColors.BorderMint),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MindfulClockLeafSticker(size = 38.dp)
                        Column {
                            Text(
                                text = "Timers & Warnings",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ScrollixColors.InkDark,
                            )
                            Text(
                                text = "Customize unlock windows and break nudges",
                                style = MaterialTheme.typography.bodySmall,
                                color = ScrollixColors.InkMuted,
                            )
                        }
                    }

                    OutlinedTextField(
                        value = unlockText,
                        onValueChange = { unlockText = it.filter(Char::isDigit) },
                        label = { Text("Unlock window duration (minutes)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { unlockText.toIntOrNull()?.let { viewModel.setUnlockDuration(it) } },
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("Save Unlock Duration") }

                    OutlinedTextField(
                        value = breakText,
                        onValueChange = { breakText = it.filter(Char::isDigit) },
                        label = { Text("Break reminder interval (minutes)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { breakText.toIntOrNull()?.let { viewModel.setBreakReminder(it) } },
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("Save Break Interval") }

                    OutlinedTextField(
                        value = thresholdsText,
                        onValueChange = { thresholdsText = it },
                        label = { Text("Usage warning alerts (%)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { viewModel.setWarningThresholds(thresholdsText) },
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("Save Warning Alerts") }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                border = BorderStroke(1.dp, ScrollixColors.BorderMint),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FocusShieldSticker(size = 38.dp)
                        Column {
                            Text(
                                text = "Data, Clock & Enforcement",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ScrollixColors.InkDark,
                            )
                            Text(
                                text = "All data stays offline on your device",
                                style = MaterialTheme.typography.bodySmall,
                                color = ScrollixColors.InkMuted,
                            )
                        }
                    }

                    if (!state.settings.skipObserveBaseline) {
                        OutlinedButton(
                            onClick = { showEnforceConfirm = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Start enforcing limits now") }
                    }

                    OutlinedButton(
                        onClick = { viewModel.resyncDateTracking() },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Re-sync date tracking") }

                    OutlinedButton(
                        onClick = { viewModel.exportData(ExportFormat.CSV) { context.startActivity(it) } },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Export Screen-Time CSV") }

                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        shape = RoundedCornerShape(14.dp),
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Delete all app data") }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
