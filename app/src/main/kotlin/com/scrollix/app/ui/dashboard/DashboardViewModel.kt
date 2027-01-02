package com.scrollix.app.ui.dashboard

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scrollix.app.ScrollixAccessibilityService
import com.scrollix.app.di.DebugWarningProvider
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.tracking.InAppAlert
import com.scrollix.app.tracking.QuickUsageSnapshot
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.tracking.TrackingLiveState
import com.scrollix.app.tracking.UsageBootstrapHintReader
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.LockRepository
import com.scrollix.core.data.repository.MaintenanceRepository
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.domain.BaselineCalculator
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.LimitEvaluator
import com.scrollix.core.domain.TrackingHealthEvaluator
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.AppNotificationEntry
import com.scrollix.core.model.AppSettings
import com.scrollix.core.model.ClockStatus
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.FlushCheckpoint
import com.scrollix.core.model.LockState
import com.scrollix.core.model.NotificationCategory
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.TrackingHealthState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppDashboardCard(
    val packageName: String,
    val label: String,
    val enabled: Boolean,
    val usedMs: Long,
    val timeLimitMin: Int,
    val scrollCount: Int,
    val scrollLimit: Int,
    val countingMode: CountingMode,
    val reliability: ScrollReliability,
    val isLocked: Boolean,
    val unlockMinutesRemaining: Int?,
    val observeOnly: Boolean,
)

