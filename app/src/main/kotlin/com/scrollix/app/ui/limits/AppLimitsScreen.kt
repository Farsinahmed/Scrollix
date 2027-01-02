package com.scrollix.app.ui.limits

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwipeVertical
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import com.scrollix.app.tracking.LaunchableAppInfo
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.app.ui.components.AppBrandIcon
import com.scrollix.app.ui.components.CircularLimitRing
import com.scrollix.app.ui.components.FocusShieldSticker
import com.scrollix.app.ui.components.ScrollixBrandTopBar
import com.scrollix.app.ui.components.WellDoneSproutSticker
import com.scrollix.app.ui.theme.ScrollixColors
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.TrackedApp
import kotlin.math.max

@Composable
fun AppLimitsScreen(
    viewModel: AppLimitsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val state by viewModel.uiState.collectAsState()
    var editingRow by remember { mutableStateOf<AppLimitRowState?>(null) }
    var showAppPicker by remember { mutableStateOf(false) }
    var pendingAddApp by remember { mutableStateOf<LaunchableAppInfo?>(null) }
    var removingApp by remember { mutableStateOf<TrackedApp?>(null) }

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

    if (showAppPicker) {
        AddAppPickerDialog(
            installedApps = state.installedApps,
            loading = state.loadingInstalledApps,
            trackedPackages = state.rows.map { it.app.packageName }.toSet(),
            onDismiss = { showAppPicker = false },
            onSelectApp = { selected ->
                showAppPicker = false
                pendingAddApp = selected
            },
        )
    }

    pendingAddApp?.let { selected ->
        val builtIn = AppCatalog.isSupported(selected.packageName)
        val defaults = AppCatalog.findByPackage(selected.packageName)
        ConfigureLimitsDialog(
            packageName = selected.packageName,
            label = selected.label,
            isBuiltIn = builtIn,
            initialRestrictTime = true,
            initialTimeMin = defaults?.defaultTimeLimitMin ?: 30,
            initialRestrictScrolls = builtIn,
            initialScrollLimit = defaults?.defaultScrollLimit ?: 150,
            forceTimeOnlyNote = false,
            confirmLabel = "Add App",
            onDismiss = { pendingAddApp = null },
            onSave = { restrictTime, newTime, restrictScrolls, newScroll ->
                pendingAddApp = null
                viewModel.addCustomApp(selected, restrictTime, newTime, restrictScrolls, newScroll)
            },
        )
    }

    removingApp?.let { target ->
        AlertDialog(
            onDismissRequest = { removingApp = null },
            title = { Text("Remove ${target.label}?") },
            text = {
                Text("Scrollix will stop tracking and enforcing limits on ${target.label}. Confirming removal requires your screen lock.")
            },
            confirmButton = {
                Button(onClick = {
                    removingApp = null
                    viewModel.removeCustomApp(target)
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { removingApp = null }) { Text("Cancel") }
            },
        )
    }

    editingRow?.let { target ->
        val forcedTimeOnly = target.isBuiltIn &&
            target.app.scrollLimit > 0 &&
            target.effectiveCountingMode == CountingMode.TIME_ONLY
        ConfigureLimitsDialog(
            packageName = target.app.packageName,
            label = target.app.label,
            isBuiltIn = target.isBuiltIn,
            initialRestrictTime = target.app.timeLimitMin > 0,
            initialTimeMin = if (target.app.timeLimitMin > 0) target.app.timeLimitMin else 30,
            initialRestrictScrolls = target.app.scrollLimit > 0,
            initialScrollLimit = if (target.app.scrollLimit > 0) target.app.scrollLimit else 150,
            forceTimeOnlyNote = forcedTimeOnly,
            confirmLabel = "Save Limits",
            onDismiss = { editingRow = null },
            onSave = { restrictTime, newTime, restrictScrolls, newScroll ->
                editingRow = null
                viewModel.saveLimits(target.app, restrictTime, newTime, restrictScrolls, newScroll)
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
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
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
                                        "Edit limits on any card or add another app from your phone."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ScrollixColors.InkMuted,
                                )
                            }
                        }
                        Button(
                            onClick = {
                                viewModel.loadInstalledApps()
                                showAppPicker = true
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Add App", fontWeight = FontWeight.SemiBold)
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
                    onRemoveClick = { removingApp = row.app },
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
    onRemoveClick: (() -> Unit)? = null,
) {
    val hasTimeLimit = row.app.timeLimitMin > 0
    val hasScrollLimit = row.app.scrollLimit > 0 && row.effectiveCountingMode != CountingMode.TIME_ONLY
    val timeLimitMs = (row.app.timeLimitMin * 60_000L).coerceAtLeast(1L)
    val timeProgress = if (hasTimeLimit) (row.usedMsToday.toFloat() / timeLimitMs.toFloat()).coerceIn(0f, 1f) else 0f
    val scrollProgress = if (hasScrollLimit) {
        (row.scrollsToday.toFloat() / row.app.scrollLimit.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val peakProgress = max(timeProgress, scrollProgress)
    val pctLabel = "${(peakProgress * 100).toInt().coerceIn(0, 100)}%"
    val remainingMin = ((timeLimitMs - row.usedMsToday).coerceAtLeast(0L) / 60_000L)

    val statusText = when {
        !row.app.enabled -> "Paused"
        row.observeOnly -> "Baseline active"
        row.isLocked -> "Limit reached"
        row.unlockMinutesRemaining != null -> "Unlocked · ${row.unlockMinutesRemaining}m left"
        hasTimeLimit -> "Time remaining: ${formatCompactMinutes(remainingMin)}"
        else -> "Scroll limit active"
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
                        text = if (hasTimeLimit) {
                            "${formatCompactMinutes(row.usedMsToday / 60_000L)} / ${formatCompactMinutes(row.app.timeLimitMin.toLong())}"
                        } else {
                            "${formatCompactMinutes(row.usedMsToday / 60_000L)} (No time limit)"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = ScrollixColors.InkDark,
                    )
                }
                if (hasTimeLimit) {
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
            }

            // Scrolling Limit Bar
            if (!hasScrollLimit) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ScrollixColors.MintSurface)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = if (row.app.scrollLimit <= 0) "Scroll restriction off (time-only)." else "Time-only mode active for this app.",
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
                                text = if (row.isBuiltIn) "Scrolling Limit" else "General Swipe Limit",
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
                    if (!row.isBuiltIn) {
                        Text(
                            text = "Counts general vertical swipes in this app.",
                            style = MaterialTheme.typography.labelSmall,
                            color = ScrollixColors.InkMuted,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (onRemoveClick != null) {
                    TextButton(onClick = onRemoveClick) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Remove App",
                            modifier = Modifier.size(16.dp),
                            tint = ScrollixColors.AlertRed,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Remove",
                            color = ScrollixColors.AlertRed,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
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
private fun AddAppPickerDialog(
    installedApps: List<LaunchableAppInfo>,
    loading: Boolean,
    trackedPackages: Set<String>,
    onDismiss: () -> Unit,
    onSelectApp: (LaunchableAppInfo) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(installedApps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) installedApps else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Choose an App", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search installed apps") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else if (filtered.isEmpty()) {
                    Text(
                        text = "No matching launchable apps found.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ScrollixColors.InkMuted,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(filtered, key = { it.packageName }) { item ->
                            val alreadyAdded = item.packageName in trackedPackages
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (alreadyAdded) ScrollixColors.MintSurface else Color.White,
                                border = BorderStroke(1.dp, ScrollixColors.BorderMint),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !alreadyAdded) { onSelectApp(item) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    AppBrandIcon(packageName = item.packageName, size = 36.dp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = item.packageName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ScrollixColors.InkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (alreadyAdded) {
                                        Text(
                                            text = "Added",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ScrollixColors.EmeraldPrimary,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun ConfigureLimitsDialog(
    packageName: String,
    label: String,
    isBuiltIn: Boolean,
    initialRestrictTime: Boolean,
    initialTimeMin: Int,
    initialRestrictScrolls: Boolean,
    initialScrollLimit: Int,
    forceTimeOnlyNote: Boolean,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onSave: (restrictTime: Boolean, timeMin: Int, restrictScrolls: Boolean, scrollLimit: Int) -> Unit,
) {
    var restrictTime by remember(packageName) { mutableStateOf(initialRestrictTime) }
    var restrictScrolls by remember(packageName) { mutableStateOf(initialRestrictScrolls) }
    var timeText by remember(packageName) { mutableStateOf(initialTimeMin.toString()) }
    var scrollText by remember(packageName) { mutableStateOf(initialScrollLimit.toString()) }

    val hasValidSelection = restrictTime || restrictScrolls

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { AppBrandIcon(packageName = packageName, size = 44.dp) },
        title = {
            Text(
                text = "$label Limits",
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!isBuiltIn) {
                    Text(
                        text = "Scroll counting for other apps counts general vertical swipes (not restricted to Reels or Shorts).",
                        style = MaterialTheme.typography.bodySmall,
                        color = ScrollixColors.EmeraldPrimary,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = restrictTime,
                        onCheckedChange = { restrictTime = it },
                    )
                    Text(
                        text = "Restrict time",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (restrictTime) {
                    OutlinedTextField(
                        value = timeText,
                        onValueChange = { timeText = it.filter(Char::isDigit) },
                        label = { Text("Daily time limit (minutes)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = restrictScrolls,
                        onCheckedChange = { restrictScrolls = it },
                    )
                    Text(
                        text = "Restrict scrolls",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (restrictScrolls) {
                    OutlinedTextField(
                        value = scrollText,
                        onValueChange = { scrollText = it.filter(Char::isDigit) },
                        label = { Text(if (isBuiltIn) "Daily scroll limit (approx.)" else "Daily general swipe limit (approx.)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (forceTimeOnlyNote) {
                    Text(
                        text = "Calibration currently uses time-only mode for this app.",
                        style = MaterialTheme.typography.labelSmall,
                        color = ScrollixColors.InkMuted,
                    )
                }
                if (!hasValidSelection) {
                    Text(
                        text = "Select at least one restriction: time or scrolls.",
                        style = MaterialTheme.typography.labelSmall,
                        color = ScrollixColors.AlertRed,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = hasValidSelection,
                onClick = {
                    val t = timeText.toIntOrNull()?.coerceAtLeast(1) ?: initialTimeMin.coerceAtLeast(1)
                    val s = scrollText.toIntOrNull()?.coerceAtLeast(1) ?: initialScrollLimit.coerceAtLeast(1)
                    onSave(restrictTime, t, restrictScrolls, s)
                },
            ) {
                Text(confirmLabel)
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
