package com.scrollix.app.ui.unlock

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.ui.auth.DeviceAuthHelper
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.LockRepository
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.EffectiveUsageCalculator
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.UnlockFlowState
import com.scrollix.core.model.UnlockReasonType
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class UnlockUiState(
    val packageName: String = "",
    val appLabel: String = "",
    val usedMinutesToday: Long = 0L,
    val scrollsToday: Int = 0,
    val requestedExtensionMin: Int? = null,
    val flowState: UnlockFlowState? = null,
    val deviceSecure: Boolean = true,
    val lockoutMessage: String? = null,
    val authFailedHint: Boolean = false,
)

@HiltViewModel
class UnlockViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackingEngine: TrackingEngine,
    private val usageRepository: UsageRepository,
    private val lockRepository: LockRepository,
    private val settingsDataStore: SettingsDataStore,
    private val notificationHelper: NotificationHelper,
    private val wallClock: WallClock,
    private val elapsedClock: ElapsedClock,
    private val bootInfo: BootInfo,
) : ViewModel() {

    private val _uiState = MutableStateFlow(UnlockUiState())
    val uiState: StateFlow<UnlockUiState> = _uiState.asStateFlow()

    fun beginSession(nonce: String?): Boolean {
        val tokenMgr = trackingEngine.unlockTokenManager
        val pkg = tokenMgr.consumeAndBeginAuth(
            nonce = nonce,
            isTrackedPackage = { trackingEngine.isPackageTracked(it) },
        ) { candidate ->
            candidate in trackingEngine.liveState.value.lockedPackages
        } ?: return false

        val label = trackingEngine.resolveAppLabel(pkg)
        val secure = DeviceAuthHelper.isDeviceSecure(context)
        _uiState.value = UnlockUiState(
            packageName = pkg,
            appLabel = label,
            requestedExtensionMin = tokenMgr.activeExtensionMin(),
            flowState = tokenMgr.flowState(),
            deviceSecure = secure,
        )

        viewModelScope.launch {
            val effDate = trackingEngine.liveState.value.effectiveDate.ifBlank {
                DateKeyUtils.dateKeyFromEpochMillis(wallClock.nowMs(), wallClock.zone())
            }
            val row = usageRepository.getUsageForDate(effDate).firstOrNull { it.packageName == pkg }
            val ms = EffectiveUsageCalculator.effectiveForegroundMs(row)
            val scrolls = (row?.scrollCount ?: 0) + (trackingEngine.liveState.value.liveScrollCounts[pkg] ?: 0)
            _uiState.update {
                it.copy(usedMinutesToday = ms / 60_000L, scrollsToday = scrolls)
            }
        }
        return true
    }

    fun recheckSecurity() {
        _uiState.update { it.copy(deviceSecure = DeviceAuthHelper.isDeviceSecure(context)) }
    }

    fun onAuthSucceeded() {
        trackingEngine.unlockTokenManager.onAuthSucceeded()
        _uiState.update {
            it.copy(
                flowState = trackingEngine.unlockTokenManager.flowState(),
                authFailedHint = false,
            )
        }
    }

    fun onAuthFailed() {
        trackingEngine.unlockTokenManager.onAuthFailed()
        _uiState.update {
            it.copy(
                flowState = trackingEngine.unlockTokenManager.flowState(),
                authFailedHint = true,
            )
        }
    }

    fun onAuthCancelled() {
        trackingEngine.unlockTokenManager.onAuthCancelled()
        _uiState.update { it.copy(flowState = UnlockFlowState.AUTH_CANCELLED) }
    }

    fun onAuthLockedOut(message: String) {
        trackingEngine.unlockTokenManager.onAuthLockedOut()
        _uiState.update {
            it.copy(
                flowState = UnlockFlowState.AUTH_LOCKED_OUT,
                lockoutMessage = message,
            )
        }
    }

    fun selectExtensionMinutes(minutes: Int) {
        val valid = minutes.coerceIn(1, 60)
        _uiState.update { it.copy(requestedExtensionMin = valid, authFailedHint = false) }
    }

    fun onExtensionAuthSucceeded(
        minutes: Int,
        onUnlocked: (packageName: String) -> Unit,
    ) {
        val pkg = _uiState.value.packageName
        if (pkg.isBlank() || !DeviceAuthHelper.isDeviceSecure(context)) return
        val tokenMgr = trackingEngine.unlockTokenManager
        tokenMgr.onAuthSucceeded()
        if (!tokenMgr.submitReason(UnlockReasonType.OTHER)) return

        val safeMin = minutes.coerceIn(1, 60)
        viewModelScope.launch {
            val nowElapsed = elapsedClock.nowMs()
            val nowWall = wallClock.nowMs()
            val zone = wallClock.zone()
            val effDate = trackingEngine.liveState.value.effectiveDate.ifBlank {
                DateKeyUtils.dateKeyFromEpochMillis(nowWall, zone)
            }
            val unlockedUntilElapsed = nowElapsed + safeMin * 60_000L

            lockRepository.recordUnlockAndReason(
                packageName = pkg,
                unlockedUntilElapsed = unlockedUntilElapsed,
                bootCount = bootInfo.bootCount(),
                reason = UnlockReasonType.OTHER,
                note = "Extended ${safeMin}m",
                dateKey = effDate,
                wallTs = nowWall,
                zoneId = zone,
            )
            notificationHelper.cancelUnlockNotification()
            trackingEngine.onLimitsOrSettingsChanged()
            trackingEngine.unlockTokenManager.discard()
            _uiState.update { it.copy(flowState = UnlockFlowState.UNLOCKED) }
            onUnlocked(pkg)
        }
    }

    fun submitReasonAndUnlock(
        reason: UnlockReasonType,
        note: String?,
        onUnlocked: (packageName: String) -> Unit,
    ) {
        val pkg = _uiState.value.packageName
        if (!trackingEngine.unlockTokenManager.submitReason(reason)) return

        viewModelScope.launch {
            val settings = settingsDataStore.current()
            val nowElapsed = elapsedClock.nowMs()
            val nowWall = wallClock.nowMs()
            val zone = wallClock.zone()
            val effDate = trackingEngine.liveState.value.effectiveDate.ifBlank {
                DateKeyUtils.dateKeyFromEpochMillis(nowWall, zone)
            }
            val unlockedUntilElapsed = nowElapsed + settings.unlockDurationMin * 60_000L

            lockRepository.recordUnlockAndReason(
                packageName = pkg,
                unlockedUntilElapsed = unlockedUntilElapsed,
                bootCount = bootInfo.bootCount(),
                reason = reason,
                note = if (reason == UnlockReasonType.OTHER) note else null,
                dateKey = effDate,
                wallTs = nowWall,
                zoneId = zone,
            )
            notificationHelper.cancelUnlockNotification()
            trackingEngine.onLimitsOrSettingsChanged()
            trackingEngine.unlockTokenManager.discard()
            _uiState.update { it.copy(flowState = UnlockFlowState.UNLOCKED) }
            onUnlocked(pkg)
        }
    }

    fun discardOnLeave() {
        trackingEngine.unlockTokenManager.discard()
    }
}
