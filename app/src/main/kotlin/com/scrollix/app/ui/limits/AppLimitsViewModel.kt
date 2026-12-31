package com.scrollix.app.ui.limits

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scrollix.app.ScrollixAccessibilityService
import com.scrollix.app.tracking.InstalledAppsProvider
import com.scrollix.app.tracking.LaunchableAppInfo
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.tracking.TrackingLiveState
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.app.ui.auth.SettingsGateHolder
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.LockRepository
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.domain.BaselineCalculator
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.CalibrationClassifier
import com.scrollix.core.domain.EffectiveUsageCalculator
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.GateDecision
import com.scrollix.core.domain.LimitEvaluator
import com.scrollix.core.domain.ProtectedAction
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.AppSettings
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.LockState
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.TrackedApp
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class AppLimitRowState(
    val app: TrackedApp,
    val isBuiltIn: Boolean,
    val effectiveCountingMode: CountingMode,
    val usedMsToday: Long = 0L,
    val scrollsToday: Int = 0,
    val isLocked: Boolean = false,
    val observeOnly: Boolean = false,
    val unlockMinutesRemaining: Int? = null,
)

data class AppLimitsUiState(
    val rows: List<AppLimitRowState> = emptyList(),
    val installedApps: List<LaunchableAppInfo> = emptyList(),
    val loadingInstalledApps: Boolean = false,
    val observeOnly: Boolean = false,
    val statusMessage: String? = null,
    val requiresAuthFor: (() -> Unit)? = null,
    val blockedNoDeviceLock: Boolean = false,
    val promptAccessibilityForApp: String? = null,
)

