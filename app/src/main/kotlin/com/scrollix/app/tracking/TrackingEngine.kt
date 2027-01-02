package com.scrollix.app.tracking

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.scrollix.app.diagnostics.AccessibilityEventDebugLogger
import com.scrollix.app.diagnostics.NoOpAccessibilityEventDebugLogger
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.LockRepository
import com.scrollix.core.data.repository.MaintenanceRepository
import com.scrollix.core.data.repository.PendingFlushUsage
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.domain.BaselineCalculator
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.CalibrationClassifier
import com.scrollix.core.domain.ClockGuard
import com.scrollix.core.domain.ClockGuardState
import com.scrollix.core.domain.EffectiveUsageCalculator
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.ForegroundWindowStateMachine
import com.scrollix.core.domain.LimitEvaluator
import com.scrollix.core.domain.ScrollBurstDetector
import com.scrollix.core.domain.ScrollSessionTracker
import com.scrollix.core.domain.TrackingGapCalculator
import com.scrollix.core.domain.UnlockToken
import com.scrollix.core.domain.UnlockTokenManager
import com.scrollix.core.domain.WallClock
import com.scrollix.core.domain.WarningThresholdEvaluator
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.AppNotificationEntry
import com.scrollix.core.model.ClockStatus
import com.scrollix.core.model.NotificationCategory
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.FlushCheckpoint
import com.scrollix.core.model.LimitTriggerReason
import com.scrollix.core.model.LockExtensionGrant
import com.scrollix.core.model.LockState
import com.scrollix.core.model.ScrollDirection
import com.scrollix.core.model.ScrollDirectionClassifier
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.ScrollSample
import com.scrollix.core.model.ScrollSession
import com.scrollix.core.model.ScrollThresholdConfig
import com.scrollix.core.model.TrackedApp
import com.scrollix.core.model.WebBrowserCatalog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class ForegroundSessionLog(
    val packageName: String,
    val startWallMs: Long,
    val endWallMs: Long,
    val durationMs: Long,
    val reason: String,
)

data class EventDiagnosticsSnapshot(
    val packageName: String? = null,
    val active: Boolean = false,
    val windowStateEvents: Int = 0,
    val scrollEvents: Int = 0,
    val verticalSamples: Int = 0,
    val horizontalSamples: Int = 0,
    val diagonalSamples: Int = 0,
    val unknownSamples: Int = 0,
    val minAbsDy: Int? = null,
    val maxAbsDy: Int? = null,
)

data class InAppAlert(
    val id: String,
    val title: String,
    val body: String,
    val isBreakReminder: Boolean = false,
)

data class QuickUsageAppItem(
    val packageName: String,
    val label: String,
    val enabled: Boolean,
    val usedMs: Long,
    val timeLimitMin: Int,
    val scrollCount: Int,
    val scrollLimit: Int,
    val countingMode: CountingMode,
    val isLocked: Boolean,
    val observeOnly: Boolean,
    val lockReason: LimitTriggerReason? = null,
    val unlockedUntilScrolls: Int? = null,
)

data class QuickUsageSnapshot(
    val observeOnly: Boolean,
    val totalUsedMsToday: Long,
    val apps: List<QuickUsageAppItem>,
)

data class TrackingLiveState(
    val serviceConnected: Boolean = false,
    val isScreenInteractive: Boolean = true,
    val scrollEventsEnabled: Boolean = false,
    val deliveredScrollEventsPerMin: Int = 0,
    val keepAliveUnavailable: Boolean = false,
    val clockStatus: ClockStatus = ClockStatus.NORMAL,
    val effectiveDate: String = "",
    val activeSupportedPackage: String? = null,
    val liveSegmentStartElapsed: Long = 0L,
    val liveScrollCounts: Map<String, Int> = emptyMap(),
    val lockedPackages: Set<String> = emptySet(),
    val inAppAlerts: List<InAppAlert> = emptyList(),
    val diagnostics: EventDiagnosticsSnapshot = EventDiagnosticsSnapshot(),
)

interface TrackingHost {
    fun setScrollEvents(enabled: Boolean)
    fun setBrowserContentEvents(enabled: Boolean) {}
    fun performHomeAction(): Boolean = false
    fun isOverlayVisible(): Boolean = false
    fun currentActiveWindowPackage(): String? = null
    fun showFocusOverlay(packageName: String, triggerReason: LimitTriggerReason = LimitTriggerReason.TIME)
    fun hideFocusOverlay()
    fun onForegroundPackageChanged(packageName: String, isNeutral: Boolean)
    fun postUsageWarningNotification(packageName: String, label: String, thresholdPct: Int)
    fun postBreakReminderNotification(packageName: String, label: String)
}

