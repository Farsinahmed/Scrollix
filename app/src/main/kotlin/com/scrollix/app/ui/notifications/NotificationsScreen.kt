package com.scrollix.app.ui.notifications

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.tracking.TrackingLiveState
import com.scrollix.app.ui.components.AppBrandIcon
import com.scrollix.app.ui.components.BreakTimeCupSticker
import com.scrollix.app.ui.components.MindfulClockLeafSticker
import com.scrollix.app.ui.components.WellDoneSproutSticker
import com.scrollix.app.ui.theme.ScrollixColors
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppNotificationEntry
import com.scrollix.core.model.NotificationCategory
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class NotificationsViewModel @Inject constructor(
    settingsDataStore: SettingsDataStore,
    private val trackingEngine: TrackingEngine,
    private val wallClock: WallClock,
) : ViewModel() {

    val notifications: StateFlow<List<AppNotificationEntry>> = combine(
        settingsDataStore.notificationFeed,
        trackingEngine.liveState,
    ) { persisted: List<AppNotificationEntry>, live: TrackingLiveState ->
        val existingIds = persisted.map { it.id }.toSet()
        val extraInMemory = live.inAppAlerts
            .filter { it.id !in existingIds }
            .map { alert ->
                AppNotificationEntry(
                    id = alert.id,
                    title = alert.title,
                    body = alert.body,
                    category = if (alert.isBreakReminder) NotificationCategory.BREAK_REMINDER else NotificationCategory.USAGE_WARNING,
                    timestampMs = wallClock.nowMs(),
                    isBreakReminder = alert.isBreakReminder,
                )
            }
        (persisted + extraInMemory).sortedByDescending { it.timestampMs }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    fun snoozeBreakReminder() {
        trackingEngine.snoozeBreakReminder()
    }

    fun dismissNotification(id: String) {
        trackingEngine.dismissInAppAlert(id)
    }

    fun clearAllNotifications() {
        trackingEngine.clearAllNotifications()
    }
}

@Composable
fun NotificationsScreen(
    onBack: () -> Unit,
    viewModel: NotificationsViewModel = hiltViewModel(),
) {
    val notifications by viewModel.notifications.collectAsState()
    NotificationsPageContent(
        notifications = notifications,
        onBack = onBack,
        onSnoozeBreak = { viewModel.snoozeBreakReminder() },
        onDismiss = { id -> viewModel.dismissNotification(id) },
        onClearAll = { viewModel.clearAllNotifications() },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotificationsPageContent(
    notifications: List<AppNotificationEntry>,
    onBack: () -> Unit,
    onSnoozeBreak: () -> Unit,
    onDismiss: (String) -> Unit,
    onClearAll: () -> Unit,
) {
    Scaffold(
        containerColor = ScrollixColors.CrispBackground,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ScrollixColors.CrispBackground,
                    titleContentColor = ScrollixColors.InkDark,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = ScrollixColors.InkDark,
                        )
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Notifications",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = ScrollixColors.InkDark,
                        )
                        if (notifications.isNotEmpty()) {
                            Surface(
                                color = ScrollixColors.MintSoft,
                                shape = RoundedCornerShape(50),
                            ) {
                                Text(
                                    text = "${notifications.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = ScrollixColors.EmeraldPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (notifications.isNotEmpty()) {
                        TextButton(onClick = onClearAll) {
                            Text("Clear all")
                        }
                    }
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
            if (notifications.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                        border = BorderStroke(1.dp, ScrollixColors.BorderMint),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MindfulClockLeafSticker(size = 56.dp)
                            Text(
                                text = "No notifications yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ScrollixColors.InkDark,
                            )
                            Text(
                                text = "Incoming usage warnings, break reminders, and lock alerts appear here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ScrollixColors.InkMuted,
                            )
                        }
                    }
                }
            } else {
                items(notifications, key = { it.id }) { entry ->
                    NotificationPageItemCard(
                        entry = entry,
                        onSnoozeBreak = onSnoozeBreak,
                        onDismiss = { onDismiss(entry.id) },
                    )
                }
                item { Spacer(modifier = Modifier.height(8.dp)) }
            }
        }
    }
}

@Composable
private fun NotificationPageItemCard(
    entry: AppNotificationEntry,
    onSnoozeBreak: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isAlertCategory = entry.category == NotificationCategory.LIMIT_LOCKED
    val cardBg = if (isAlertCategory) ScrollixColors.AlertSoft else Color.White
    val borderColor = if (isAlertCategory) Color(0xFFF5C2C2) else ScrollixColors.BorderMint
    val categoryLabel = when (entry.category) {
        NotificationCategory.USAGE_WARNING -> "Usage Warning"
        NotificationCategory.BREAK_REMINDER -> "Break Reminder"
        NotificationCategory.LIMIT_LOCKED -> "App Locked"
        NotificationCategory.WEEKLY_REPORT -> "Weekly Report"
    }
    val categoryFg = if (isAlertCategory) ScrollixColors.AlertRed else ScrollixColors.EmeraldPrimary
    val categoryBg = if (isAlertCategory) Color.White else ScrollixColors.MintSoft

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!entry.packageName.isNullOrBlank()) {
                AppBrandIcon(packageName = entry.packageName!!, size = 40.dp)
            } else if (entry.isBreakReminder) {
                BreakTimeCupSticker(size = 40.dp)
            } else {
                WellDoneSproutSticker(size = 40.dp)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(color = categoryBg, shape = RoundedCornerShape(50)) {
                        Text(
                            text = categoryLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = categoryFg,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = formatNotificationTime(entry.timestampMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = ScrollixColors.InkMuted,
                    )
                }
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = ScrollixColors.InkDark,
                )
                Text(
                    text = entry.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = ScrollixColors.InkMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (entry.isBreakReminder) {
                        OutlinedButton(onClick = onSnoozeBreak) {
                            Text("Snooze 10m")
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Dismiss")
                    }
                }
            }
        }
    }
}

private fun formatNotificationTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    return runCatching {
        Instant.ofEpochMilli(timestampMs)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))
    }.getOrDefault("")
}
