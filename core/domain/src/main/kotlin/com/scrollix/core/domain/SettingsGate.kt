package com.scrollix.core.domain

enum class ProtectedAction(val requiresAuth: Boolean) {
    RAISE_LIMIT(true),
    DISABLE_APP(true),
    CHANGE_UNLOCK_DURATION(true),
    DELETE_ALL_DATA(true),
    RESYNC_DATE_TRACKING(true),
    LOWER_LIMIT(false),
    START_ENFORCING_NOW(false),
    VIEW(false),
}

sealed interface GateDecision {
    data object Allowed : GateDecision
    data object RequiresBiometric : GateDecision
    data object BlockedNoDeviceLock : GateDecision
}

/**
 * Enforces biometric/device-credential authorization for relaxing limits or destructive settings actions.
 */
class SettingsGate(
    private val elapsedClock: ElapsedClock,
) {
    private var sessionExpiresAtElapsedMs: Long = Long.MIN_VALUE

    fun hasValidSession(): Boolean =
        elapsedClock.nowMs() < sessionExpiresAtElapsedMs

    fun grantSession() {
        sessionExpiresAtElapsedMs = elapsedClock.nowMs() + SESSION_DURATION_MS
    }

    fun invalidateSession() {
        sessionExpiresAtElapsedMs = Long.MIN_VALUE
    }

    fun requireAuth(
        action: ProtectedAction,
        isDeviceSecure: Boolean,
    ): GateDecision {
        if (!action.requiresAuth) return GateDecision.Allowed
        if (!isDeviceSecure) return GateDecision.BlockedNoDeviceLock
        return if (hasValidSession()) GateDecision.Allowed else GateDecision.RequiresBiometric
    }

    suspend fun <T> executeProtected(
        action: ProtectedAction,
        isDeviceSecure: Boolean,
        block: suspend () -> T,
    ): Result<T> {
        return when (requireAuth(action, isDeviceSecure)) {
            GateDecision.Allowed -> Result.success(block())
            GateDecision.RequiresBiometric ->
                Result.failure(IllegalStateException("Authentication required for $action"))
            GateDecision.BlockedNoDeviceLock ->
                Result.failure(IllegalStateException("Device lock screen must be enabled for $action"))
        }
    }

    companion object {
        const val SESSION_DURATION_MS = 120_000L
    }
}