@HiltViewModel
class AppLimitsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usageRepository: UsageRepository,
    private val lockRepository: LockRepository,
    private val settingsDataStore: SettingsDataStore,
    private val trackingEngine: TrackingEngine,
    private val installedAppsProvider: InstalledAppsProvider,
    private val settingsGateHolder: SettingsGateHolder,
    private val wallClock: WallClock,
    private val elapsedClock: ElapsedClock,
    private val bootInfo: BootInfo,
) : ViewModel() {

    private val messageFlow = MutableStateFlow<String?>(null)
    private val blockedFlow = MutableStateFlow(false)
    private val accessibilityPromptFlow = MutableStateFlow<String?>(null)
    private val installedAppsFlow = MutableStateFlow<List<LaunchableAppInfo>>(emptyList())
    private val loadingAppsFlow = MutableStateFlow(false)
    private var pendingAction: ProtectedAction? = null
    private var pendingProtectedBlock: (suspend () -> Unit)? = null
    private val authRequestCounter = MutableStateFlow(0)
    private val oneSecondTicker = flow {
        while (true) {
            emit(Unit)
            delay(1_000L)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val usageForEffectiveDate = trackingEngine.liveState
        .map { live ->
            live.effectiveDate.ifBlank {
                DateKeyUtils.dateKeyFromEpochMillis(wallClock.nowMs(), wallClock.zone())
            }
        }
        .distinctUntilChanged()
        .flatMapLatest { date -> usageRepository.observeUsageForDate(date) }

    val uiState: StateFlow<AppLimitsUiState> = combine(
        trackingEngine.liveState,
        usageRepository.observeTrackedApps(),
        usageForEffectiveDate,
        lockRepository.observeLockStates(),
        settingsDataStore.settings,
        combine(installedAppsFlow, loadingAppsFlow) { list, loading -> list to loading },
        combine(messageFlow, blockedFlow, accessibilityPromptFlow) { msg, blk, acc -> Triple(msg, blk, acc) },
        combine(authRequestCounter, oneSecondTicker) { count, _ -> count },
    ) { values ->
        val live = values[0] as TrackingLiveState
        @Suppress("UNCHECKED_CAST")
        val apps = values[1] as List<TrackedApp>
        @Suppress("UNCHECKED_CAST")
        val usages = (values[2] as List<DailyUsage>).associateBy { it.packageName }
        @Suppress("UNCHECKED_CAST")
        val locks = (values[3] as List<LockState>).associateBy { it.packageName }
        val settings = values[4] as AppSettings
        @Suppress("UNCHECKED_CAST")
        val installedPair = values[5] as Pair<List<LaunchableAppInfo>, Boolean>
        @Suppress("UNCHECKED_CAST")
        val uiFlags = values[6] as Triple<String?, Boolean, String?>
        val msg = uiFlags.first
        val blocked = uiFlags.second
        val promptApp = uiFlags.third

        val nowElapsed = elapsedClock.nowMs()
        val nowWall = wallClock.nowMs()
        val zone = wallClock.zone()
        val effDate = live.effectiveDate.ifBlank { DateKeyUtils.dateKeyFromEpochMillis(nowWall, zone) }
        val boot = bootInfo.bootCount()
        val observeOnly = BaselineCalculator.isObserveOnly(
            effDate,
            settings.installDateKey,
            settings.installTimestampMs,
            settings.skipObserveBaseline,
            zone,
        )

        val rows = apps.map { app ->
            val rel = settings.perAppReliability[app.packageName]
                ?: AppCatalog.findByPackage(app.packageName)?.defaultReliability
                ?: ScrollReliability.GOOD
            val mode = if (app.scrollLimit <= 0) {
                CountingMode.TIME_ONLY
            } else {
                CalibrationClassifier.resolveCountingMode(
                    settings.perAppCountingMode[app.packageName] ?: CountingMode.AUTO,
                    rel,
                )
            }
            val usage = usages[app.packageName]
            val liveSegMs = if (live.activeSupportedPackage == app.packageName && live.liveSegmentStartElapsed > 0L) {
                (nowElapsed - live.liveSegmentStartElapsed).coerceAtLeast(0L)
            } else {
                0L
            }
            val liveScrolls = live.liveScrollCounts[app.packageName] ?: 0
            val usedMs = EffectiveUsageCalculator.effectiveForegroundMs(usage) + liveSegMs
            val scrolls = (usage?.scrollCount ?: 0) + liveScrolls
            val lockState = locks[app.packageName]
            val locked = LimitEvaluator.isLocked(
                app = app,
                usage = usage,
                liveSegmentMs = liveSegMs,
                liveScrolls = liveScrolls,
                lockState = lockState,
                nowElapsedMs = nowElapsed,
                currentBootCount = boot,
                observeOnly = observeOnly,
                effectiveCountingMode = mode,
            )
            val unlockRemMs = LimitEvaluator.remainingUnlockMs(lockState, nowElapsed, boot)
            AppLimitRowState(
                app = app,
                isBuiltIn = AppCatalog.isSupported(app.packageName),
                effectiveCountingMode = mode,
                usedMsToday = usedMs,
                scrollsToday = scrolls,
                isLocked = locked,
                observeOnly = observeOnly,
                unlockMinutesRemaining = unlockRemMs?.let { ((it + 59_999L) / 60_000L).toInt() },
            )
        }

        val pendingAuthCallback: (() -> Unit)? = pendingProtectedBlock?.let { block ->
            val act = pendingAction ?: ProtectedAction.RAISE_LIMIT
            {
                viewModelScope.launch {
                    settingsGateHolder.gate.grantSession()
                    val res = settingsGateHolder.gate.executeProtected(
                        act,
                        DeviceAuthHelper.isDeviceSecure(context),
                    ) { block() }
                    pendingProtectedBlock = null
                    pendingAction = null
                    authRequestCounter.value += 1
                    if (res.isSuccess) {
                        trackingEngine.onLimitsOrSettingsChanged()
                        messageFlow.value = "Limit settings updated"
                    }
                }
            }
        }
        AppLimitsUiState(
            rows = rows,
            installedApps = installedPair.first,
            loadingInstalledApps = installedPair.second,
            observeOnly = observeOnly,
            statusMessage = msg,
            requiresAuthFor = pendingAuthCallback,
            blockedNoDeviceLock = blocked,
            promptAccessibilityForApp = promptApp,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), AppLimitsUiState())

    fun loadInstalledApps() {
        viewModelScope.launch {
            loadingAppsFlow.value = true
            val list = withContext(Dispatchers.IO) {
                installedAppsProvider.loadLaunchableApps()
            }
            installedAppsFlow.value = list
            loadingAppsFlow.value = false
        }
    }

    fun addCustomApp(
        appInfo: LaunchableAppInfo,
        restrictTime: Boolean,
        timeLimitMin: Int,
        restrictScrolls: Boolean,
        scrollLimit: Int,
    ) {
        if (!restrictTime && !restrictScrolls) return
        val safeTime = if (restrictTime) timeLimitMin.coerceIn(1, 720) else 0
        val safeScroll = if (restrictScrolls) scrollLimit.coerceIn(1, 10_000) else 0

        viewModelScope.launch {
            usageRepository.addOrUpdateTrackedApp(
                TrackedApp(
                    packageName = appInfo.packageName,
                    label = appInfo.label,
                    timeLimitMin = safeTime,
                    scrollLimit = safeScroll,
                    enabled = true,
                ),
            )
            trackingEngine.onLimitsOrSettingsChanged()
            messageFlow.value = "${appInfo.label} added"
            if (!isAccessibilityEnabled()) {
                accessibilityPromptFlow.value = appInfo.label
            }
        }
    }

    fun saveLimits(
        app: TrackedApp,
        restrictTime: Boolean,
        newTimeMin: Int,
        restrictScrolls: Boolean,
        newScrollLimit: Int,
    ) {
        if (!restrictTime && !restrictScrolls) return
        val safeTime = if (restrictTime) newTimeMin.coerceIn(1, 720) else 0
        val safeScroll = if (restrictScrolls) newScrollLimit.coerceIn(1, 10_000) else 0

        val timeRelaxed = (app.timeLimitMin > 0 && safeTime == 0) ||
            (safeTime > 0 && app.timeLimitMin > 0 && safeTime > app.timeLimitMin)
        val scrollRelaxed = (app.scrollLimit > 0 && safeScroll == 0) ||
            (safeScroll > 0 && app.scrollLimit > 0 && safeScroll > app.scrollLimit)
        val isRaising = timeRelaxed || scrollRelaxed

        val writeAction: suspend () -> Unit = {
            usageRepository.updateLimits(app.packageName, safeTime, safeScroll)
            trackingEngine.onLimitsOrSettingsChanged()
        }

        if (!isRaising) {
            viewModelScope.launch {
                settingsGateHolder.gate.executeProtected(ProtectedAction.LOWER_LIMIT, true) {
                    writeAction()
                }
                messageFlow.value = "${app.label} limit updated"
                if (app.enabled && !isAccessibilityEnabled()) {
                    accessibilityPromptFlow.value = app.label
                }
            }
            return
        }

        executeGated(ProtectedAction.RAISE_LIMIT) {
            writeAction()
            if (app.enabled && !isAccessibilityEnabled()) {
                accessibilityPromptFlow.value = app.label
            }
        }
    }

    fun removeCustomApp(app: TrackedApp) {
        if (AppCatalog.isSupported(app.packageName)) return
        executeGated(ProtectedAction.DISABLE_APP) {
            usageRepository.removeCustomApp(app.packageName)
            trackingEngine.onLimitsOrSettingsChanged()
            messageFlow.value = "${app.label} removed"
        }
    }

    fun setAppEnabled(app: TrackedApp, enabled: Boolean) {
        val writeAction: suspend () -> Unit = {
            usageRepository.setAppEnabled(app.packageName, enabled)
            trackingEngine.onLimitsOrSettingsChanged()
        }
        if (enabled) {
            viewModelScope.launch {
                writeAction()
                messageFlow.value = "${app.label} limit enabled"
                if (!isAccessibilityEnabled()) {
                    accessibilityPromptFlow.value = app.label
                }
            }
        } else {
            executeGated(ProtectedAction.DISABLE_APP, writeAction)
        }
    }

    private fun executeGated(action: ProtectedAction, writeBlock: suspend () -> Unit) {
        val secure = DeviceAuthHelper.isDeviceSecure(context)
        when (settingsGateHolder.gate.requireAuth(action, secure)) {
            GateDecision.Allowed -> viewModelScope.launch {
                settingsGateHolder.gate.executeProtected(action, secure) { writeBlock() }
                messageFlow.value = "Limit settings saved"
            }
            GateDecision.RequiresBiometric -> {
                pendingAction = action
                pendingProtectedBlock = writeBlock
                authRequestCounter.value += 1
            }
            GateDecision.BlockedNoDeviceLock -> {
                blockedFlow.value = true
            }
        }
    }

    fun clearAuthRequest() {
        pendingAction = null
        pendingProtectedBlock = null
        authRequestCounter.value += 1
    }

    fun dismissBlocked() {
        blockedFlow.value = false
    }

    fun dismissAccessibilityPrompt() {
        accessibilityPromptFlow.value = null
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val expectedShort = ComponentName(context.packageName, ScrollixAccessibilityService::class.java.name).flattenToShortString()
        val expectedFull = ComponentName(context.packageName, ScrollixAccessibilityService::class.java.name).flattenToString()
        return enabled.split(':').any { it.trim() == expectedShort || it.trim() == expectedFull }
    }

    fun onLeaveScreen() {
        settingsGateHolder.gate.invalidateSession()
        pendingAction = null
        pendingProtectedBlock = null
    }
}