@Singleton
class TrackingEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usageRepository: UsageRepository,
    private val lockRepository: LockRepository,
    private val maintenanceRepository: MaintenanceRepository,
    private val settingsDataStore: SettingsDataStore,
    private val bootstrapHintReader: UsageBootstrapHintReader,
    private val wallClock: WallClock,
    private val elapsedClock: ElapsedClock,
    private val bootInfo: BootInfo,
    private val debugEventLogger: AccessibilityEventDebugLogger = NoOpAccessibilityEventDebugLogger,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engineMutex = Mutex()
    private val stateMachine = ForegroundWindowStateMachine()
    private val burstDetectors = ConcurrentHashMap<String, ScrollBurstDetector>().apply {
        AppCatalog.defaultApps.forEach { put(it.packageName, ScrollBurstDetector()) }
    }
    @Volatile
    private var trackedAppsByPackage: Map<String, TrackedApp> = AppCatalog.defaultApps.associate { cfg ->
        cfg.packageName to TrackedApp(
            packageName = cfg.packageName,
            label = cfg.displayName,
            timeLimitMin = cfg.defaultTimeLimitMin,
            scrollLimit = cfg.defaultScrollLimit,
            enabled = true,
        )
    }
    private val sessionTracker = ScrollSessionTracker()
    private val warningEvaluator = WarningThresholdEvaluator()
    private val clockGuard = ClockGuard(wallClock, elapsedClock, bootInfo)
    val unlockTokenManager = UnlockTokenManager(elapsedClock)

    private val _liveState = MutableStateFlow(TrackingLiveState())
    val liveState: StateFlow<TrackingLiveState> = _liveState.asStateFlow()

    private val _usageSnapshot = MutableStateFlow(
        QuickUsageSnapshot(observeOnly = false, totalUsedMsToday = 0L, apps = emptyList()),
    )
    val usageSnapshot: StateFlow<QuickUsageSnapshot> = _usageSnapshot.asStateFlow()

    fun nowElapsedMs(): Long = elapsedClock.nowMs()

    private val deliveredTimestamps = ArrayDeque<Long>()
    private val pendingMsByDatePkg = mutableMapOf<Pair<String, String>, Long>()
    private val pendingScrollsByDatePkg = mutableMapOf<Pair<String, String>, Int>()
    private val pendingGapMsByDatePkg = mutableMapOf<Pair<String, String>, Long>()
    private val pendingClosedSessions = mutableListOf<ScrollSession>()
    private val sawUnknownByPkg = mutableMapOf<String, Boolean>()
    private val recentSessionLogs = ArrayDeque<ForegroundSessionLog>()

    private var host: TrackingHost? = null
    private var receiverRegistered = false
    private var isScreenInteractive = true
    private var activeHomeLockOverlayPkg: String? = null
    private var lastBounceHomeElapsedMs: Long = Long.MIN_VALUE
    private var returnLaunchBrowserPkg: String? = null
    private var currentSegmentPackage: String? = null
    private var currentSegmentStartElapsed: Long = 0L
    private var currentSegmentDateKey: String = ""
    private var currentSegmentSessionStartWallMs: Long = 0L
    private var currentSegmentSessionStartElapsed: Long = 0L
    private var lastClockGuardState: ClockGuardState? = null
    private var lastMaintenanceDate: String? = null
    private var firstFlushAfterStart = true

    private var flushLoopJob: Job? = null
    private var exitConfirmJob: Job? = null
    private var limitTimerJob: Job? = null
    private var limitTimerTargetElapsedMs: Long = Long.MIN_VALUE
    private var unlockExpiryJob: Job? = null
    private var unlockExpiryTargetElapsedMs: Long = Long.MIN_VALUE
    private var pendingDismissJob: Job? = null
    private var maintenanceJob: Job? = null
    private var warningKeysRestored = false

    private val runtimeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> scope.launch { handleScreenOff() }
                Intent.ACTION_USER_PRESENT -> scope.launch { handleUserPresent() }
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                -> scope.launch { handleClockChanged() }
            }
        }
    }

    fun onHostConnected(trackingHost: TrackingHost) {
        scope.launch { onHostConnectedSuspend(trackingHost) }
    }

    internal suspend fun onHostConnectedSuspend(trackingHost: TrackingHost, startLoop: Boolean = true) {
        engineMutex.withLock {
            host = trackingHost
            registerReceiversIfNeeded()
            isScreenInteractive = isDeviceInteractiveAndUnlocked()
            initializeClockAndRestartGap()

            val res = stateMachine.enterUnknown()
            trackingHost.setScrollEvents(isScreenInteractive && res.scrollEventsEnabled)
            _liveState.update {
                it.copy(
                    serviceConnected = true,
                    isScreenInteractive = isScreenInteractive,
                    scrollEventsEnabled = isScreenInteractive && res.scrollEventsEnabled,
                )
            }

            if (isScreenInteractive) {
                val hint = resolveBootstrapHintWithActiveWindowFallback()
                val resolved = stateMachine.applyBootstrapHint(hint)
                applyStateMachineTransition(resolved)
            } else {
                val eval = evaluateClockLocked()
                evaluateLimitsAndTimersLocked(eval.effectiveDate, triggerOverlayAndTimers = false)
            }

            if (startLoop) startFlushLoop()
        }
    }

    fun isPackageTracked(packageName: String?): Boolean =
        packageName != null && packageName in trackedAppsByPackage

    fun getTrackedPackageSet(): Set<String> = trackedAppsByPackage.keys.toSet()

    fun resolveAppLabel(packageName: String): String =
        trackedAppsByPackage[packageName]?.label
            ?: AppCatalog.findByPackage(packageName)?.displayName
            ?: packageName

    private fun resolveBootstrapHintWithActiveWindowFallback(): com.scrollix.core.model.BootstrapHint {
        val tracked = getTrackedPackageSet()
        val usageHint = bootstrapHintReader.readBootstrapHint(tracked)
        if (usageHint !is com.scrollix.core.model.BootstrapHint.None) return usageHint
        val activePkg = host?.currentActiveWindowPackage() ?: return com.scrollix.core.model.BootstrapHint.None
        return if (activePkg in tracked) {
            com.scrollix.core.model.BootstrapHint.Supported(activePkg)
        } else {
            com.scrollix.core.model.BootstrapHint.None
        }
    }

    private suspend fun refreshTrackedAppsLocked() {
        val apps = usageRepository.getTrackedApps()
        val newMap = apps.associateBy { it.packageName }
        val removed = trackedAppsByPackage.keys - newMap.keys
        trackedAppsByPackage = newMap
        stateMachine.updateTrackedPackages(trackedAppsByPackage.keys)
        if (removed.isNotEmpty()) {
            removed.forEach { pkg ->
                burstDetectors.remove(pkg)
                if (activeHomeLockOverlayPkg == pkg) {
                    activeHomeLockOverlayPkg = null
                    host?.hideFocusOverlay()
                }
                if (currentSegmentPackage == pkg) {
                    closeCurrentSegmentLocked(elapsedClock.nowMs(), reason = "app_removed")
                }
            }
            if (stateMachine.currentSupportedPackage() in removed) {
                stateMachine.enterUnknown()
                host?.setScrollEvents(isScreenInteractive)
                host?.setBrowserContentEvents(false)
            }
        }
    }

    suspend fun sanitizeStoredUsageTotalsIfNeeded() {
        engineMutex.withLock {
            settingsDataStore.ensureInstallInitialized(wallClock.nowMs(), wallClock.zone())
            val eval = evaluateClockLocked()
            sanitizeWronglyStoredTotalsIfNeededLocked(eval.effectiveDate)
        }
    }

    fun getRecentSessionLogs(): List<ForegroundSessionLog> = recentSessionLogs.toList()

    fun onHostDisconnected() {
        scope.launch { onHostDisconnectedSuspend() }
    }

    internal suspend fun onHostDisconnectedSuspend() {
        pendingDismissJob?.join()
        maintenanceJob?.join()
        engineMutex.withLock {
            cancelAllTimers()
            closeCurrentSegmentLocked(elapsedClock.nowMs(), reason = "service_disconnected")
            flushInternal(closeOpenSegment = true)
            unregisterReceiversIfNeeded()
            host?.hideFocusOverlay()
            host = null
            _liveState.update { it.copy(serviceConnected = false, scrollEventsEnabled = false) }
        }
    }

    fun onHostInterruptOrDestroy() {
        scope.launch {
            engineMutex.withLock {
                flushInternal(closeOpenSegment = true)
            }
        }
    }

    fun setKeepAliveUnavailable(unavailable: Boolean) {
        _liveState.update { it.copy(keepAliveUnavailable = unavailable) }
    }

    fun onMainActivityForeground() {
        pendingDismissJob = scope.launch { onMainActivityForegroundSuspend() }
    }

    internal suspend fun onMainActivityForegroundSuspend() {
        engineMutex.withLock {
            exitConfirmJob?.cancel()
            limitTimerJob?.cancel()
            unlockExpiryJob?.cancel()
            returnLaunchBrowserPkg = stateMachine.activeBrowserPackage
            activeHomeLockOverlayPkg = null
            lastBounceHomeElapsedMs = Long.MIN_VALUE
            closeCurrentSegmentLocked(elapsedClock.nowMs(), reason = "scrollix_foreground")
            stateMachine.enterUnknown()
            host?.setScrollEvents(isScreenInteractive)
            host?.setBrowserContentEvents(false)
            host?.hideFocusOverlay()
            flushInternal(closeOpenSegment = true, triggerReconcile = false)
        }
    }

    fun onLockPopupDismissedToHome() {
        pendingDismissJob = scope.launch { onLockPopupDismissedToHomeSuspend() }
    }

    internal suspend fun onLockPopupDismissedToHomeSuspend() {
        engineMutex.withLock {
            limitTimerJob?.cancel()
            unlockExpiryJob?.cancel()
            activeHomeLockOverlayPkg = null
            lastBounceHomeElapsedMs = Long.MIN_VALUE
            returnLaunchBrowserPkg = null
            closeCurrentSegmentLocked(elapsedClock.nowMs(), reason = "lock_back_to_home")
            stateMachine.enterUnknown()
            host?.setScrollEvents(isScreenInteractive)
            host?.setBrowserContentEvents(false)
            host?.hideFocusOverlay()
            flushInternal(closeOpenSegment = true, triggerReconcile = false)
        }
    }

    fun resolveReturnLaunchPackage(lockedPackage: String): String =
        returnLaunchBrowserPkg ?: stateMachine.activeBrowserPackage ?: lockedPackage

    suspend fun getCurrentScrollCount(pkg: String): Int = engineMutex.withLock {
        val effDate = evaluateClockLocked().effectiveDate
        val stored = usageRepository.getUsageForDate(effDate).firstOrNull { it.packageName == pkg }?.scrollCount ?: 0
        val pending = pendingScrollsByDatePkg[effDate to pkg] ?: 0
        stored + pending
    }

    suspend fun onExtensionGranted(pkg: String) {
        engineMutex.withLock {
            activeHomeLockOverlayPkg = null
            lastBounceHomeElapsedMs = Long.MIN_VALUE
            returnLaunchBrowserPkg = null
            burstDetectors[pkg]?.reset()
            refreshTrackedAppsLocked()
            val eval = evaluateClockLocked()
            evaluateLimitsAndTimersLocked(
                effectiveDate = eval.effectiveDate,
                triggerOverlayAndTimers = currentSegmentPackage != null && isScreenInteractive,
            )
        }
    }

    suspend fun refreshSnapshotNow() {
        engineMutex.withLock {
            refreshTrackedAppsLocked()
            val eval = evaluateClockLocked()
            evaluateLimitsAndTimersLocked(
                effectiveDate = eval.effectiveDate,
                triggerOverlayAndTimers = currentSegmentPackage != null && isScreenInteractive,
            )
        }
    }

    fun isScreenCurrentlyInteractive(): Boolean = isScreenInteractive

    fun canDropScrollEventImmediately(packageName: String?): Boolean {
        if (packageName == null) return true
        val isSupportedNative = packageName in trackedAppsByPackage
        val isBrowser = WebBrowserCatalog.isBrowser(packageName)
        if (!isSupportedNative && !isBrowser) return true
        return when (val s = stateMachine.state) {
            ForegroundWindowStateMachine.State.Unknown -> false
            is ForegroundWindowStateMachine.State.Known -> {
                if (isBrowser) {
                    !(stateMachine.activeBrowserPackage == packageName && stateMachine.currentSupportedPackage() != null)
                } else {
                    s.packageName != packageName
                }
            }
        }
    }

    fun needsBrowserProbeOnScroll(packageName: String?): Boolean =
        packageName != null &&
            WebBrowserCatalog.isBrowser(packageName) &&
            stateMachine.state == ForegroundWindowStateMachine.State.Unknown

    fun onWindowStateChanged(
        packageName: String,
        activeImePackage: String?,
        elapsedMs: Long,
        resolvedWebTargetPackage: String? = null,
    ) {
        scope.launch { onWindowStateChangedSuspend(packageName, activeImePackage, elapsedMs, resolvedWebTargetPackage) }
    }

    internal suspend fun onWindowStateChangedSuspend(
        packageName: String,
        activeImePackage: String?,
        elapsedMs: Long,
        resolvedWebTargetPackage: String? = null,
    ) {
        engineMutex.withLock {
            if (packageName == context.packageName && !com.scrollix.app.overlay.MainActivityForegroundTracker.isMainActivityForeground) {
                return@withLock
            }
            recordDiagWindowEvent(packageName)
            if (!ensureInteractiveRecoveredIfUnlockedLocked()) return@withLock

            val isNeutral = com.scrollix.core.model.NeutralWindowConfig.isNeutralPackage(packageName, activeImePackage)
            if (packageName != context.packageName && !isNeutral && com.scrollix.app.overlay.MainActivityForegroundTracker.isMainActivityForeground) {
                com.scrollix.app.overlay.MainActivityForegroundTracker.setForeground(false)
            }

            val quickResolved = stateMachine.resolveAttributedPackage(packageName)
            if (activeHomeLockOverlayPkg != null &&
                quickResolved == activeHomeLockOverlayPkg &&
                (elapsedMs - lastBounceHomeElapsedMs) < LOCK_BOUNCE_COOLDOWN_MS &&
                host?.isOverlayVisible() == true
            ) {
                return@withLock
            }

            val transition = stateMachine.onWindowStateChanged(
                packageName = packageName,
                activeImePackage = activeImePackage,
                nowElapsed = elapsedMs,
                resolvedWebTargetPackage = resolvedWebTargetPackage,
            )
            val attributedForOverlay = stateMachine.resolveAttributedPackage(packageName)
            host?.onForegroundPackageChanged(attributedForOverlay, isNeutral)

            applyStateMachineTransition(transition)

            if (stateMachine.hasPendingExit()) {
                scheduleExitConfirmation()
            } else {
                exitConfirmJob?.cancel()
            }
        }
    }

    fun onBrowserUrlResolved(browserPackage: String, resolvedWebTargetPackage: String?) {
        scope.launch { onBrowserUrlResolvedSuspend(browserPackage, resolvedWebTargetPackage) }
    }

    fun onBrowserUrlAndScrollSample(
        browserPackage: String,
        resolvedWebTargetPackage: String?,
        sample: ScrollSample,
        isShortFormSurface: Boolean = true,
    ) {
        scope.launch {
            onBrowserUrlResolvedSuspend(browserPackage, resolvedWebTargetPackage)
            onScrollSampleSuspend(sample, isShortFormSurface = isShortFormSurface)
        }
    }

    internal suspend fun onBrowserUrlResolvedSuspend(browserPackage: String, resolvedWebTargetPackage: String?) {
        engineMutex.withLock {
            if (!ensureInteractiveRecoveredIfUnlockedLocked()) return@withLock
            if (resolvedWebTargetPackage == null) {
                activeHomeLockOverlayPkg = null
            }
            val transition = stateMachine.onBrowserUrlTargetChanged(browserPackage, resolvedWebTargetPackage)
            applyStateMachineTransition(transition)
        }
    }

    fun onScrollSample(
        sample: ScrollSample,
        isShortFormSurface: Boolean = true,
    ) {
        scope.launch { onScrollSampleSuspend(sample, isShortFormSurface = isShortFormSurface) }
    }

    internal suspend fun onScrollSampleSuspend(
        sample: ScrollSample,
        bypassForegroundFilter: Boolean = false,
        isShortFormSurface: Boolean = true,
    ) {
        engineMutex.withLock {
            if (!ensureInteractiveRecoveredIfUnlockedLocked()) {
                debugEventLogger.logScrollDecision(sample, isShortFormSurface, null, counted = false, reason = "screen_not_interactive")
                return@withLock
            }
            recordDeliveredScroll(sample.elapsedMs)

            if (!bypassForegroundFilter) {
                val transition = stateMachine.onScrollEventPackage(sample.packageName)
                if (transition.resolvedFromUnknown) {
                    applyStateMachineTransition(transition)
                }
                if (!transition.countThisScroll) {
                    debugEventLogger.logScrollDecision(sample, isShortFormSurface, null, counted = false, reason = "foreground_mismatch")
                    return@withLock
                }
            }

            if (!isShortFormSurface) {
                val resolvedNonShortPkg = stateMachine.resolveAttributedPackage(sample.packageName)
                burstDetectors[resolvedNonShortPkg]?.reset()
                debugEventLogger.logScrollDecision(sample, isShortFormSurface, null, counted = false, reason = "non_short_form_surface")
                Log.i(
                    SESSION_LOG_TAG,
                    "scroll_ignored app=${sample.packageName} reason=non_short_form_surface dx=${sample.dx} dy=${sample.dy}",
                )
                return@withLock
            }

            val resolvedPkg = stateMachine.resolveAttributedPackage(sample.packageName)
            if (resolvedPkg in _liveState.value.lockedPackages) {
                debugEventLogger.logScrollDecision(sample, isShortFormSurface, null, counted = false, reason = "app_locked")
                return@withLock
            }
            val effectiveSample = if (resolvedPkg == sample.packageName) sample else sample.copy(packageName = resolvedPkg)

            val settings = settingsDataStore.current()
            val cfg = buildConfigForApp(effectiveSample.packageName, settings)
            val direction = ScrollDirectionClassifier.classify(effectiveSample.dx, effectiveSample.dy, cfg.minVerticalDeltaPx)
            recordDiagScrollSample(effectiveSample.packageName, direction, effectiveSample.dy)

            val detector = burstDetectors.getOrPut(effectiveSample.packageName) { ScrollBurstDetector() }
            val result = detector.onSample(effectiveSample, cfg)
            if (result.usedUnknownDirection) {
                sawUnknownByPkg[effectiveSample.packageName] = true
            }

            val eval = evaluateClockLocked()
            val effDate = eval.effectiveDate

            if (result.countedScrolls > 0) {
                val key = effDate to effectiveSample.packageName
                pendingScrollsByDatePkg[key] = (pendingScrollsByDatePkg[key] ?: 0) + result.countedScrolls
                updateLiveScrollState()

                val breakIntervalMs = settings.breakReminderMin * 60_000L
                val gapThresholdMs = settings.breakGapSeconds * 1_000L
                val sessTick = sessionTracker.onActivity(
                    packageName = effectiveSample.packageName,
                    dateKey = effDate,
                    nowWallTs = wallClock.nowMs(),
                    nowElapsedMs = effectiveSample.elapsedMs,
                    countedScrolls = result.countedScrolls,
                    gapThresholdMs = gapThresholdMs,
                    breakIntervalMs = breakIntervalMs,
                )
                sessTick.closedSession?.let { pendingClosedSessions.add(it) }
                if (sessTick.triggerBreakReminder) {
                    triggerBreakReminder(effectiveSample.packageName, settings.breakSnoozeMin)
                }
                val storedScrolls = usageRepository.getUsageForDate(effDate)
                    .firstOrNull { it.packageName == effectiveSample.packageName }?.scrollCount ?: 0
                val newTotalScrolls = storedScrolls + (pendingScrollsByDatePkg[key] ?: 0)
                val extGrant = settings.perAppLockExtensions[effectiveSample.packageName]
                val extSuffix = if (extGrant?.unlockedUntilScrolls != null &&
                    extGrant.dateKey == effDate &&
                    extGrant.bootCount == bootInfo.bootCount()
                ) {
                    val base = extGrant.extensionBaselineScrolls ?: 0
                    val extTotal = (extGrant.unlockedUntilScrolls!! - base).coerceAtLeast(1)
                    val extUsed = (newTotalScrolls - base).coerceAtLeast(0)
                    " ext=${extUsed}/${extTotal}"
                } else {
                    ""
                }
                Log.i(
                    SESSION_LOG_TAG,
                    "scroll_counted app=${effectiveSample.packageName} dx=${sample.dx} dy=${sample.dy} dir=${result.direction} gapMs=${result.gapSinceLastEventMs} total=$newTotalScrolls$extSuffix",
                )
                debugEventLogger.logScrollDecision(
                    sample = sample,
                    shortForm = isShortFormSurface,
                    direction = result.direction,
                    counted = true,
                    reason = "counted",
                    total = newTotalScrolls,
                )
                // Persist immediately so Flow/LiveData UI observers update without waiting for the periodic flush.
                flushInternal(closeOpenSegment = false, triggerReconcile = false)
            } else {
                Log.i(
                    SESSION_LOG_TAG,
                    "scroll_ignored app=${effectiveSample.packageName} reason=${result.dropReason ?: "filtered"} dx=${sample.dx} dy=${sample.dy} dir=${result.direction} gapMs=${result.gapSinceLastEventMs}",
                )
                debugEventLogger.logScrollDecision(
                    sample = sample,
                    shortForm = isShortFormSurface,
                    direction = result.direction,
                    counted = false,
                    reason = result.dropReason ?: "filtered",
                )
            }
        }
    }

    fun onLimitsOrSettingsChanged() {
        scope.launch {
            engineMutex.withLock {
                refreshTrackedAppsLocked()
                val eval = evaluateClockLocked()
                evaluateLimitsAndTimersLocked(eval.effectiveDate)
            }
        }
    }

    fun onDataDeleted() {
        scope.launch {
            engineMutex.withLock {
                warningEvaluator.clear()
                warningKeysRestored = false
                _liveState.update { it.copy(inAppAlerts = emptyList()) }
                refreshTrackedAppsLocked()
                val eval = evaluateClockLocked()
                evaluateLimitsAndTimersLocked(eval.effectiveDate)
            }
        }
    }

    suspend fun getQuickUsageSnapshot(): QuickUsageSnapshot = engineMutex.withLock {
        val eval = evaluateClockLocked()
        evaluateLimitsAndTimersLocked(
            effectiveDate = eval.effectiveDate,
            triggerOverlayAndTimers = currentSegmentPackage != null && isScreenInteractive,
        )
        _usageSnapshot.value
    }

    fun snoozeBreakReminder(snoozeMin: Int = 10) {
        scope.launch {
            engineMutex.withLock {
                sessionTracker.snoozeBreak(elapsedClock.nowMs(), snoozeMin)
                dismissInAppAlertSuspend("break")
            }
        }
    }

    fun dismissInAppAlert(idPrefix: String) {
        _liveState.update { state ->
            state.copy(inAppAlerts = state.inAppAlerts.filterNot { it.id.startsWith(idPrefix) })
        }
        scope.launch {
            settingsDataStore.dismissNotification(idPrefix)
        }
    }

    internal suspend fun dismissInAppAlertSuspend(idPrefix: String) {
        _liveState.update { state ->
            state.copy(inAppAlerts = state.inAppAlerts.filterNot { it.id.startsWith(idPrefix) })
        }
        settingsDataStore.dismissNotification(idPrefix)
    }

    fun clearAllNotifications() {
        _liveState.update { it.copy(inAppAlerts = emptyList()) }
        scope.launch {
            settingsDataStore.clearNotifications()
        }
    }

    internal suspend fun clearAllNotificationsSuspend() {
        _liveState.update { it.copy(inAppAlerts = emptyList()) }
        settingsDataStore.clearNotifications()
    }

    fun startEventDiagnostics(packageName: String) {
        _liveState.update {
            it.copy(diagnostics = EventDiagnosticsSnapshot(packageName = packageName, active = true))
        }
    }

    fun stopEventDiagnostics() {
        _liveState.update {
            it.copy(diagnostics = it.diagnostics.copy(active = false))
        }
    }

    fun simulateScrollBurst(packageName: String, count: Int) {
        val base = elapsedClock.nowMs()
        scope.launch {
            for (i in 0 until count) {
                onScrollSampleSuspend(
                    ScrollSample(packageName, base + i * 500L, dx = 0, dy = 120),
                    bypassForegroundFilter = true,
                )
            }
        }
    }

    suspend fun flushNow() {
        engineMutex.withLock {
            flushInternal(closeOpenSegment = false)
        }
    }

    internal suspend fun handleScreenOff() {
        engineMutex.withLock {
            stopTrackingForScreenOffOrLockLocked(reason = "screen_off")
        }
    }

    private suspend fun stopTrackingForScreenOffOrLockLocked(reason: String) {
        isScreenInteractive = false
        activeHomeLockOverlayPkg = null
        lastBounceHomeElapsedMs = Long.MIN_VALUE
        exitConfirmJob?.cancel()
        limitTimerJob?.cancel()
        unlockExpiryJob?.cancel()
        val transition = stateMachine.onScreenOff()
        burstDetectors.values.forEach { it.reset() }
        host?.setScrollEvents(false)
        host?.setBrowserContentEvents(false)
        host?.hideFocusOverlay()
        closeCurrentSegmentLocked(elapsedClock.nowMs(), reason = reason)
        flushInternal(closeOpenSegment = true)
        val eval = evaluateClockLocked()
        val lockedSet = computeLockedPackagesLocked(eval.effectiveDate)
        lockRepository.syncScreenOnLockedIntervals(lockedSet, isScreenInteractive = false, wallClock.nowMs(), wallClock.zone())
        if (transition.endedSupportedPackage != null) {
            _liveState.update {
                it.copy(
                    isScreenInteractive = false,
                    activeSupportedPackage = null,
                    liveSegmentStartElapsed = 0L,
                    scrollEventsEnabled = false,
                )
            }
        } else {
            _liveState.update { it.copy(isScreenInteractive = false, liveSegmentStartElapsed = 0L) }
        }
    }

    internal suspend fun handleUserPresent() {
        engineMutex.withLock {
            if (!isDeviceInteractiveAndUnlocked()) return@withLock
            resumeInteractiveAfterUnlockLocked(applyBootstrap = true)
        }
    }

    private suspend fun ensureInteractiveRecoveredIfUnlockedLocked(): Boolean {
        if (!isDeviceInteractiveAndUnlocked()) {
            if (isScreenInteractive || currentSegmentPackage != null) {
                stopTrackingForScreenOffOrLockLocked(reason = "device_locked_or_screen_off")
            }
            return false
        }
        if (!isScreenInteractive) {
            resumeInteractiveAfterUnlockLocked(applyBootstrap = false)
        }
        return true
    }

    private suspend fun resumeInteractiveAfterUnlockLocked(applyBootstrap: Boolean) {
        isScreenInteractive = true
        _liveState.update { it.copy(isScreenInteractive = true) }
        val res = stateMachine.enterUnknown()
        host?.setScrollEvents(res.scrollEventsEnabled)
        if (applyBootstrap) {
            val hint = resolveBootstrapHintWithActiveWindowFallback()
            val resolved = stateMachine.applyBootstrapHint(hint)
            applyStateMachineTransition(resolved)
        }
        val eval = evaluateClockLocked()
        evaluateLimitsAndTimersLocked(eval.effectiveDate)
    }

    internal suspend fun handleClockChanged() {
        engineMutex.withLock {
            val eval = evaluateClockLocked()
            evaluateLimitsAndTimersLocked(eval.effectiveDate)
        }
    }

    private suspend fun applyStateMachineTransition(transition: ForegroundWindowStateMachine.TransitionResult) {
        host?.setScrollEvents(transition.scrollEventsEnabled)
        val needContentMonitoring = transition.browserContentEventsEnabled ||
            transition.activeSupportedPackage == AppCatalog.YOUTUBE_PACKAGE
        host?.setBrowserContentEvents(needContentMonitoring)
        val nowElapsed = elapsedClock.nowMs()
        val eval = evaluateClockLocked()

        val ended = transition.endedSupportedPackage
        if (ended != null) {
            burstDetectors[ended]?.reset()
            closeCurrentSegmentLocked(nowElapsed, reason = "app_exit")
            flushInternal(closeOpenSegment = true)
            if (activeHomeLockOverlayPkg != ended) {
                host?.hideFocusOverlay()
            }
        }

        val active = transition.activeSupportedPackage
        if (active != null && active != currentSegmentPackage) {
            if (currentSegmentPackage != null) {
                burstDetectors[currentSegmentPackage]?.reset()
                closeCurrentSegmentLocked(nowElapsed, reason = "app_switch")
            }
            startNewSegmentLocked(active, nowElapsed, eval.effectiveDate)
        } else if (active == null) {
            closeCurrentSegmentLocked(nowElapsed, reason = "inactive")
        }

        _liveState.update {
            it.copy(
                scrollEventsEnabled = transition.scrollEventsEnabled,
                activeSupportedPackage = active,
                liveSegmentStartElapsed = if (active != null) currentSegmentStartElapsed else 0L,
            )
        }
        evaluateLimitsAndTimersLocked(eval.effectiveDate)
    }

    private fun startNewSegmentLocked(pkg: String, nowElapsed: Long, effectiveDate: String) {
        val nowWall = wallClock.nowMs()
        currentSegmentPackage = pkg
        currentSegmentStartElapsed = nowElapsed
        currentSegmentDateKey = effectiveDate
        currentSegmentSessionStartWallMs = nowWall
        currentSegmentSessionStartElapsed = nowElapsed
        Log.i(SESSION_LOG_TAG, "session_start app=$pkg start=${formatWallTime(nowWall)}")
    }

    private suspend fun initializeClockAndRestartGap() {
        val nowWall = wallClock.nowMs()
        val nowElapsed = elapsedClock.nowMs()
        val zone = wallClock.zone()
        settingsDataStore.ensureInstallInitialized(nowWall, zone)
        if (settingsDataStore.consumeDefaultAppsSeedNeeded()) {
            usageRepository.seedTrackedAppsIfNeeded()
        }
        refreshTrackedAppsLocked()

        val storedCp = usageRepository.getCheckpoint()
        lastClockGuardState = storedCp?.let {
            ClockGuardState(
                lastSeenWallMs = it.lastSeenWallMs,
                lastSeenElapsedMs = it.lastSeenElapsedMs,
                lastSeenDate = it.lastSeenDate,
                lastSeenBootCount = it.lastSeenBootCount,
                status = if (it.clockSuspect) ClockStatus.CLOCK_SUSPECT else ClockStatus.NORMAL,
                maintenanceSkipReason = it.lastMaintenanceSkipReason,
            )
        }
        val sentKeys = settingsDataStore.sentWarningKeys
        val eval = evaluateClockLocked()
        lastMaintenanceDate = eval.effectiveDate
        sanitizeWronglyStoredTotalsIfNeededLocked(eval.effectiveDate)

        if (firstFlushAfterStart && storedCp != null) {
            firstFlushAfterStart = false
            val gap = TrackingGapCalculator.evaluateRestartGap(storedCp, nowWall, nowElapsed, bootInfo.bootCount())
            if (gap.discardOpenSession) {
                sessionTracker.discardOpenSession()
            }
            val pkg = storedCp.openSessionPackage
            if (pkg != null && gap.trackingGapMsToAdd > 0L) {
                val key = eval.effectiveDate to pkg
                pendingGapMsByDatePkg[key] = (pendingGapMsByDatePkg[key] ?: 0L) + gap.trackingGapMsToAdd
                flushInternal(closeOpenSegment = false)
            }
        } else {
            firstFlushAfterStart = false
        }
    }

    private suspend fun flushInternal(
        closeOpenSegment: Boolean,
        triggerReconcile: Boolean = true,
    ) {
        val nowElapsed = elapsedClock.nowMs()
        val eval = evaluateClockLocked()
        val effDate = eval.effectiveDate

        val activePkg = currentSegmentPackage
        if (activePkg != null) {
            val segDate = currentSegmentDateKey.ifBlank { effDate }
            val wasAlreadyLocked = activePkg in _liveState.value.lockedPackages
            val deltaMs = if (wasAlreadyLocked) 0L else (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
            if (deltaMs > 0L) {
                val key = segDate to activePkg
                pendingMsByDatePkg[key] = (pendingMsByDatePkg[key] ?: 0L) + deltaMs
            }
            if (closeOpenSegment) {
                sessionTracker.closeSession(wallClock.nowMs())?.let { pendingClosedSessions.add(it) }
                currentSegmentPackage = null
                currentSegmentStartElapsed = 0L
                currentSegmentDateKey = ""
                currentSegmentSessionStartWallMs = 0L
                currentSegmentSessionStartElapsed = 0L
            } else {
                currentSegmentStartElapsed = nowElapsed
                currentSegmentDateKey = effDate
            }
        }

        val allKeys = (pendingMsByDatePkg.keys + pendingScrollsByDatePkg.keys + pendingGapMsByDatePkg.keys).toSet()
        val pendingUsages = allKeys.map { (date, pkg) ->
            PendingFlushUsage(
                date = date,
                packageName = pkg,
                deltaA11yMs = pendingMsByDatePkg[date to pkg] ?: 0L,
                deltaScrolls = pendingScrollsByDatePkg[date to pkg] ?: 0,
                deltaGapMs = pendingGapMsByDatePkg[date to pkg] ?: 0L,
            )
        }

        val checkpoint = FlushCheckpoint(
            lastSeenWallMs = eval.updatedState.lastSeenWallMs,
            lastSeenElapsedMs = eval.updatedState.lastSeenElapsedMs,
            lastSeenDate = eval.updatedState.lastSeenDate,
            lastSeenBootCount = eval.updatedState.lastSeenBootCount,
            heartbeatElapsedMs = nowElapsed,
            openSessionPackage = if (closeOpenSegment) null else sessionTracker.snapshotOpenPackage(),
            openSessionStartTs = if (closeOpenSegment) 0L else sessionTracker.snapshotStartWallTs(),
            openSessionStartElapsed = if (closeOpenSegment) 0L else sessionTracker.snapshotStartElapsedMs(),
            openSessionScrolls = if (closeOpenSegment) 0 else sessionTracker.snapshotScrolls(),
            clockSuspect = eval.status == ClockStatus.CLOCK_SUSPECT,
            lastMaintenanceSkipReason = eval.skipReason,
        )

        usageRepository.flushAtomic(
            usages = pendingUsages,
            closedSessions = pendingClosedSessions.toList(),
            checkpoint = checkpoint,
        )

        pendingMsByDatePkg.clear()
        pendingScrollsByDatePkg.clear()
        pendingGapMsByDatePkg.clear()
        pendingClosedSessions.clear()
        _liveState.update {
            it.copy(
                liveSegmentStartElapsed = if (currentSegmentPackage != null) currentSegmentStartElapsed else 0L,
                liveScrollCounts = emptyMap(),
            )
        }

        if (lastMaintenanceDate != null && lastMaintenanceDate != effDate) {
            lastMaintenanceDate = effDate
            lockRepository.clearAllLockStates()
            settingsDataStore.clearAllLockExtensions()
            maintenanceJob = scope.launch { maintenanceRepository.runMaintenance() }
        }
        evaluateLimitsAndTimersLocked(effDate)
    }

    private fun closeCurrentSegmentLocked(nowElapsed: Long, reason: String) {
        val pkg = currentSegmentPackage ?: return
        val delta = if (pkg in _liveState.value.lockedPackages) 0L else (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
        if (delta > 0L) {
            val key = currentSegmentDateKey to pkg
            pendingMsByDatePkg[key] = (pendingMsByDatePkg[key] ?: 0L) + delta
        }
        val sessionDurationMs = (nowElapsed - currentSegmentSessionStartElapsed).coerceAtLeast(0L)
        val startWallMs = currentSegmentSessionStartWallMs.takeIf { it > 0L } ?: (wallClock.nowMs() - sessionDurationMs)
        val endWallMs = startWallMs + sessionDurationMs
        val entry = ForegroundSessionLog(
            packageName = pkg,
            startWallMs = startWallMs,
            endWallMs = endWallMs,
            durationMs = sessionDurationMs,
            reason = reason,
        )
        recentSessionLogs.addLast(entry)
        while (recentSessionLogs.size > MAX_RECENT_SESSION_LOGS) {
            recentSessionLogs.removeFirst()
        }
        Log.i(
            SESSION_LOG_TAG,
            "session_end app=$pkg start=${formatWallTime(startWallMs)} end=${formatWallTime(endWallMs)} durationMs=$sessionDurationMs reason=$reason",
        )
        currentSegmentPackage = null
        currentSegmentStartElapsed = 0L
        currentSegmentDateKey = ""
        currentSegmentSessionStartWallMs = 0L
        currentSegmentSessionStartElapsed = 0L
    }

    private suspend fun sanitizeWronglyStoredTotalsIfNeededLocked(todayDate: String) {
        if (!settingsDataStore.consumeOneTimeUsageSanitizationV1()) return
        pendingMsByDatePkg.clear()
        pendingScrollsByDatePkg.clear()
        pendingGapMsByDatePkg.clear()
        pendingClosedSessions.clear()
        usageRepository.clearWronglyStoredTotals(todayDate)
        Log.i(SESSION_LOG_TAG, "sanitized_usage_totals date=$todayDate")
    }

    private suspend fun evaluateLimitsAndTimersLocked(
        effectiveDate: String,
        triggerOverlayAndTimers: Boolean = true,
    ) {
        if (!warningKeysRestored) {
            warningEvaluator.restoreSentKeys(settingsDataStore.sentWarningKeys.first())
            warningKeysRestored = true
        }
        val nowElapsed = elapsedClock.nowMs()
        val boot = bootInfo.bootCount()
        var settings = settingsDataStore.current()
        if (settings.perAppLockExtensions.values.any { it.dateKey.isNotBlank() && it.dateKey != effectiveDate }) {
            settingsDataStore.clearAllLockExtensions()
            lockRepository.clearAllLockStates()
            settings = settingsDataStore.current()
        }

        val apps = usageRepository.getTrackedApps()
        val usages = usageRepository.getUsageForDate(effectiveDate).associateBy { it.packageName }
        val lockStates = lockRepository.getLockStates().associateBy { it.packageName }
        val observeOnly = BaselineCalculator.isObserveOnly(
            effectiveDate = effectiveDate,
            installDateKey = settings.installDateKey,
            installTimestampMs = settings.installTimestampMs,
            skipObserve = settings.skipObserveBaseline,
            zoneId = wallClock.zone(),
        )

        val prevLockedSet = _liveState.value.lockedPackages
        val lockedSet = mutableSetOf<String>()
        val reasonByPkg = mutableMapOf<String, LimitTriggerReason>()
        val snapshotItems = mutableListOf<QuickUsageAppItem>()
        var totalUsedMs = 0L

        for (app in apps) {
            val wasLockedBefore = app.packageName in prevLockedSet
            val liveSegMs = if (currentSegmentPackage == app.packageName && isScreenInteractive && !wasLockedBefore) {
                (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
            } else {
                0L
            }
            var usage = mergePendingUsage(effectiveDate, app.packageName, usages[app.packageName])
            val liveScroll = pendingScrollsByDatePkg[effectiveDate to app.packageName] ?: 0
            val mode = resolveEffectiveCountingMode(app.packageName, settings)
            val extensionGrant = settings.perAppLockExtensions[app.packageName]
            val triggerReason = LimitEvaluator.activeLockReason(
                app = app,
                usage = usage,
                liveSegmentMs = liveSegMs,
                liveScrolls = liveScroll,
                lockState = lockStates[app.packageName],
                nowElapsedMs = nowElapsed,
                currentBootCount = boot,
                observeOnly = observeOnly,
                effectiveCountingMode = mode,
                extensionGrant = extensionGrant,
                effectiveDate = effectiveDate,
            )
            if (triggerReason != null) {
                lockedSet.add(app.packageName)
                reasonByPkg[app.packageName] = triggerReason
                // Commit accrued foreground delta on the exact transition into locked state so
                // stored totals never drop below the limit on subsequent evaluations (no flicker!).
                if (!wasLockedBefore && app.packageName == currentSegmentPackage && liveSegMs > 0L) {
                    val segDate = currentSegmentDateKey.ifBlank { effectiveDate }
                    val key = segDate to app.packageName
                    pendingMsByDatePkg[key] = (pendingMsByDatePkg[key] ?: 0L) + liveSegMs
                    currentSegmentStartElapsed = nowElapsed
                    currentSegmentDateKey = effectiveDate
                    usage = mergePendingUsage(effectiveDate, app.packageName, usages[app.packageName])
                }
            }

            val effectiveLiveSegForDisplay = if (app.packageName in lockedSet || !isScreenInteractive || currentSegmentPackage != app.packageName) {
                0L
            } else {
                (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
            }
            val usedMs = EffectiveUsageCalculator.liveUsedMs(usage, effectiveLiveSegForDisplay)
            val scrollCount = usage?.scrollCount ?: 0
            totalUsedMs += usedMs
            snapshotItems.add(
                QuickUsageAppItem(
                    packageName = app.packageName,
                    label = app.label,
                    enabled = app.enabled,
                    usedMs = usedMs,
                    timeLimitMin = app.timeLimitMin,
                    scrollCount = scrollCount,
                    scrollLimit = app.scrollLimit,
                    countingMode = mode,
                    isLocked = triggerReason != null,
                    observeOnly = observeOnly,
                    lockReason = triggerReason,
                    unlockedUntilScrolls = extensionGrant
                        ?.takeIf { it.dateKey == effectiveDate && it.bootCount == boot }
                        ?.unlockedUntilScrolls,
                ),
            )

            // Smart warnings (50/80/90/100)
            val newlyTriggered = warningEvaluator.evaluate(
                dateKey = effectiveDate,
                app = app,
                usage = usage,
                liveSegmentMs = liveSegMs,
                liveScrolls = liveScroll,
                thresholds = settings.warningThresholds,
                observeOnly = observeOnly,
                effectiveCountingMode = mode,
            )
            if (newlyTriggered.isNotEmpty()) {
                val keys = newlyTriggered.map { "$effectiveDate|${app.packageName}|$it" }
                settingsDataStore.addSentWarningKeys(keys, effectiveDate)
                val nowWallMs = wallClock.nowMs()
                for (pct in newlyTriggered) {
                    host?.postUsageWarningNotification(app.packageName, app.label, pct)
                    val title = "${app.label} limit at $pct%"
                    val body = "You've already completed $pct% of your ${app.label} limit."
                    addInAppAlert(
                        InAppAlert(
                            id = "warn_${effectiveDate}_${app.packageName}_$pct",
                            title = title,
                            body = body,
                        ),
                    )
                    settingsDataStore.recordNotification(
                        AppNotificationEntry(
                            id = "warn_${effectiveDate}_${app.packageName}_$pct",
                            title = title,
                            body = body,
                            packageName = app.packageName,
                            category = NotificationCategory.USAGE_WARNING,
                            timestampMs = nowWallMs,
                        ),
                    )
                }
            }
        }

        _usageSnapshot.value = QuickUsageSnapshot(
            observeOnly = observeOnly,
            totalUsedMsToday = totalUsedMs,
            apps = snapshotItems,
        )

        lockRepository.syncScreenOnLockedIntervals(
            currentlyLockedPackages = lockedSet,
            isScreenInteractive = isScreenInteractive,
            nowWallTs = wallClock.nowMs(),
            zoneId = wallClock.zone(),
        )
        _liveState.update { it.copy(lockedPackages = lockedSet) }

        if (!triggerOverlayAndTimers) return

        val activeFg = currentSegmentPackage
        if (activeFg != null && isScreenInteractive) {
            if (activeFg in lockedSet) {
                // Stop counting active usage while kicking out of locked app to Home.
                currentSegmentStartElapsed = nowElapsed
                val trigger = reasonByPkg[activeFg] ?: LimitTriggerReason.TIME
                if (activeFg !in prevLockedSet) {
                    val snapItem = snapshotItems.firstOrNull { it.packageName == activeFg }
                    val label = snapItem?.label ?: resolveAppLabel(activeFg)
                    val reasonText = if (trigger == LimitTriggerReason.REELS) "scroll" else "time"
                    Log.i(
                        SESSION_LOG_TAG,
                        "limit_reached app=$activeFg reason=$trigger usedMs=${snapItem?.usedMs ?: 0L} scrolls=${snapItem?.scrollCount ?: 0}",
                    )
                    settingsDataStore.recordNotification(
                        AppNotificationEntry(
                            id = "lock_${effectiveDate}_$activeFg",
                            title = "$label locked",
                            body = "Daily $reasonText limit reached. Open to extend with your screen lock or wait until midnight.",
                            packageName = activeFg,
                            category = NotificationCategory.LIMIT_LOCKED,
                            timestampMs = wallClock.nowMs(),
                        ),
                    )
                }
                if (!com.scrollix.app.overlay.MainActivityForegroundTracker.isMainActivityForeground) {
                    val overlayVisible = host?.isOverlayVisible() == true
                    val overlayAlreadyShownForPkg = activeHomeLockOverlayPkg == activeFg && overlayVisible
                    val shouldBounceHome = activeHomeLockOverlayPkg != activeFg ||
                        (!overlayVisible && (nowElapsed - lastBounceHomeElapsedMs) >= LOCK_BOUNCE_COOLDOWN_MS)
                    if (shouldBounceHome) {
                        lastBounceHomeElapsedMs = nowElapsed
                        activeHomeLockOverlayPkg = activeFg
                        Log.i(SESSION_LOG_TAG, "locked_app_bounced_home app=$activeFg reason=$trigger")
                        host?.performHomeAction()
                    }
                    if (!overlayAlreadyShownForPkg) {
                        host?.showFocusOverlay(activeFg, trigger)
                    }
                }
                limitTimerJob?.cancel()
                unlockExpiryJob?.cancel()
            } else {
                activeHomeLockOverlayPkg = null
                host?.hideFocusOverlay()
                val app = apps.firstOrNull { it.packageName == activeFg }
                val usage = mergePendingUsage(effectiveDate, activeFg, usages[activeFg])
                val liveSeg = (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
                val lockState = lockStates[activeFg]
                val extensionGrant = settings.perAppLockExtensions[activeFg]
                if (app != null) {
                    val remLimit = LimitEvaluator.remainingTimeUntilLockMs(
                        app = app,
                        usage = usage,
                        liveSegmentMs = liveSeg,
                        lockState = lockState,
                        nowElapsedMs = nowElapsed,
                        currentBootCount = boot,
                        observeOnly = observeOnly,
                        extensionGrant = extensionGrant,
                        effectiveDate = effectiveDate,
                    )
                    scheduleLimitTimer(activeFg, remLimit)
                    val remUnlock = LimitEvaluator.remainingUnlockMs(
                        lockState = lockState,
                        nowElapsedMs = nowElapsed,
                        currentBootCount = boot,
                        extensionGrant = extensionGrant,
                        effectiveDate = effectiveDate,
                    )
                    scheduleUnlockExpiryTimer(activeFg, remUnlock)
                }
            }
        } else {
            val anchoredHomePkg = activeHomeLockOverlayPkg
            if (anchoredHomePkg != null &&
                anchoredHomePkg in lockedSet &&
                isScreenInteractive &&
                !com.scrollix.app.overlay.MainActivityForegroundTracker.isMainActivityForeground &&
                host?.isOverlayVisible() == true
            ) {
                // Keep the single lock popup visible over Home after GLOBAL_ACTION_HOME exits the locked app.
            } else {
                activeHomeLockOverlayPkg = null
                host?.hideFocusOverlay()
            }
            limitTimerJob?.cancel()
            unlockExpiryJob?.cancel()
        }
    }

    private suspend fun computeLockedPackagesLocked(effectiveDate: String): Set<String> {
        val nowElapsed = elapsedClock.nowMs()
        val boot = bootInfo.bootCount()
        val settings = settingsDataStore.current()
        val apps = usageRepository.getTrackedApps()
        val usages = usageRepository.getUsageForDate(effectiveDate).associateBy { it.packageName }
        val lockStates = lockRepository.getLockStates().associateBy { it.packageName }
        val observeOnly = BaselineCalculator.isObserveOnly(
            effectiveDate, settings.installDateKey, settings.installTimestampMs, settings.skipObserveBaseline, wallClock.zone(),
        )
        return apps.filter { app ->
            val usage = mergePendingUsage(effectiveDate, app.packageName, usages[app.packageName])
            LimitEvaluator.isLocked(
                app = app,
                usage = usage,
                liveSegmentMs = 0L,
                liveScrolls = 0,
                lockState = lockStates[app.packageName],
                nowElapsedMs = nowElapsed,
                currentBootCount = boot,
                observeOnly = observeOnly,
                effectiveCountingMode = resolveEffectiveCountingMode(app.packageName, settings),
                extensionGrant = settings.perAppLockExtensions[app.packageName],
                effectiveDate = effectiveDate,
            )
        }.map { it.packageName }.toSet()
    }

    private fun scheduleLimitTimer(pkg: String, delayMs: Long?) {
        if (delayMs == null) {
            limitTimerJob?.cancel()
            limitTimerTargetElapsedMs = Long.MIN_VALUE
            return
        }
        val clampedDelay = delayMs.coerceAtLeast(50L)
        val newTarget = elapsedClock.nowMs() + clampedDelay
        if (limitTimerJob?.isActive == true && kotlin.math.abs(newTarget - limitTimerTargetElapsedMs) <= TIMER_RESCHEDULE_TOLERANCE_MS) {
            return
        }
        limitTimerJob?.cancel()
        limitTimerTargetElapsedMs = newTarget
        limitTimerJob = scope.launch {
            delay(clampedDelay)
            engineMutex.withLock {
                limitTimerTargetElapsedMs = Long.MIN_VALUE
                if (currentSegmentPackage == pkg && isScreenInteractive) {
                    val eval = evaluateClockLocked()
                    // Recompute from ElapsedClock to survive Doze early wakeups!
                    evaluateLimitsAndTimersLocked(eval.effectiveDate)
                }
            }
        }
    }

    private fun scheduleUnlockExpiryTimer(pkg: String, delayMs: Long?) {
        if (delayMs == null) {
            unlockExpiryJob?.cancel()
            unlockExpiryTargetElapsedMs = Long.MIN_VALUE
            return
        }
        val clampedDelay = delayMs.coerceAtLeast(50L)
        val newTarget = elapsedClock.nowMs() + clampedDelay
        if (unlockExpiryJob?.isActive == true && kotlin.math.abs(newTarget - unlockExpiryTargetElapsedMs) <= TIMER_RESCHEDULE_TOLERANCE_MS) {
            return
        }
        unlockExpiryJob?.cancel()
        unlockExpiryTargetElapsedMs = newTarget
        unlockExpiryJob = scope.launch {
            delay(clampedDelay)
            engineMutex.withLock {
                unlockExpiryTargetElapsedMs = Long.MIN_VALUE
                if (currentSegmentPackage == pkg && isScreenInteractive) {
                    val eval = evaluateClockLocked()
                    evaluateLimitsAndTimersLocked(eval.effectiveDate)
                }
            }
        }
    }

    private fun scheduleExitConfirmation() {
        exitConfirmJob?.cancel()
        exitConfirmJob = scope.launch {
            delay(ForegroundWindowStateMachine.EXIT_CONFIRMATION_DELAY_MS)
            engineMutex.withLock {
                val expectedSupported = stateMachine.currentSupportedPackage()
                val activeWindowPkg = host?.currentActiveWindowPackage()
                if (expectedSupported != null &&
                    activeWindowPkg != null &&
                    stateMachine.resolveAttributedPackage(activeWindowPkg) == expectedSupported
                ) {
                    stateMachine.cancelPendingExitForActiveWindow(expectedSupported)
                    host?.setScrollEvents(isScreenInteractive)
                    return@withLock
                }
                val res = stateMachine.onTick(elapsedClock.nowMs())
                if (res.endedSupportedPackage != null) {
                    applyStateMachineTransition(res)
                }
            }
        }
    }

    private fun startFlushLoop() {
        flushLoopJob?.cancel()
        flushLoopJob = scope.launch {
            var idleTicks = 0
            while (true) {
                delay(ACTIVE_FLUSH_INTERVAL_MS)
                engineMutex.withLock {
                    if (!isDeviceInteractiveAndUnlocked() && (isScreenInteractive || currentSegmentPackage != null)) {
                        idleTicks = 0
                        stopTrackingForScreenOffOrLockLocked(reason = "device_locked_or_screen_off")
                    } else if (!isScreenInteractive && isDeviceInteractiveAndUnlocked()) {
                        idleTicks = 0
                        resumeInteractiveAfterUnlockLocked(applyBootstrap = true)
                    } else if (currentSegmentPackage != null && isScreenInteractive) {
                        idleTicks = 0
                        flushInternal(closeOpenSegment = false)
                    } else {
                        idleTicks++
                        val hasPending = pendingMsByDatePkg.isNotEmpty() ||
                            pendingScrollsByDatePkg.isNotEmpty() ||
                            pendingGapMsByDatePkg.isNotEmpty()
                        if (hasPending || idleTicks >= IDLE_FLUSH_TICKS) {
                            idleTicks = 0
                            flushInternal(closeOpenSegment = false)
                        }
                    }
                }
            }
        }
    }

    private fun cancelAllTimers() {
        flushLoopJob?.cancel()
        exitConfirmJob?.cancel()
        limitTimerJob?.cancel()
        limitTimerTargetElapsedMs = Long.MIN_VALUE
        unlockExpiryJob?.cancel()
        unlockExpiryTargetElapsedMs = Long.MIN_VALUE
    }

    private fun evaluateClockLocked(): com.scrollix.core.domain.ClockEvaluation {
        val eval = clockGuard.evaluate(lastClockGuardState)
        lastClockGuardState = eval.updatedState
        _liveState.update { it.copy(clockStatus = eval.status, effectiveDate = eval.effectiveDate) }
        return eval
    }

    private fun mergePendingUsage(date: String, pkg: String, stored: DailyUsage?): DailyUsage? {
        val pendingMs = pendingMsByDatePkg[date to pkg] ?: 0L
        val pendingSc = pendingScrollsByDatePkg[date to pkg] ?: 0
        val pendingGap = pendingGapMsByDatePkg[date to pkg] ?: 0L
        if (stored == null && pendingMs == 0L && pendingSc == 0 && pendingGap == 0L) return null
        val base = stored ?: DailyUsage(date, pkg, 0L)
        return base.copy(
            accessibilityMs = base.accessibilityMs + pendingMs,
            scrollCount = base.scrollCount + pendingSc,
            trackingGapMs = base.trackingGapMs + pendingGap,
        )
    }

    private fun buildConfigForApp(pkg: String, settings: com.scrollix.core.model.AppSettings): ScrollThresholdConfig {
        val base = AppCatalog.findByPackage(pkg)?.defaultThresholdConfig
            ?: ScrollThresholdConfig(
                debounceMs = 450L,
                settleGapMs = ScrollThresholdConfig.DEFAULT_SETTLE_GAP_MS,
                minVerticalDeltaPx = 80,
                allowUnknownDirection = false,
            )
        return base.copy(
            debounceMs = settings.perAppScrollDebounceMs[pkg] ?: base.debounceMs,
            minVerticalDeltaPx = settings.perAppMinVerticalDeltaPx[pkg] ?: base.minVerticalDeltaPx,
            allowUnknownDirection = settings.perAppAllowUnknownDirection[pkg] ?: base.allowUnknownDirection,
            countingMode = settings.perAppCountingMode[pkg] ?: base.countingMode,
        )
    }

    private fun resolveEffectiveCountingMode(pkg: String, settings: com.scrollix.core.model.AppSettings): CountingMode {
        val tracked = trackedAppsByPackage[pkg]
        if (tracked != null && tracked.scrollLimit <= 0) {
            return CountingMode.TIME_ONLY
        }
        val appDefault = AppCatalog.findByPackage(pkg)?.defaultReliability ?: ScrollReliability.GOOD
        val rel = CalibrationClassifier.effectiveReliability(
            calibratedReliability = settings.perAppReliability[pkg],
            allowUnknownDirection = settings.perAppAllowUnknownDirection[pkg] ?: true,
            sawUnknownSamples = sawUnknownByPkg[pkg] == true,
            defaultReliability = appDefault,
        )
        val configured = settings.perAppCountingMode[pkg] ?: CountingMode.AUTO
        return CalibrationClassifier.resolveCountingMode(configured, rel)
    }

    private suspend fun triggerBreakReminder(pkg: String, snoozeMin: Int) {
        val label = resolveAppLabel(pkg)
        host?.postBreakReminderNotification(pkg, label)
        val title = "Take a short break"
        val body = "You've been scrolling $label continuously. Take a short pause (snooze ${snoozeMin}m)."
        addInAppAlert(
            InAppAlert(
                id = "break_$pkg",
                title = title,
                body = body,
                isBreakReminder = true,
            ),
        )
        settingsDataStore.recordNotification(
            AppNotificationEntry(
                id = "break_$pkg",
                title = title,
                body = body,
                packageName = pkg,
                category = NotificationCategory.BREAK_REMINDER,
                timestampMs = wallClock.nowMs(),
                isBreakReminder = true,
            ),
        )
    }

    private fun addInAppAlert(alert: InAppAlert) {
        _liveState.update { state ->
            val filtered = state.inAppAlerts.filterNot { it.id == alert.id }
            state.copy(inAppAlerts = (filtered + alert).takeLast(5))
        }
    }

    private fun updateLiveScrollState() {
        val effDate = _liveState.value.effectiveDate
        val liveMap = pendingScrollsByDatePkg
            .filterKeys { it.first == effDate }
            .mapKeys { it.key.second }
        _liveState.update { it.copy(liveScrollCounts = liveMap) }
    }

    private fun recordDeliveredScroll(nowElapsed: Long) {
        deliveredTimestamps.addLast(nowElapsed)
        val cutoff = nowElapsed - 60_000L
        while (deliveredTimestamps.isNotEmpty() && deliveredTimestamps.first() < cutoff) {
            deliveredTimestamps.removeFirst()
        }
        _liveState.update { it.copy(deliveredScrollEventsPerMin = deliveredTimestamps.size) }
    }

    private fun recordDiagWindowEvent(pkg: String) {
        _liveState.update { state ->
            val d = state.diagnostics
            if (!d.active || d.packageName != pkg) state
            else state.copy(diagnostics = d.copy(windowStateEvents = d.windowStateEvents + 1))
        }
    }

    private fun recordDiagScrollSample(pkg: String, dir: ScrollDirection, dy: Int) {
        _liveState.update { state ->
            val d = state.diagnostics
            if (!d.active || d.packageName != pkg) state
            else {
                val absDy = abs(dy)
                state.copy(
                    diagnostics = d.copy(
                        scrollEvents = d.scrollEvents + 1,
                        verticalSamples = d.verticalSamples + if (dir == ScrollDirection.VERTICAL) 1 else 0,
                        horizontalSamples = d.horizontalSamples + if (dir == ScrollDirection.HORIZONTAL) 1 else 0,
                        diagonalSamples = d.diagonalSamples + if (dir == ScrollDirection.DIAGONAL) 1 else 0,
                        unknownSamples = d.unknownSamples + if (dir == ScrollDirection.UNKNOWN) 1 else 0,
                        minAbsDy = if (absDy > 0) d.minAbsDy?.let { minOf(it, absDy) } ?: absDy else d.minAbsDy,
                        maxAbsDy = if (absDy > 0) d.maxAbsDy?.let { maxOf(it, absDy) } ?: absDy else d.maxAbsDy,
                    ),
                )
            }
        }
    }

    internal fun registerReceiversIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, runtimeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }

    internal fun unregisterReceiversIfNeeded() {
        if (!receiverRegistered) return
        runCatching { context.unregisterReceiver(runtimeReceiver) }
        receiverRegistered = false
    }

    fun isReceiverRegistered(): Boolean = receiverRegistered

    private fun formatWallTime(wallMs: Long): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
            Instant.ofEpochMilli(wallMs).atZone(wallClock.zone()),
        )

    private fun isDeviceInteractiveAndUnlocked(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val interactive = pm?.isInteractive ?: true
        val locked = km?.isKeyguardLocked ?: false
        return interactive && !locked
    }

    companion object {
        const val ACTIVE_FLUSH_INTERVAL_MS = 1_000L
        const val FLUSH_INTERVAL_MS = 10_000L
        private const val IDLE_FLUSH_TICKS = 10
        private const val TIMER_RESCHEDULE_TOLERANCE_MS = 150L
        private const val LOCK_BOUNCE_COOLDOWN_MS = 300L
        const val RECONCILE_INTERVAL_MS = 5 * 60_000L
        private const val MAX_RECENT_SESSION_LOGS = 100
        private const val SESSION_LOG_TAG = "ScrollixSession"
    }
}
