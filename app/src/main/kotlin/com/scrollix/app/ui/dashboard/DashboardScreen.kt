package com.scrollix.app.ui.dashboard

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scrollix.core.model.ClockStatus
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.TrackingHealthState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    onOpenUnlockWithNonce: (String) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: DashboardViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsState()
    var showEnforceDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showEnforceDialog) {
        AlertDialog(
            onDismissRequest = { showEnforceDialog = false },
            title = { Text("Start enforcing limits now?") },
            text = {
                Text(
                    "This permanently skips the rest of the 7-day baseline period for this install. If fewer than 3 full tracked days exist, weekly saved time and scrolls avoided will show N/A.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEnforceDialog = false
                        viewModel.startEnforcingNow()
                    },
                ) { Text("Start enforcing") }
            },
            dismissButton = {
                TextButton(onClick = { showEnforceDialog = false }) { Text("Cancel") }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Scrollix") })
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.dualServiceDebugWarning?.let { warning ->
                item {
                    WarningBanner(
                        title = "Debug Service Warning",
                        body = warning,
                        actionLabel = "Accessibility Settings",
                        onAction = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    )
                }
            }

            when (state.healthState) {
                TrackingHealthState.SERVICE_DISABLED -> item {
                    WarningBanner(
                        title = "Accessibility service disabled",
                        body = "Scrollix cannot count scrolls or enforce locks while Accessibility is off.",
                        actionLabel = "Enable Service",
                        onAction = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    )
                }
                TrackingHealthState.SERVICE_NOT_RUNNING -> item {
                    WarningBanner(
                        title = "Tracking stopped by system",
                        body = "Scrollix is enabled in Accessibility, but the service heartbeat is stale. Set battery usage to Unrestricted.",
                        actionLabel = "Battery Settings",
                        onAction = { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
                    )
                }
                TrackingHealthState.OK -> Unit
            }

            if (!state.deviceSecure) {
                item {
                    WarningBanner(
                        title = "Device lock screen removed",
                        body = "Unlocking locked apps requires a phone PIN, pattern, password, or biometric.",
                        actionLabel = "Security Settings",
                        onAction = { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) },
                    )
                }
            }

            if (state.clockStatus == ClockStatus.CLOCK_SUSPECT) {
                item {
                    WarningBanner(
                        title = "Clock change detected",
                        body = "Date/time changed. Scrollix is using its internal timer.",
                        actionLabel = "Re-sync date tracking",
                        onAction = onOpenSettings,
                    )
                }
            }

            if (!state.notificationsAllowed) {
                item {
                    WarningBanner(
                        title = "Notifications disabled",
                        body = "Enable notifications for 50/80/90/100% warnings, break reminders, and fallback unlock alerts. Alerts will show here meanwhile.",
                        actionLabel = "Notification Settings",
                        onAction = {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                },
                            )
                        },
                    )
                }
            }

            items(state.inAppAlerts, key = { it.id }) { alert ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(alert.title, fontWeight = FontWeight.SemiBold)
                        Text(alert.body, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (alert.isBreakReminder) {
                                OutlinedButton(onClick = { viewModel.snoozeBreakReminder() }) {
                                    Text("Snooze 10m")
                                }
                            }
                            TextButton(onClick = { viewModel.dismissAlert(alert.id) }) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            if (state.trackingGapMinutesToday >= 5L) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Tracking was off for ${state.trackingGapMinutesToday} min today",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (state.observeOnly) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Collecting baseline: day ${state.baselineDayNumber} of 7", fontWeight = FontWeight.Bold)
                            if (state.limitsStartDate.isNotBlank()) {
                                Text("Limits start on ${state.limitsStartDate} (observe-only mode active).")
                            }
                            OutlinedButton(onClick = { showEnforceDialog = true }) {
                                Text("Start enforcing now")
                            }
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Today (${state.effectiveDate})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Total time: ${formatMinutes(state.totalUsedMsToday)}")
                        Text("Total scrolls: ${state.totalScrollsToday} scrolls (approx.)")
                        Text(
                            text = "Time accuracy: ${if (state.usageAccessGranted) "enhanced" else "standard"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (state.keepAliveUnavailable) {
                            Text(
                                text = "Background keep-alive unavailable",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            items(state.appCards, key = { it.packageName }) { card ->
                AppCard(
                    card = card,
                    onUnlockClick = {
                        val nonce = viewModel.createInAppUnlockNonce(card.packageName)
                        onOpenUnlockWithNonce(nonce)
                    },
                )
            }
        }
    }
}

@Composable
private fun WarningBanner(
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            OutlinedButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
internal fun AppCard(
    card: AppDashboardCard,
    onUnlockClick: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(card.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val badge = when {
                    !card.enabled -> "Paused"
                    card.observeOnly -> "Observe-only"
                    card.isLocked -> "Locked"
                    card.unlockMinutesRemaining != null -> "Unlocked (${card.unlockMinutesRemaining}m left)"
                    else -> "Active"
                }
                Text(
                    text = "$badge · ${card.reliability.name}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (card.isLocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }

            val timeLimitMs = (card.timeLimitMin * 60_000L).coerceAtLeast(1L)
            val timeProgress = (card.usedMs.toFloat() / timeLimitMs.toFloat()).coerceIn(0f, 1f)
            Text("Time: ${formatMinutes(card.usedMs)} / ${card.timeLimitMin} min")
            LinearProgressIndicator(progress = { timeProgress }, modifier = Modifier.fillMaxWidth())

            if (card.countingMode == CountingMode.TIME_ONLY) {
                Text("Scroll count: not available for this app", style = MaterialTheme.typography.bodySmall)
            } else {
                val scrollLimit = card.scrollLimit.coerceAtLeast(1)
                val scrollProgress = (card.scrollCount.toFloat() / scrollLimit.toFloat()).coerceIn(0f, 1f)
                Text("Scrolls: ${card.scrollCount} / ${card.scrollLimit} scrolls (approx.)")
                LinearProgressIndicator(progress = { scrollProgress }, modifier = Modifier.fillMaxWidth())
            }

            // Strategy 3: Dashboard Unlock button shown ONLY when derived lock state is locked and not observe-only.
            if (card.isLocked && !card.observeOnly) {
                Button(onClick = onUnlockClick, modifier = Modifier.fillMaxWidth()) {
                    Text("Unlock")
                }
            }
        }
    }
}

private fun formatMinutes(ms: Long): String {
    val totalSec = ms / 1000L
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "${min}m ${sec}s"
}
