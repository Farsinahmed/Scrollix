package com.scrollix.app.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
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
import com.scrollix.core.model.ClockStatus
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.FlushCheckpoint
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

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
    fun showFocusOverlay(packageName: String)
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
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engineMutex = Mutex()
    private val stateMachine = ForegroundWindowStateMachine()
    private val burstDetectors = AppCatalog.orderedApps.associate { it.packageName to ScrollBurstDetector() }
    private val sessionTracker = ScrollSessionTracker()
    private val warningEvaluator = WarningThresholdEvaluator()
    private val clockGuard = ClockGuard(wallClock, elapsedClock, bootInfo)
    val unlockTokenManager = UnlockTokenManager(elapsedClock)

    private val _liveState = MutableStateFlow(TrackingLiveState())
    val liveState: StateFlow<TrackingLiveState> = _liveState.asStateFlow()

    private val deliveredTimestamps = ArrayDeque<Long>()
    private val pendingMsByDatePkg = mutableMapOf<Pair<String, String>, Long>()
    private val pendingScrollsByDatePkg = mutableMapOf<Pair<String, String>, Int>()
    private val pendingGapMsByDatePkg = mutableMapOf<Pair<String, String>, Long>()
    private val pendingClosedSessions = mutableListOf<ScrollSession>()
    private val sawUnknownByPkg = mutableMapOf<String, Boolean>()

    private var host: TrackingHost? = null
    private var receiverRegistered = false
    private var isScreenInteractive = true
    private var currentSegmentPackage: String? = null
    private var currentSegmentStartElapsed: Long = 0L
    private var currentSegmentDateKey: String = ""
    private var lastReconcileElapsedMs: Long = Long.MIN_VALUE
    private var lastClockGuardState: ClockGuardState? = null
    private var lastMaintenanceDate: String? = null
    private var firstFlushAfterStart = true

    private var flushLoopJob: Job? = null
    private var exitConfirmJob: Job? = null
    private var limitTimerJob: Job? = null
    private var unlockExpiryJob: Job? = null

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
            isScreenInteractive = isDeviceInteractive()
            initializeClockAndRestartGap()

            val res = stateMachine.enterUnknown()
            trackingHost.setScrollEvents(res.scrollEventsEnabled)
            _liveState.update {
                it.copy(
                    serviceConnected = true,
                    isScreenInteractive = isScreenInteractive,
                    scrollEventsEnabled = res.scrollEventsEnabled,
                )
            }

            if (isScreenInteractive) {
                val hint = bootstrapHintReader.readBootstrapHint()
                val resolved = stateMachine.applyBootstrapHint(hint)
                applyStateMachineTransition(resolved)
            }

            if (startLoop) startFlushLoop()
            reconcileIfDue(force = true)
        }
    }

    fun onHostDisconnected() {
        scope.launch { onHostDisconnectedSuspend() }
    }

    internal suspend fun onHostDisconnectedSuspend() {
        engineMutex.withLock {
            cancelAllTimers()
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
        scope.launch {
            engineMutex.withLock {
                host?.hideFocusOverlay()
            }
        }
    }

    fun isScreenCurrentlyInteractive(): Boolean = isScreenInteractive

    fun canDropScrollEventImmediately(packageName: String?): Boolean {
        if (packageName == null) return true
        val isSupportedNative = AppCatalog.isSupported(packageName)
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
            if (!isScreenInteractive) return@withLock

            val transition = stateMachine.onWindowStateChanged(
                packageName = packageName,
                activeImePackage = activeImePackage,
                nowElapsed = elapsedMs,
                resolvedWebTargetPackage = resolvedWebTargetPackage,
            )
            val isNeutral = com.scrollix.core.model.NeutralWindowConfig.isNeutralPackage(packageName, activeImePackage)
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
    ) {
        scope.launch {
            onBrowserUrlResolvedSuspend(browserPackage, resolvedWebTargetPackage)
            onScrollSampleSuspend(sample)
        }
    }

    internal suspend fun onBrowserUrlResolvedSuspend(browserPackage: String, resolvedWebTargetPackage: String?) {
        engineMutex.withLock {
            if (!isScreenInteractive) return@withLock
            val transition = stateMachine.onBrowserUrlTargetChanged(browserPackage, resolvedWebTargetPackage)
            applyStateMachineTransition(transition)
        }
    }

    fun onScrollSample(sample: ScrollSample) {
        scope.launch { onScrollSampleSuspend(sample) }
    }

    internal suspend fun onScrollSampleSuspend(
        sample: ScrollSample,
        bypassForegroundFilter: Boolean = false,
    ) {
        engineMutex.withLock {
            if (!isScreenInteractive) return@withLock
            recordDeliveredScroll(sample.elapsedMs)

            if (!bypassForegroundFilter) {
                val transition = stateMachine.onScrollEventPackage(sample.packageName)
                if (transition.resolvedFromUnknown) {
                    applyStateMachineTransition(transition)
                }
                if (!transition.countThisScroll) return@withLock
            }

            val resolvedPkg = stateMachine.resolveAttributedPackage(sample.packageName)
            val effectiveSample = if (resolvedPkg == sample.packageName) sample else sample.copy(packageName = resolvedPkg)

            val settings = settingsDataStore.current()
            val cfg = buildConfigForApp(effectiveSample.packageName, settings)
            val direction = ScrollDirectionClassifier.classify(effectiveSample.dx, effectiveSample.dy, cfg.minVerticalDeltaPx)
            recordDiagScrollSample(effectiveSample.packageName, direction, effectiveSample.dy)

            val detector = burstDetectors[effectiveSample.packageName] ?: return@withLock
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
                // Evaluate scroll limit & smart warnings on EVERY counted scroll.
                evaluateLimitsAndTimersLocked(effDate)
            }
        }
    }

    fun onLimitsOrSettingsChanged() {
        scope.launch {
            engineMutex.withLock {
                val eval = evaluateClockLocked()
                evaluateLimitsAndTimersLocked(eval.effectiveDate)
            }
        }
    }

    suspend fun getQuickUsageSnapshot(): QuickUsageSnapshot = engineMutex.withLock {
        val eval = evaluateClockLocked()
        val effectiveDate = eval.effectiveDate
        val nowElapsed = elapsedClock.nowMs()
        val boot = bootInfo.bootCount()
        val settings = settingsDataStore.current()
        val apps = usageRepository.getTrackedApps()
        val usages = usageRepository.getUsageForDate(effectiveDate).associateBy { it.packageName }
        val lockStates = lockRepository.getLockStates().associateBy { it.packageName }
        val observeOnly = BaselineCalculator.isObserveOnly(
            effectiveDate,
            settings.installDateKey,
            settings.installTimestampMs,
            settings.skipObserveBaseline,
            wallClock.zone(),
        )
        var totalUsedMs = 0L
        val items = AppCatalog.orderedApps.map { catalogEntry ->
            val app = apps.firstOrNull { it.packageName == catalogEntry.packageName } ?: TrackedApp(
                packageName = catalogEntry.packageName,
                label = catalogEntry.displayName,
                timeLimitMin = catalogEntry.defaultTimeLimitMin,
                scrollLimit = catalogEntry.defaultScrollLimit,
                enabled = true,
            )
            val merged = mergePendingUsage(effectiveDate, app.packageName, usages[app.packageName])
            val liveSegMs = if (currentSegmentPackage == app.packageName && isScreenInteractive) {
                (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
            } else {
                0L
            }
            val usedMs = EffectiveUsageCalculator.liveUsedMs(merged, liveSegMs)
            val scrolls = merged?.scrollCount ?: 0
            totalUsedMs += usedMs
            val mode = resolveEffectiveCountingMode(app.packageName, settings)
            val locked = LimitEvaluator.isLocked(
                app = app,
                usage = merged,
                liveSegmentMs = liveSegMs,
                liveScrolls = 0,
                lockState = lockStates[app.packageName],
                nowElapsedMs = nowElapsed,
                currentBootCount = boot,
                observeOnly = observeOnly,
                effectiveCountingMode = mode,
            )
            QuickUsageAppItem(
                packageName = app.packageName,
                label = app.label,
                enabled = app.enabled,
                usedMs = usedMs,
                timeLimitMin = app.timeLimitMin,
                scrollCount = scrolls,
                scrollLimit = app.scrollLimit,
                countingMode = mode,
                isLocked = locked,
                observeOnly = observeOnly,
            )
        }
        QuickUsageSnapshot(
            observeOnly = observeOnly,
            totalUsedMsToday = totalUsedMs,
            apps = items,
        )
    }

    fun snoozeBreakReminder(snoozeMin: Int = 10) {
        scope.launch {
            engineMutex.withLock {
                sessionTracker.snoozeBreak(elapsedClock.nowMs(), snoozeMin)
                dismissInAppAlert("break")
            }
        }
    }

    fun dismissInAppAlert(idPrefix: String) {
        _liveState.update { state ->
            state.copy(inAppAlerts = state.inAppAlerts.filterNot { it.id.startsWith(idPrefix) })
        }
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
            isScreenInteractive = false
            exitConfirmJob?.cancel()
            limitTimerJob?.cancel()
            unlockExpiryJob?.cancel()
            val transition = stateMachine.onScreenOff()
            host?.setScrollEvents(false)
            host?.setBrowserContentEvents(false)
            host?.hideFocusOverlay()
            flushInternal(closeOpenSegment = true)
            val eval = evaluateClockLocked()
            val lockedSet = computeLockedPackagesLocked(eval.effectiveDate)
            lockRepository.syncScreenOnLockedIntervals(lockedSet, isScreenInteractive = false, wallClock.nowMs(), wallClock.zone())
            if (transition.endedSupportedPackage != null) {
                _liveState.update {
                    it.copy(
                        isScreenInteractive = false,
                        activeSupportedPackage = null,
                        scrollEventsEnabled = false,
                    )
                }
            } else {
                _liveState.update { it.copy(isScreenInteractive = false) }
            }
        }
    }

    internal suspend fun handleUserPresent() {
        engineMutex.withLock {
            isScreenInteractive = true
            _liveState.update { it.copy(isScreenInteractive = true) }
            val res = stateMachine.enterUnknown()
            host?.setScrollEvents(res.scrollEventsEnabled)
            val hint = bootstrapHintReader.readBootstrapHint()
            val resolved = stateMachine.applyBootstrapHint(hint)
            applyStateMachineTransition(resolved)
            val eval = evaluateClockLocked()
            evaluateLimitsAndTimersLocked(eval.effectiveDate)
        }
    }

    internal suspend fun handleClockChanged() {
        engineMutex.withLock {
            val eval = evaluateClockLocked()
            evaluateLimitsAndTimersLocked(eval.effectiveDate)
        }
    }

    private suspend fun applyStateMachineTransition(transition: ForegroundWindowStateMachine.TransitionResult) {
        host?.setScrollEvents(transition.scrollEventsEnabled)
        host?.setBrowserContentEvents(transition.browserContentEventsEnabled)
        val nowElapsed = elapsedClock.nowMs()
        val eval = evaluateClockLocked()

        val ended = transition.endedSupportedPackage
        if (ended != null) {
            closeCurrentSegmentLocked(nowElapsed)
            flushInternal(closeOpenSegment = true)
            host?.hideFocusOverlay()
        }

        val active = transition.activeSupportedPackage
        if (active != null && active != currentSegmentPackage) {
            currentSegmentPackage = active
            currentSegmentStartElapsed = nowElapsed
            currentSegmentDateKey = eval.effectiveDate
        } else if (active == null) {
            closeCurrentSegmentLocked(nowElapsed)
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

    private suspend fun initializeClockAndRestartGap() {
        val nowWall = wallClock.nowMs()
        val nowElapsed = elapsedClock.nowMs()
        val zone = wallClock.zone()
        settingsDataStore.ensureInstallInitialized(nowWall, zone)
        usageRepository.seedTrackedAppsIfNeeded()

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

    private suspend fun flushInternal(closeOpenSegment: Boolean) {
        val nowElapsed = elapsedClock.nowMs()
        val eval = evaluateClockLocked()
        val effDate = eval.effectiveDate

        val activePkg = currentSegmentPackage
        if (activePkg != null) {
            val deltaMs = (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
            val segDate = currentSegmentDateKey.ifBlank { effDate }
            if (deltaMs > 0L) {
                val key = segDate to activePkg
                pendingMsByDatePkg[key] = (pendingMsByDatePkg[key] ?: 0L) + deltaMs
            }
            if (closeOpenSegment) {
                sessionTracker.closeSession(wallClock.nowMs())?.let { pendingClosedSessions.add(it) }
                currentSegmentPackage = null
                currentSegmentStartElapsed = 0L
                currentSegmentDateKey = ""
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
        updateLiveScrollState()

        if (lastMaintenanceDate != null && lastMaintenanceDate != effDate) {
            lastMaintenanceDate = effDate
            scope.launch { maintenanceRepository.runMaintenance() }
        }
        reconcileIfDue(force = false)
        evaluateLimitsAndTimersLocked(effDate)
    }

    private fun closeCurrentSegmentLocked(nowElapsed: Long) {
        val pkg = currentSegmentPackage ?: return
        val delta = (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
        if (delta > 0L) {
            val key = currentSegmentDateKey to pkg
            pendingMsByDatePkg[key] = (pendingMsByDatePkg[key] ?: 0L) + delta
        }
        currentSegmentPackage = null
        currentSegmentStartElapsed = 0L
        currentSegmentDateKey = ""
    }

    private suspend fun reconcileIfDue(force: Boolean) {
        val nowElapsed = elapsedClock.nowMs()
        if (!force && lastReconcileElapsedMs != Long.MIN_VALUE && nowElapsed - lastReconcileElapsedMs < RECONCILE_INTERVAL_MS) {
            return
        }
        val eval = evaluateClockLocked()
        if (eval.status == ClockStatus.CLOCK_SUSPECT) return
        val sysMap = bootstrapHintReader.queryDailyForegroundMs(eval.effectiveDate, clockSuspect = false)
        lastReconcileElapsedMs = nowElapsed
        if (sysMap.isNotEmpty()) {
            usageRepository.applySystemReconciliation(eval.effectiveDate, sysMap, nowElapsed)
            evaluateLimitsAndTimersLocked(eval.effectiveDate)
        }
    }

    private suspend fun evaluateLimitsAndTimersLocked(effectiveDate: String) {
        val nowElapsed = elapsedClock.nowMs()
        val boot = bootInfo.bootCount()
        val settings = settingsDataStore.current()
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

        val lockedSet = mutableSetOf<String>()
        for (app in apps) {
            val usage = mergePendingUsage(effectiveDate, app.packageName, usages[app.packageName])
            val liveSegMs = if (currentSegmentPackage == app.packageName && isScreenInteractive) {
                (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
            } else {
                0L
            }
            val mode = resolveEffectiveCountingMode(app.packageName, settings)
            val locked = LimitEvaluator.isLocked(
                app = app,
                usage = usage,
                liveSegmentMs = liveSegMs,
                liveScrolls = pendingScrollsByDatePkg[effectiveDate to app.packageName] ?: 0,
                lockState = lockStates[app.packageName],
                nowElapsedMs = nowElapsed,
                currentBootCount = boot,
                observeOnly = observeOnly,
                effectiveCountingMode = mode,
            )
            if (locked) {
                lockedSet.add(app.packageName)
            }

            // Smart warnings (50/80/90/100)
            val newlyTriggered = warningEvaluator.evaluate(
                dateKey = effectiveDate,
                app = app,
                usage = usage,
                liveSegmentMs = liveSegMs,
                liveScrolls = pendingScrollsByDatePkg[effectiveDate to app.packageName] ?: 0,
                thresholds = settings.warningThresholds,
                observeOnly = observeOnly,
                effectiveCountingMode = mode,
            )
            if (newlyTriggered.isNotEmpty()) {
                val keys = newlyTriggered.map { "$effectiveDate|${app.packageName}|$it" }
                settingsDataStore.addSentWarningKeys(keys, effectiveDate)
                newlyTriggered.forEach { pct ->
                    host?.postUsageWarningNotification(app.packageName, app.label, pct)
                    addInAppAlert(
                        InAppAlert(
                            id = "warn_${app.packageName}_$pct",
                            title = "${app.label} usage alert",
                            body = "You've already completed $pct% of your ${app.label} limit.",
                        ),
                    )
                }
            }
        }

        lockRepository.syncScreenOnLockedIntervals(
            currentlyLockedPackages = lockedSet,
            isScreenInteractive = isScreenInteractive,
            nowWallTs = wallClock.nowMs(),
            zoneId = wallClock.zone(),
        )
        _liveState.update { it.copy(lockedPackages = lockedSet) }

        val activeFg = currentSegmentPackage
        if (activeFg != null && isScreenInteractive) {
            if (activeFg in lockedSet && !stateMachine.hasPendingExit()) {
                host?.showFocusOverlay(activeFg)
                limitTimerJob?.cancel()
                unlockExpiryJob?.cancel()
            } else {
                host?.hideFocusOverlay()
                val app = apps.firstOrNull { it.packageName == activeFg }
                val usage = mergePendingUsage(effectiveDate, activeFg, usages[activeFg])
                val liveSeg = (nowElapsed - currentSegmentStartElapsed).coerceAtLeast(0L)
                val lockState = lockStates[activeFg]
                if (app != null) {
                    val remLimit = LimitEvaluator.remainingTimeUntilLockMs(
                        app, usage, liveSeg, lockState, nowElapsed, boot, observeOnly,
                    )
                    scheduleLimitTimer(activeFg, remLimit)
                    val remUnlock = LimitEvaluator.remainingUnlockMs(lockState, nowElapsed, boot)
                    scheduleUnlockExpiryTimer(activeFg, remUnlock)
                }
            }
        } else {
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
                app, usage, 0L, 0, lockStates[app.packageName], nowElapsed, boot, observeOnly,
                resolveEffectiveCountingMode(app.packageName, settings),
            )
        }.map { it.packageName }.toSet()
    }

    private fun scheduleLimitTimer(pkg: String, delayMs: Long?) {
        limitTimerJob?.cancel()
        if (delayMs == null) return
        limitTimerJob = scope.launch {
            delay(delayMs.coerceAtLeast(50L))
            engineMutex.withLock {
                if (currentSegmentPackage == pkg && isScreenInteractive) {
                    val eval = evaluateClockLocked()
                    // Recompute from ElapsedClock to survive Doze early wakeups!
                    evaluateLimitsAndTimersLocked(eval.effectiveDate)
                }
            }
        }
    }

    private fun scheduleUnlockExpiryTimer(pkg: String, delayMs: Long?) {
        unlockExpiryJob?.cancel()
        if (delayMs == null) return
        unlockExpiryJob = scope.launch {
            delay(delayMs.coerceAtLeast(50L))
            engineMutex.withLock {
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
            while (true) {
                delay(FLUSH_INTERVAL_MS)
                engineMutex.withLock {
                    flushInternal(closeOpenSegment = false)
                }
            }
        }
    }

    private fun cancelAllTimers() {
        flushLoopJob?.cancel()
        exitConfirmJob?.cancel()
        limitTimerJob?.cancel()
        unlockExpiryJob?.cancel()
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
        val base = AppCatalog.findByPackage(pkg)?.defaultThresholdConfig ?: ScrollThresholdConfig()
        return base.copy(
            debounceMs = settings.perAppScrollDebounceMs[pkg] ?: base.debounceMs,
            minVerticalDeltaPx = settings.perAppMinVerticalDeltaPx[pkg] ?: base.minVerticalDeltaPx,
            allowUnknownDirection = settings.perAppAllowUnknownDirection[pkg] ?: base.allowUnknownDirection,
            countingMode = settings.perAppCountingMode[pkg] ?: base.countingMode,
        )
    }

    private fun resolveEffectiveCountingMode(pkg: String, settings: com.scrollix.core.model.AppSettings): CountingMode {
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

    private fun triggerBreakReminder(pkg: String, snoozeMin: Int) {
        val label = AppCatalog.findByPackage(pkg)?.displayName ?: pkg
        host?.postBreakReminderNotification(pkg, label)
        addInAppAlert(
            InAppAlert(
                id = "break_$pkg",
                title = "Time for a quick break",
                body = "You've been scrolling $label continuously. Take a short pause (snooze ${snoozeMin}m).",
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

    private fun isDeviceInteractive(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isInteractive ?: true
    }

    companion object {
        const val FLUSH_INTERVAL_MS = 10_000L
        const val RECONCILE_INTERVAL_MS = 5 * 60_000L
    }
}