data class DashboardUiState(
    val effectiveDate: String = "",
    val healthState: TrackingHealthState = TrackingHealthState.OK,
    val dualServiceDebugWarning: String? = null,
    val clockStatus: ClockStatus = ClockStatus.NORMAL,
    val notificationsAllowed: Boolean = true,
    val usageAccessGranted: Boolean = false,
    val keepAliveUnavailable: Boolean = false,
    val deviceSecure: Boolean = true,
    val trackingGapMinutesToday: Long = 0L,
    val observeOnly: Boolean = false,
    val baselineDayNumber: Int = 1,
    val limitsStartDate: String = "",
    val totalUsedMsToday: Long = 0L,
    val totalScrollsToday: Int = 0,
    val inAppAlerts: List<InAppAlert> = emptyList(),
    val notifications: List<AppNotificationEntry> = emptyList(),
    val appCards: List<AppDashboardCard> = emptyList(),
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usageRepository: UsageRepository,
    private val lockRepository: LockRepository,
    private val maintenanceRepository: MaintenanceRepository,
    private val settingsDataStore: SettingsDataStore,
    private val trackingEngine: TrackingEngine,
    private val usageBootstrapHintReader: UsageBootstrapHintReader,
    private val notificationHelper: NotificationHelper,
    private val debugWarningProvider: DebugWarningProvider,
    private val wallClock: WallClock,
    private val elapsedClock: ElapsedClock,
    private val bootInfo: BootInfo,
) : ViewModel() {

    private val refreshTick = MutableStateFlow(0)
    private val oneSecondTicker = flow {
        while (true) {
            emit(Unit)
            delay(1_000L)
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val usageForEffectiveDate = trackingEngine.liveState
        .map { live ->
            live.effectiveDate.ifBlank {
                DateKeyUtils.dateKeyFromEpochMillis(wallClock.nowMs(), wallClock.zone())
            }
        }
        .distinctUntilChanged()
        .flatMapLatest { date -> usageRepository.observeUsageForDate(date) }

    init {
        viewModelScope.launch { trackingEngine.refreshSnapshotNow() }
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        trackingEngine.liveState,
        trackingEngine.usageSnapshot,
        usageForEffectiveDate,
        lockRepository.observeLockStates(),
        settingsDataStore.settings,
        usageRepository.observeCheckpoint(),
        settingsDataStore.notificationFeed,
        combine(refreshTick, oneSecondTicker) { tick, _ -> tick },
    ) { values ->
        val live = values[0] as TrackingLiveState
        val snapshot = values[1] as QuickUsageSnapshot
        @Suppress("UNCHECKED_CAST")
        val usages = (values[2] as List<com.scrollix.core.model.DailyUsage>).associateBy { it.packageName }
        @Suppress("UNCHECKED_CAST")
        val locks = (values[3] as List<LockState>).associateBy { it.packageName }
        val settings = values[4] as AppSettings
        val checkpoint = values[5] as FlushCheckpoint?
        @Suppress("UNCHECKED_CAST")
        val persistedFeed = values[6] as List<AppNotificationEntry>

        val effDate = live.effectiveDate.ifBlank {
            DateKeyUtils.dateKeyFromEpochMillis(wallClock.nowMs(), wallClock.zone())
        }
        val nowElapsed = elapsedClock.nowMs()
        val boot = bootInfo.bootCount()
        val zone = wallClock.zone()

        val observeOnly = snapshot.observeOnly
        val baselineDay = if (settings.installDateKey.isNotBlank()) {
            BaselineCalculator.collectingDayNumber(effDate, settings.installDateKey, settings.installTimestampMs, zone)
        } else {
            1
        }
        val limitsStartDate = if (settings.installDateKey.isNotBlank()) {
            BaselineCalculator.baselineEndDate(settings.installDateKey, settings.installTimestampMs, zone)
        } else {
            ""
        }

        val health = TrackingHealthEvaluator.evaluate(
            serviceEnabledInSettings = isRealAccessibilityEnabled(),
            isScreenOff = !trackingEngine.isScreenCurrentlyInteractive(),
            heartbeatElapsedMs = checkpoint?.heartbeatElapsedMs ?: 0L,
            heartbeatBootCount = checkpoint?.lastSeenBootCount ?: -1,
            nowElapsedMs = nowElapsed,
            currentBootCount = boot,
        )

        var totalScrolls = 0
        var totalGapMs = 0L

        val cards = snapshot.apps.map { item ->
            totalGapMs += usages[item.packageName]?.trackingGapMs ?: 0L
            if (item.countingMode != CountingMode.TIME_ONLY) {
                totalScrolls += item.scrollCount
            }
            val rel = settings.perAppReliability[item.packageName]
                ?: AppCatalog.findByPackage(item.packageName)?.defaultReliability
                ?: ScrollReliability.GOOD
            val lockState = locks[item.packageName]
            val extensionGrant = settings.perAppLockExtensions[item.packageName]
            val remUnlock = LimitEvaluator.remainingUnlockMs(
                lockState = lockState,
                nowElapsedMs = nowElapsed,
                currentBootCount = boot,
                extensionGrant = extensionGrant,
                effectiveDate = effDate,
            )
            val unlockMin = remUnlock?.let { ((it + 59_999L) / 60_000L).toInt().coerceAtLeast(1) }

            AppDashboardCard(
                packageName = item.packageName,
                label = item.label,
                enabled = item.enabled,
                usedMs = item.usedMs,
                timeLimitMin = item.timeLimitMin,
                scrollCount = item.scrollCount,
                scrollLimit = item.scrollLimit,
                countingMode = item.countingMode,
                reliability = rel,
                isLocked = item.isLocked,
                unlockMinutesRemaining = unlockMin,
                observeOnly = item.observeOnly,
            )
        }

        val existingIds = persistedFeed.map { it.id }.toSet()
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
        val notifications = (persistedFeed + extraInMemory).sortedByDescending { it.timestampMs }

        DashboardUiState(
            effectiveDate = effDate,
            healthState = health,
            dualServiceDebugWarning = debugWarningProvider.getDualServiceWarning(),
            clockStatus = live.clockStatus,
            notificationsAllowed = notificationHelper.areNotificationsAllowed(),
            usageAccessGranted = usageBootstrapHintReader.hasUsageAccessPermission(),
            keepAliveUnavailable = live.keepAliveUnavailable,
            deviceSecure = DeviceAuthHelper.isDeviceSecure(context),
            trackingGapMinutesToday = totalGapMs / 60_000L,
            observeOnly = observeOnly,
            baselineDayNumber = baselineDay,
            limitsStartDate = limitsStartDate,
            totalUsedMsToday = snapshot.totalUsedMsToday,
            totalScrollsToday = totalScrolls,
            inAppAlerts = live.inAppAlerts,
            notifications = notifications,
            appCards = cards,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), DashboardUiState())

    fun refresh() {
        refreshTick.value += 1
        viewModelScope.launch { trackingEngine.refreshSnapshotNow() }
    }

    fun startEnforcingNow() {
        viewModelScope.launch {
            maintenanceRepository.startEnforcingNow()
            trackingEngine.onLimitsOrSettingsChanged()
        }
    }

    fun createInAppUnlockNonce(packageName: String): String {
        val reason = trackingEngine.usageSnapshot.value.apps
            .firstOrNull { it.packageName == packageName }
            ?.lockReason
            ?: com.scrollix.core.model.LimitTriggerReason.TIME
        return trackingEngine.unlockTokenManager.createToken(packageName, triggerReason = reason).nonce
    }

    fun snoozeBreakReminder() {
        trackingEngine.snoozeBreakReminder()
    }

    fun dismissAlert(id: String) {
        trackingEngine.dismissInAppAlert(id)
    }

    fun clearAllNotifications() {
        trackingEngine.clearAllNotifications()
    }

    private fun isRealAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val expectedShort = ComponentName(context.packageName, ScrollixAccessibilityService::class.java.name).flattenToShortString()
        val expectedFull = ComponentName(context.packageName, ScrollixAccessibilityService::class.java.name).flattenToString()
        return enabled.split(':').any { it.trim() == expectedShort || it.trim() == expectedFull }
    }
}
