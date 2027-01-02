package com.scrollix.app.ui.dashboard

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scrollix.app.ui.components.AppBrandIcon
import com.scrollix.app.ui.components.CircularLimitRing
import com.scrollix.app.ui.components.MindfulClockLeafSticker
import com.scrollix.app.ui.components.ScrollixBrandTopBar
import com.scrollix.app.ui.components.WellDoneSproutSticker
import com.scrollix.app.ui.theme.ScrollixColors
import com.scrollix.core.model.ClockStatus
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.TrackingHealthState
import kotlin.math.max

@Composable
fun DashboardScreen(
    onOpenUnlockWithNonce: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotifications: () -> Unit = {},
    viewModel: DashboardViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsState()
    var showEnforceDialog by remember { mutableStateOf(false) }
    var showAccessibilityPrompt by remember { mutableStateOf(false) }
    var showDeviceLockPrompt by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showAccessibilityPrompt) {
        AlertDialog(
            onDismissRequest = { showAccessibilityPrompt = false },
            title = { Text("Accessibility Service Required") },
            text = {
                Text("Scrollix needs Accessibility permission to detect scrolling and enforce active app limits.")
            },
            confirmButton = {
                Button(onClick = {
                    showAccessibilityPrompt = false
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = { showAccessibilityPrompt = false }) { Text("Not now") }
            },
        )
    }

    if (showDeviceLockPrompt) {
        AlertDialog(
            onDismissRequest = { showDeviceLockPrompt = false },
            title = { Text("Screen Lock Required") },
            text = {
                Text("Unlocking locked apps uses your phone PIN, pattern, password, or biometric. Set one in Android Security Settings first.")
            },
            confirmButton = {
                Button(onClick = {
                    showDeviceLockPrompt = false
                    context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                }) { Text("Security Settings") }
            },
            dismissButton = {
                TextButton(onClick = { showDeviceLockPrompt = false }) { Text("Cancel") }
            },
        )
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
                        if (state.healthState == TrackingHealthState.SERVICE_DISABLED) {
                            showAccessibilityPrompt = true
                        }
                    },
                ) { Text("Start enforcing") }
            },
            dismissButton = {
                TextButton(onClick = { showEnforceDialog = false }) { Text("Cancel") }
            },
        )
    }

    Scaffold(
        containerColor = ScrollixColors.CrispBackground,
        topBar = {
            ScrollixBrandTopBar(
                title = "Scrollix",
                subtitle = if (state.observeOnly) "Baseline Observation" else "Focus Guard Active",
                actions = {
                    DashboardNotificationBellButton(
                        count = state.notifications.size,
                        onClick = onOpenNotifications,
                    )
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.healthState == TrackingHealthState.SERVICE_DISABLED) {
                item {
                    WarningBanner(
                        title = "Accessibility service is off",
                        body = "Scrollix cannot detect usage or block locked apps while Accessibility permission is turned off.",
                        actionLabel = "Enable Accessibility",
                        onAction = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    )
                }
            } else if (state.healthState == TrackingHealthState.SERVICE_NOT_RUNNING) {
                item {
                    WarningBanner(
                        title = "Background service paused",
                        body = "Android battery optimization may have stopped Scrollix. Set battery usage to Unrestricted.",
                        actionLabel = "Battery Settings",
                        onAction = { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
                    )
                }
            }

            if (!state.deviceSecure) {
                item {
                    WarningBanner(
                        title = "Phone screen lock is off",
                        body = "Set a PIN, pattern, or password so unlocking extensions always requires your phone lock.",
                        actionLabel = "Security Settings",
                        onAction = { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) },
                    )
                }
            }

            if (!state.notificationsAllowed) {
                item {
                    WarningBanner(
                        title = "Notifications are turned off",
                        body = "Allow notifications so usage warnings and break reminders can alert you.",
                        actionLabel = "Notification Settings",
                        onAction = {
                            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                            } else {
                                Intent(Settings.ACTION_SETTINGS)
                            }
                            context.startActivity(intent)
                        },
                    )
                }
            }

            if (state.keepAliveUnavailable && state.healthState == TrackingHealthState.OK) {
                item {
                    WarningBanner(
                        title = "Background keep-alive restricted",
                        body = "Set battery optimization to Unrestricted so Scrollix stays running.",
                        actionLabel = "Battery Settings",
                        onAction = { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
                    )
                }
            }

            if (!state.usageAccessGranted) {
                item {
                    WarningBanner(
                        title = "Usage Access is off",
                        body = "Re-enable Usage Access for higher time-tracking accuracy across app switches and restarts.",
                        actionLabel = "Usage Access Settings",
                        onAction = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                    )
                }
            }

            state.dualServiceDebugWarning?.let { warningText ->
                item {
                    WarningBanner(
                        title = "Debug Service Conflict",
                        body = warningText,
                        actionLabel = "Accessibility Settings",
                        onAction = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    )
                }
            }

            if (state.clockStatus == ClockStatus.CLOCK_SUSPECT) {
                item {
                    WarningBanner(
                        title = "Clock change detected",
                        body = "Date or time changed. Scrollix is using its internal timer.",
                        actionLabel = "Re-sync date tracking",
                        onAction = onOpenSettings,
                    )
                }
            }

            if (state.trackingGapMinutesToday >= 5L) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, ScrollixColors.BorderMint),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Tracking was paused for ${state.trackingGapMinutesToday} min today",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ScrollixColors.InkMuted,
                        )
                    }
                }
            }

            if (state.observeOnly) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = ScrollixColors.MintSoft),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, ScrollixColors.BorderMint),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            MindfulClockLeafSticker(size = 46.dp)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Collecting baseline: day ${state.baselineDayNumber} of 7",
                                    fontWeight = FontWeight.Bold,
                                    color = ScrollixColors.InkDark,
                                )
                                if (state.limitsStartDate.isNotBlank()) {
                                    Text(
                                        text = "Limits start on ${state.limitsStartDate} (observe-only mode active).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ScrollixColors.InkMuted,
                                    )
                                }
                                OutlinedButton(onClick = { showEnforceDialog = true }) {
                                    Text("Start enforcing now")
                                }
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    border = BorderStroke(1.dp, ScrollixColors.BorderMint),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        WellDoneSproutSticker(size = 50.dp)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Today (${state.effectiveDate})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ScrollixColors.InkDark,
                            )
                            Text(
                                text = "Total time: ${formatMinutes(state.totalUsedMsToday)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ScrollixColors.InkDark,
                            )
                            Text(
                                text = "Total scrolls: ${state.totalScrollsToday} scrolls (approx.)",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ScrollixColors.InkMuted,
                            )
                            Text(
                                text = if (state.usageAccessGranted) "Enhanced usage accuracy active" else "Standard usage tracking",
                                style = MaterialTheme.typography.labelSmall,
                                color = ScrollixColors.EmeraldPrimary,
                            )
                        }
                    }
                }
            }

            items(state.appCards, key = { it.packageName }) { card ->
                AppCard(
                    card = card,
                    onUnlockClick = {
                        if (!state.deviceSecure) {
                            showDeviceLockPrompt = true
                        } else {
                            val nonce = viewModel.createInAppUnlockNonce(card.packageName)
                            onOpenUnlockWithNonce(nonce)
                        }
                    },
                )
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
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
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
    val hasTimeLimit = card.timeLimitMin > 0
    val timeLimitMs = (card.timeLimitMin * 60_000L).coerceAtLeast(1L)
    val timeProgress = if (hasTimeLimit) (card.usedMs.toFloat() / timeLimitMs.toFloat()).coerceIn(0f, 1f) else 0f
    val hasScrollLimit = card.countingMode != CountingMode.TIME_ONLY && card.scrollLimit > 0
    val scrollProgress = if (hasScrollLimit) {
        (card.scrollCount.toFloat() / card.scrollLimit.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val peakProgress = max(timeProgress, scrollProgress)

    val badge = when {
        !card.enabled -> "Paused"
        card.observeOnly -> "Observe-only"
        card.isLocked -> "Locked"
        card.unlockMinutesRemaining != null -> "Unlocked (${card.unlockMinutesRemaining}m left)"
        else -> "Active"
    }
    val badgeColor = if (card.isLocked) ScrollixColors.AlertRed else ScrollixColors.EmeraldPrimary
    val badgeBg = if (card.isLocked) ScrollixColors.AlertSoft else ScrollixColors.MintSoft

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, if (card.isLocked) Color(0xFFF5C2C2) else ScrollixColors.BorderMint),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppBrandIcon(packageName = card.packageName, size = 42.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = card.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = ScrollixColors.InkDark,
                    )
                    Surface(color = badgeBg, shape = RoundedCornerShape(50)) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                        )
                    }
                }
                CircularLimitRing(
                    progress = peakProgress,
                    centerText = "${(peakProgress * 100).toInt().coerceIn(0, 100)}%",
                    size = 46.dp,
                    isAlert = card.isLocked,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (hasTimeLimit) {
                        "Time: ${formatMinutes(card.usedMs)} / ${card.timeLimitMin} min"
                    } else {
                        "Time: ${formatMinutes(card.usedMs)} (No limit)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = ScrollixColors.InkDark,
                )
                if (hasTimeLimit) {
                    LinearProgressIndicator(
                        progress = { timeProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(50)),
                        color = if (timeProgress >= 1f) ScrollixColors.AlertRed else ScrollixColors.EmeraldPrimary,
                        trackColor = ScrollixColors.MintSoft,
                    )
                }
            }

            if (!hasScrollLimit) {
                Text(
                    text = if (card.scrollLimit <= 0) "Scroll limit: off (time-only)" else "Scroll count: not available for this app",
                    style = MaterialTheme.typography.bodySmall,
                    color = ScrollixColors.InkMuted,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Scrolls: ${card.scrollCount} / ${card.scrollLimit} scrolls (approx.)",
                        style = MaterialTheme.typography.bodySmall,
                        color = ScrollixColors.InkDark,
                    )
                    LinearProgressIndicator(
                        progress = { scrollProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(50)),
                        color = if (scrollProgress >= 1f) ScrollixColors.AlertRed else ScrollixColors.MintAccent,
                        trackColor = ScrollixColors.MintSoft,
                    )
                }
            }

            // Strategy 3: Dashboard Unlock button shown ONLY when derived lock state is locked and not observe-only.
            if (card.isLocked && !card.observeOnly) {
                Button(
                    onClick = onUnlockClick,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Unlock")
                }
            }
        }
    }
}

@Composable
internal fun DashboardNotificationBellButton(
    count: Int,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier.padding(end = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = ScrollixColors.MintSoft,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, ScrollixColors.BorderMint),
        ) {
            IconButton(
                onClick = onClick,
                modifier = Modifier
                    .size(44.dp)
                    .testTag("dashboard_bell_button"),
            ) {
                BadgedBox(
                    badge = {
                        if (count > 0) {
                            Badge(
                                containerColor = ScrollixColors.EmeraldPrimary,
                                contentColor = Color.White,
                            ) {
                                Text(
                                    text = if (count > 99) "99+" else "$count",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Default.Notifications,
                        contentDescription = "Notifications",
                        tint = ScrollixColors.EmeraldPrimary,
                    )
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
