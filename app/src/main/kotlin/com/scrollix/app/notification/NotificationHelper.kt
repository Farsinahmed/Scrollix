package com.scrollix.app.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.scrollix.app.MainActivity
import com.scrollix.app.service.TrackingForegroundService
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppNotificationEntry
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.NotificationCategory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NotificationHelper {
    private val context: Context
    private val settingsDataStore: SettingsDataStore?
    private val wallClock: WallClock?

    @Inject
    constructor(
        @ApplicationContext context: Context,
        settingsDataStore: SettingsDataStore,
        wallClock: WallClock,
    ) {
        this.context = context
        this.settingsDataStore = settingsDataStore
        this.wallClock = wallClock
    }

    constructor(context: Context) {
        this.context = context
        this.settingsDataStore = null
        this.wallClock = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager by lazy { context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager }

    fun ensureChannels() {
        val channels = listOf(
            NotificationChannel(CHANNEL_SERVICE, "Background Tracking", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Low-priority persistent notification while Scrollix tracking keep-alive is active."
            },
            NotificationChannel(CHANNEL_WARNINGS, "Usage Warnings", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Heads-up alerts at 50%, 80%, 90%, and 100% of daily app limits."
                enableVibration(true)
            },
            NotificationChannel(CHANNEL_BREAK, "Scroll Break Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Heads-up reminders after continuous scrolling."
                enableVibration(true)
            },
            NotificationChannel(CHANNEL_REPORT, "Weekly Digital Report", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Sunday summary of time saved, scrolls avoided, and focus hours."
            },
            NotificationChannel(CHANNEL_UNLOCK, "Unlock", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Fallback notification to open the Scrollix unlock screen."
                enableVibration(true)
            },
        )
        manager.createNotificationChannels(channels)
    }

    fun areNotificationsAllowed(): Boolean {
        val postGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return postGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun buildServiceNotification(): Notification {
        ensureChannels()
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Scrollix active")
            .setContentText("Tracking short-video limits offline")
            .setOngoing(true)
            .setContentIntent(dashboardPendingIntent())
            .build()
    }

    fun postUsageWarning(packageName: String, appLabel: String, thresholdPct: Int) {
        if (!areNotificationsAllowed()) return
        ensureChannels()
        val notification = NotificationCompat.Builder(context, CHANNEL_WARNINGS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("$appLabel limit at $thresholdPct%")
            .setContentText("You've already completed $thresholdPct% of your $appLabel limit.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(dashboardPendingIntent())
            .build()
        manager.notify(ID_WARNING_BASE + (packageName.hashCode() and 0x0FFF) + thresholdPct, notification)
    }

    fun postBreakReminder(packageName: String, appLabel: String) {
        if (!areNotificationsAllowed()) return
        ensureChannels()
        val snoozeIntent = Intent(context, TrackingForegroundService::class.java).apply {
            action = TrackingForegroundService.ACTION_SNOOZE_BREAK
        }
        val snoozePendingIntent = PendingIntent.getService(
            context,
            REQUEST_SNOOZE_BREAK,
            snoozeIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_BREAK)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Take a short break")
            .setContentText("You've been scrolling $appLabel continuously for 15 minutes.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(dashboardPendingIntent())
            .addAction(0, "Snooze 10m", snoozePendingIntent)
            .build()
        manager.notify(ID_BREAK_REMINDER, notification)
    }

    fun postWeeklyReportNotification() {
        val store = settingsDataStore
        val nowMs = wallClock?.nowMs() ?: System.currentTimeMillis()
        if (store != null) {
            val zone = wallClock?.zone() ?: java.time.ZoneId.systemDefault()
            val dateKey = DateKeyUtils.dateKeyFromEpochMillis(nowMs, zone)
            scope.launch {
                store.recordNotification(
                    AppNotificationEntry(
                        id = "weekly_$dateKey",
                        title = "Weekly digital report ready",
                        body = "View your time saved, scrolls avoided, and focus hours in Weekly Report.",
                        packageName = null,
                        category = NotificationCategory.WEEKLY_REPORT,
                        timestampMs = nowMs,
                    ),
                )
            }
        }
        if (!areNotificationsAllowed()) return
        ensureChannels()
        val notification = NotificationCompat.Builder(context, CHANNEL_REPORT)
            .setSmallIcon(android.R.drawable.ic_menu_today)
            .setContentTitle("Weekly digital report ready")
            .setContentText("Tap to view your screen time saved and focus hours.")
            .setAutoCancel(true)
            .setContentIntent(dashboardPendingIntent())
            .build()
        manager.notify(ID_WEEKLY_REPORT, notification)
    }

    fun postUnlockFallbackNotification(appLabel: String, unlockPendingIntent: PendingIntent) {
        if (!areNotificationsAllowed()) return
        ensureChannels()
        val notification = NotificationCompat.Builder(context, CHANNEL_UNLOCK)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Unlock $appLabel")
            .setContentText("Tap to authenticate and set your intention.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(unlockPendingIntent)
            .addAction(0, "Unlock $appLabel", unlockPendingIntent)
            .build()
        manager.notify(ID_UNLOCK_FALLBACK, notification)
    }

    fun cancelUnlockNotification() {
        manager.cancel(ID_UNLOCK_FALLBACK)
    }

    private fun dashboardPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_DASHBOARD,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        const val CHANNEL_SERVICE = "scrollix_service"
        const val CHANNEL_WARNINGS = "scrollix_warnings_v2"
        const val CHANNEL_BREAK = "scrollix_break_v2"
        const val CHANNEL_REPORT = "scrollix_report"
        const val CHANNEL_UNLOCK = "scrollix_unlock_v2"

        const val ID_SERVICE = 1001
        const val ID_WEEKLY_REPORT = 1002
        const val ID_BREAK_REMINDER = 1003
        const val ID_UNLOCK_FALLBACK = 1004
        private const val ID_WARNING_BASE = 2000

        private const val REQUEST_DASHBOARD = 10
        private const val REQUEST_SNOOZE_BREAK = 11
    }
}
