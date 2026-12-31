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
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.WallClock
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.LimitTriggerReason
import com.scrollix.core.model.LockExtensionGrant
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
    val sessionNonce: String = "",
    val packageName: String = "",
    val appLabel: String = "",
    val usedMinutesToday: Long = 0L,
    val usedSecondsRemainder: Long = 0L,
    val scrollsToday: Int = 0,
    val triggerReason: LimitTriggerReason = LimitTriggerReason.TIME,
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
        val snapItem = trackingEngine.usageSnapshot.value.apps.firstOrNull { it.packageName == pkg }
        val triggerReason = snapItem?.lockReason ?: tokenMgr.activeTriggerReason()
        val totalSec = (snapItem?.usedMs ?: 0L) / 1000L
        _uiState.value = UnlockUiState(
            sessionNonce = nonce.orEmpty(),
            packageName = pkg,
            appLabel = label,
            usedMinutesToday = totalSec / 60L,
            usedSecondsRemainder = totalSec % 60L,
            scrollsToday = snapItem?.scrollCount ?: 0,
            triggerReason = triggerReason,
            requestedExtensionMin = tokenMgr.activeExtensionMin(),
            flowState = tokenMgr.flowState(),
            deviceSecure = secure,
        )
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
        amount: Int,
        onUnlocked: (packageName: String) -> Unit,
    ) {
        val pkg = _uiState.value.packageName
        if (pkg.isBlank() || !DeviceAuthHelper.isDeviceSecure(context)) return
        val tokenMgr = trackingEngine.unlockTokenManager
        tokenMgr.onAuthSucceeded()
        if (!tokenMgr.submitReason(UnlockReasonType.OTHER)) return

        val safeAmount = amount.coerceIn(1, 60)
        val reason = _uiState.value.triggerReason
        viewModelScope.launch {
            trackingEngine.flushNow()
            val nowElapsed = elapsedClock.nowMs()
            val nowWall = wallClock.nowMs()
            val zone = wallClock.zone()
            val effDate = trackingEngine.liveState.value.effectiveDate.ifBlank {
                DateKeyUtils.dateKeyFromEpochMillis(nowWall, zone)
            }
            val boot = bootInfo.bootCount()
            val currentScrolls = trackingEngine.getCurrentScrollCount(pkg)

            val unlockedUntilElapsed = if (reason == LimitTriggerReason.TIME) {
                nowElapsed + safeAmount * 60_000L
            } else {
                0L
            }
            val extensionGrant = if (reason == LimitTriggerReason.REELS) {
                LockExtensionGrant(
                    dateKey = effDate,
                    bootCount = boot,
                    unlockedUntilScrolls = currentScrolls + safeAmount,
                    extensionBaselineScrolls = currentScrolls,
                )
            } else {
                LockExtensionGrant(
                    dateKey = effDate,
                    bootCount = boot,
                    unlockedUntilScrolls = null,
                    extensionBaselineScrolls = null,
                )
            }
            val noteText = if (reason == LimitTriggerReason.REELS) {
                "Extended +$safeAmount reels"
            } else {
                "Extended ${safeAmount}m"
            }

            settingsDataStore.setLockExtensionGrant(pkg, extensionGrant)
            lockRepository.recordUnlockAndReason(
                packageName = pkg,
                unlockedUntilElapsed = unlockedUntilElapsed,
                bootCount = boot,
                reason = UnlockReasonType.OTHER,
                note = noteText,
                dateKey = effDate,
                wallTs = nowWall,
                zoneId = zone,
            )
            notificationHelper.cancelUnlockNotification()
            trackingEngine.onExtensionGranted(pkg)
            trackingEngine.unlockTokenManager.discard()
            _uiState.update { it.copy(flowState = UnlockFlowState.UNLOCKED) }
            onUnlocked(trackingEngine.resolveReturnLaunchPackage(pkg))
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

            val boot = bootInfo.bootCount()
            settingsDataStore.setLockExtensionGrant(
                pkg,
                LockExtensionGrant(dateKey = effDate, bootCount = boot, unlockedUntilScrolls = null),
            )
            lockRepository.recordUnlockAndReason(
                packageName = pkg,
                unlockedUntilElapsed = unlockedUntilElapsed,
                bootCount = boot,
                reason = reason,
                note = if (reason == UnlockReasonType.OTHER) note else null,
                dateKey = effDate,
                wallTs = nowWall,
                zoneId = zone,
            )
            notificationHelper.cancelUnlockNotification()
            trackingEngine.refreshSnapshotNow()
            trackingEngine.unlockTokenManager.discard()
            _uiState.update { it.copy(flowState = UnlockFlowState.UNLOCKED) }
            onUnlocked(trackingEngine.resolveReturnLaunchPackage(pkg))
        }
    }

    fun discardOnLeave() {
        trackingEngine.unlockTokenManager.discard()
    }
}
