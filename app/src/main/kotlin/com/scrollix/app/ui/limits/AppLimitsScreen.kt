package com.scrollix.app.ui.limits

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.SwipeVertical
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.app.ui.components.AppBrandIcon
import com.scrollix.app.ui.components.CircularLimitRing
import com.scrollix.app.ui.components.FocusShieldSticker
import com.scrollix.app.ui.components.ScrollixBrandTopBar
import com.scrollix.app.ui.components.WellDoneSproutSticker
import com.scrollix.app.ui.theme.ScrollixColors
import com.scrollix.core.model.CountingMode
import kotlin.math.max

@Composable
fun AppLimitsScreen(
    viewModel: AppLimitsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val state by viewModel.uiState.collectAsState()
    var editingRow by remember { mutableStateOf<AppLimitRowState?>(null) }

    DisposableEffect(Unit) {
        onDispose { viewModel.onLeaveScreen() }
    }

    val pendingCallback = state.requiresAuthFor
    LaunchedEffect(pendingCallback) {
        if (pendingCallback != null && activity != null) {
            DeviceAuthHelper.authenticate(
                activity = activity,
                title = "Confirm Limit Change",
                subtitle = "Verify your screen lock to relax limits or pause tracking.",
                onSuccess = { pendingCallback() },
                onFailed = {},
                onCancelled = { viewModel.clearAuthRequest() },
                onLockedOut = { viewModel.clearAuthRequest() },
            )
        }
    }

    state.promptAccessibilityForApp?.let { appLabel ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissAccessibilityPrompt() },
            title = { Text("Accessibility Service Required") },
            text = {
                Text("Enable Scrollix in Accessibility Settings so limits and scroll tracking for $appLabel stay active.")
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.dismissAccessibilityPrompt()
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissAccessibilityPrompt() }) { Text("Later") }
            },
        )
    }

    if (state.blockedNoDeviceLock) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissBlocked() },
            title = { Text("Screen Lock Required") },
            text = { Text("Enable a PIN, pattern, password, or biometric lock in Android Settings before raising limits or pausing tracking.") },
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

    editingRow?.let { target ->
        EditLimitDialog(
            row = target,
            onDismiss = { editingRow = null },
            onSave = { newTime, newScroll ->
                editingRow = null
                viewModel.saveLimits(target.app, newTime, newScroll)
            },
        )
    }

    Scaffold(
        containerColor = ScrollixColors.CrispBackground,
        topBar = {
            ScrollixBrandTopBar(
                title = "App Limits",
                subtitle = "Daily Focus Boundaries",
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                val activeCount = state.rows.count { it.app.enabled }
                Card(
                    colors = CardDefaults.cardColors(containerColor = ScrollixColors.MintSoft),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, ScrollixColors.BorderMint),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        FocusShieldSticker(size = 48.dp)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "$activeCount of ${state.rows.size} apps protected",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ScrollixColors.InkDark,
                            )
                            Text(
                                text = if (state.observeOnly) {
                                    "Baseline mode: set your limits now; enforcement starts automatically after baseline."
                                } else {
                                    "Tap Edit Limit on any app card to adjust time and scroll goals."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = ScrollixColors.InkMuted,
                            )
                        }
                    }
                }
            }

            state.statusMessage?.let { msg ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, ScrollixColors.BorderMint),
                        shape = RoundedCornerShape(16.dp),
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
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ScrollixColors.EmeraldPrimary,
                            )
                        }
                    }
                }
            }

            items(state.rows, key = { it.app.packageName }) { row ->
                LimitAppCard(
                    row = row,
                    onToggleEnabled = { enabled -> viewModel.setAppEnabled(row.app, enabled) },
                    onEditClick = { editingRow = row },
                )
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun LimitAppCard(
    row: AppLimitRowState,
    onToggleEnabled: (Boolean) -> Unit,
    onEditClick: () -> Unit,
) {
    val timeLimitMs = (row.app.timeLimitMin * 60_000L).coerceAtLeast(1L)
    val timeProgress = (row.usedMsToday.toFloat() / timeLimitMs.toFloat()).coerceIn(0f, 1f)
    val scrollProgress = if (row.effectiveCountingMode == CountingMode.TIME_ONLY) {
        0f
    } else {
        (row.scrollsToday.toFloat() / row.app.scrollLimit.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    }
    val peakProgress = max(timeProgress, scrollProgress)
    val pctLabel = "${(peakProgress * 100).toInt().coerceIn(0, 100)}%"
    val remainingMin = ((timeLimitMs - row.usedMsToday).coerceAtLeast(0L) / 60_000L)

    val statusText = when {
        !row.app.enabled -> "Paused"
        row.observeOnly -> "Baseline active"
        row.isLocked -> "Limit reached"
        row.unlockMinutesRemaining != null -> "Unlocked · ${row.unlockMinutesRemaining}m left"
        else -> "Time remaining: ${formatCompactMinutes(remainingMin)}"
    }
    val statusColor = when {
        !row.app.enabled -> ScrollixColors.InkMuted
        row.isLocked -> ScrollixColors.AlertRed
        else -> ScrollixColors.EmeraldPrimary
    }
    val statusBg = when {
        !row.app.enabled -> Color(0xFFF1F5F3)
        row.isLocked -> ScrollixColors.AlertSoft
        else -> ScrollixColors.MintSoft
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, if (row.isLocked) Color(0xFFF5C2C2) else ScrollixColors.BorderMint),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppBrandIcon(packageName = row.app.packageName, size = 46.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = row.app.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = ScrollixColors.InkDark,
                    )
                    Surface(
                        color = statusBg,
                        shape = RoundedCornerShape(50),
                    ) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = statusColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
                CircularLimitRing(
                    progress = peakProgress,
                    centerText = pctLabel,
                    size = 50.dp,
                    isAlert = row.isLocked,
                )
                Switch(
                    checked = row.app.enabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = ScrollixColors.EmeraldPrimary,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color(0xFFD0DBD5),
                    ),
                )
            }

            // Daily Time Limit Bar
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Timer,
                            contentDescription = null,
                            tint = ScrollixColors.EmeraldPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Daily Time Limit",
                            style = MaterialTheme.typography.labelMedium,
                            color = ScrollixColors.InkMuted,
                        )
                    }
                    Text(
                        text = "${formatCompactMinutes(row.usedMsToday / 60_000L)} / ${formatCompactMinutes(row.app.timeLimitMin.toLong())}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = ScrollixColors.InkDark,
                    )
                }
                LinearProgressIndicator(
                    progress = { timeProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(50)),
                    color = if (timeProgress >= 1f) ScrollixColors.AlertRed else ScrollixColors.EmeraldPrimary,
                    trackColor = ScrollixColors.MintSoft,
                )
            }

            // Scrolling Limit Bar
            if (row.effectiveCountingMode == CountingMode.TIME_ONLY) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ScrollixColors.MintSurface)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "Time-only mode active for this app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ScrollixColors.InkMuted,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.SwipeVertical,
                                contentDescription = null,
                                tint = ScrollixColors.MintAccent,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Scrolling Limit",
                                style = MaterialTheme.typography.labelMedium,
                                color = ScrollixColors.InkMuted,
                            )
                        }
                        Text(
                            text = "${row.scrollsToday} / Max ${row.app.scrollLimit} scrolls (approx.)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = ScrollixColors.InkDark,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { scrollProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(50)),
                        color = if (scrollProgress >= 1f) ScrollixColors.AlertRed else ScrollixColors.MintAccent,
                        trackColor = ScrollixColors.MintSoft,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(
                    onClick = onEditClick,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, ScrollixColors.EmeraldPrimary),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Edit Limit",
                        modifier = Modifier.size(16.dp),
                        tint = ScrollixColors.EmeraldPrimary,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Edit Limit",
                        color = ScrollixColors.EmeraldPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun EditLimitDialog(
    row: AppLimitRowState,
    onDismiss: () -> Unit,
    onSave: (timeMin: Int, scrollLimit: Int) -> Unit,
) {
    var timeText by remember(row.app.packageName) { mutableStateOf(row.app.timeLimitMin.toString()) }
    var scrollText by remember(row.app.packageName) { mutableStateOf(row.app.scrollLimit.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { AppBrandIcon(packageName = row.app.packageName, size = 44.dp) },
        title = {
            Text(
                text = "${row.app.label} Limits",
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Lowering limits takes effect immediately. Raising a limit requires your screen lock.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ScrollixColors.InkMuted,
                )
                OutlinedTextField(
                    value = timeText,
                    onValueChange = { timeText = it.filter(Char::isDigit) },
                    label = { Text("Daily time limit (minutes)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (row.effectiveCountingMode != CountingMode.TIME_ONLY) {
                    OutlinedTextField(
                        value = scrollText,
                        onValueChange = { scrollText = it.filter(Char::isDigit) },
                        label = { Text("Daily scroll limit (approx.)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val t = timeText.toIntOrNull() ?: row.app.timeLimitMin
                    val s = scrollText.toIntOrNull() ?: row.app.scrollLimit
                    onSave(t, s)
                },
            ) {
                Text("Save Limits")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

private fun formatCompactMinutes(totalMin: Long): String {
    val h = totalMin / 60L
    val m = totalMin % 60L
    return if (h > 0L) "${h}h ${m}m" else "${m}m"
}
