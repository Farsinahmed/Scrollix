package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.LimitTriggerReason
import com.scrollix.core.model.UnlockFlowState
import com.scrollix.core.model.UnlockReasonType
import java.util.UUID

data class UnlockToken(
    val packageName: String,
    val createdElapsedMs: Long,
    val nonce: String,
    val requestedExtensionMin: Int? = null,
    val triggerReason: LimitTriggerReason = LimitTriggerReason.TIME,
) {
    val requestCode: Int
        get() = requestCodeForNonce(nonce)

    companion object {
        fun requestCodeForNonce(nonce: String): Int = nonce.hashCode() and 0x7fffffff
    }
}

/**
 * In-memory single-use unlock token and flow state machine.
 */
class UnlockTokenManager(
    private val elapsedClock: ElapsedClock,
    private val nonceProvider: () -> String = { UUID.randomUUID().toString() },
) {
    private var activeToken: UnlockToken? = null
    private var currentFlowState: UnlockFlowState? = null
    private var activePackage: String? = null
    private var activeRequestedExtensionMin: Int? = null
    private var activeTriggerReason: LimitTriggerReason = LimitTriggerReason.TIME

    fun createToken(
        packageName: String,
        requestedExtensionMin: Int? = null,
        triggerReason: LimitTriggerReason = LimitTriggerReason.TIME,
    ): UnlockToken {
        val validExt = requestedExtensionMin?.takeIf { it == 5 || it == 10 }
        val token = UnlockToken(
            packageName = packageName,
            createdElapsedMs = elapsedClock.nowMs(),
            nonce = nonceProvider(),
            requestedExtensionMin = validExt,
            triggerReason = triggerReason,
        )
        activeToken = token
        return token
    }

    fun peekActiveToken(): UnlockToken? = activeToken

    fun consumeAndBeginAuth(
        nonce: String?,
        isTrackedPackage: (String) -> Boolean = AppCatalog::isSupported,
        isPackageCurrentlyLocked: (String) -> Boolean,
    ): String? {
        val token = activeToken ?: return null
        // Tokens are single-use regardless of outcome.
        activeToken = null

        if (nonce.isNullOrBlank() || nonce != token.nonce) return null
        if (!isTrackedPackage(token.packageName)) return null
        val ageMs = elapsedClock.nowMs() - token.createdElapsedMs
        if (ageMs < 0L || ageMs > TOKEN_TTL_MS) return null
        if (!isPackageCurrentlyLocked(token.packageName)) return null

        activePackage = token.packageName
        activeRequestedExtensionMin = token.requestedExtensionMin
        activeTriggerReason = token.triggerReason
        currentFlowState = UnlockFlowState.AUTH_PENDING
        return token.packageName
    }

    fun flowState(): UnlockFlowState? = currentFlowState
    fun activeUnlockPackage(): String? = activePackage
    fun activeExtensionMin(): Int? = activeRequestedExtensionMin
    fun activeTriggerReason(): LimitTriggerReason = activeTriggerReason

    fun onAuthSucceeded() {
        if (currentFlowState == UnlockFlowState.AUTH_PENDING || currentFlowState == UnlockFlowState.AUTH_FAILED) {
            currentFlowState = UnlockFlowState.REASON_PENDING
        }
    }

    fun onAuthFailed() {
        if (currentFlowState == UnlockFlowState.AUTH_PENDING || currentFlowState == UnlockFlowState.AUTH_FAILED) {
            currentFlowState = UnlockFlowState.AUTH_FAILED
        }
    }

    fun onAuthCancelled() {
        currentFlowState = UnlockFlowState.AUTH_CANCELLED
        activePackage = null
        activeRequestedExtensionMin = null
        activeTriggerReason = LimitTriggerReason.TIME
    }

    fun onAuthLockedOut() {
        currentFlowState = UnlockFlowState.AUTH_LOCKED_OUT
    }

    fun submitReason(reason: UnlockReasonType?): Boolean {
        if (currentFlowState != UnlockFlowState.REASON_PENDING || reason == null || activePackage == null) {
            return false
        }
        currentFlowState = UnlockFlowState.UNLOCKED
        return true
    }

    fun discard() {
        activeToken = null
        currentFlowState = null
        activePackage = null
        activeRequestedExtensionMin = null
        activeTriggerReason = LimitTriggerReason.TIME
    }

    companion object {
        const val TOKEN_TTL_MS = 60_000L
    }
}

sealed interface UnlockLaunchDecision {
    data class SendPendingIntent(
        val packageName: String,
        val nonce: String,
        val inAppHint: String = IN_APP_HINT_TEXT,
    ) : UnlockLaunchDecision

    data class FallbackNotification(
        val packageName: String,
        val nonce: String,
        val overlayMessage: String = NOTIFICATION_FALLBACK_TEXT,
        val inAppHint: String = IN_APP_HINT_TEXT,
    ) : UnlockLaunchDecision

    data class InAppFallbackOnly(
        val packageName: String,
        val primaryMessage: String = IN_APP_HINT_TEXT,
    ) : UnlockLaunchDecision

    data object BlockedNoClick : UnlockLaunchDecision

    companion object {
        const val NOTIFICATION_FALLBACK_TEXT = "Open the Scrollix notification to unlock"
        const val IN_APP_HINT_TEXT = "Or open Scrollix and tap Unlock"
    }
}

/**
 * Pure 3-strategy launch decision engine:
 * Strategy 1: PendingIntent from overlay tap
 * Strategy 2: High-importance Unlock notification (skipped when notifications are denied)
 * Strategy 3: In-app Dashboard Unlock button (always available)
 */
object UnlockLaunchStrategy {
    const val RESUMED_TIMEOUT_MS = 1_500L

    fun decideInitial(
        packageName: String,
        nonce: String,
        spikeOverlayLaunchSupported: Boolean?,
        notificationsAllowed: Boolean,
        hasUserClick: Boolean,
    ): UnlockLaunchDecision {
        if (!hasUserClick) return UnlockLaunchDecision.BlockedNoClick
        return if (spikeOverlayLaunchSupported == false) {
            fallbackFromStrategy1(packageName, nonce, notificationsAllowed)
        } else {
            UnlockLaunchDecision.SendPendingIntent(packageName, nonce)
        }
    }

    fun fallbackFromStrategy1(
        packageName: String,
        nonce: String,
        notificationsAllowed: Boolean,
    ): UnlockLaunchDecision =
        if (notificationsAllowed) {
            UnlockLaunchDecision.FallbackNotification(packageName, nonce)
        } else {
            UnlockLaunchDecision.InAppFallbackOnly(packageName)
        }

    fun onResumedCheck(
        packageName: String,
        nonce: String,
        elapsedSinceSendMs: Long,
        reachedResumed: Boolean,
        notificationsAllowed: Boolean,
    ): UnlockLaunchDecision? {
        if (reachedResumed) return null
        if (elapsedSinceSendMs >= RESUMED_TIMEOUT_MS) {
            return fallbackFromStrategy1(packageName, nonce, notificationsAllowed)
        }
        return null
    }
}
