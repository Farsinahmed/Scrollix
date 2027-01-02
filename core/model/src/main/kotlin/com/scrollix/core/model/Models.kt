package com.scrollix.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ScrollReliability {
    GOOD,
    APPROXIMATE,
    UNRELIABLE,
}

@Serializable
enum class ClockStatus {
    NORMAL,
    CLOCK_SUSPECT,
}

@Serializable
enum class TrackingHealthState {
    OK,
    SERVICE_DISABLED,
    SERVICE_NOT_RUNNING,
}

enum class UnlockFlowState {
    AUTH_PENDING,
    AUTH_FAILED,
    AUTH_CANCELLED,
    AUTH_LOCKED_OUT,
    AUTH_OK,
    REASON_PENDING,
    UNLOCKED,
}

sealed interface BootstrapHint {
    data class Supported(val packageName: String) : BootstrapHint
    data object OtherApp : BootstrapHint
    data object None : BootstrapHint
}

@Serializable
data class TrackedApp(
    val packageName: String,
    val label: String,
    val timeLimitMin: Int,
    val scrollLimit: Int,
    val enabled: Boolean,
)

@Serializable
data class DailyUsage(
    val date: String,
    val packageName: String,
    val accessibilityMs: Long,
    val systemMs: Long? = null,
    val a11yMsAtReconcile: Long? = null,
    val reconciledAtElapsed: Long? = null,
    val scrollCount: Int = 0,
    val trackingGapMs: Long = 0L,
)

@Serializable
data class ScrollSession(
    val id: Long = 0,
    val packageName: String,
    val date: String,
    val startTs: Long,
    val endTs: Long,
    val scrollCount: Int,
)

@Serializable
enum class LimitTriggerReason {
    TIME,
    REELS,
}

@Serializable
data class LockExtensionGrant(
    val dateKey: String,
    val bootCount: Int,
    val unlockedUntilScrolls: Int? = null,
    val extensionBaselineScrolls: Int? = null,
)

/**
 * Stores only unlock window state; actual lock status is derived from usage vs limit and elapsed unlock window.
 */
@Serializable
data class LockState(
    val packageName: String,
    val unlockedUntilElapsed: Long,
    val bootCount: Int,
)

@Serializable
data class FlushCheckpoint(
    val id: Int = SINGLETON_ID,
    val lastSeenWallMs: Long,
    val lastSeenElapsedMs: Long,
    val lastSeenDate: String,
    val lastSeenBootCount: Int,
    val heartbeatElapsedMs: Long,
    val openSessionPackage: String? = null,
    val openSessionStartTs: Long = 0L,
    val openSessionStartElapsed: Long = 0L,
    val openSessionScrolls: Int = 0,
    val clockSuspect: Boolean = false,
    val lastMaintenanceSkipReason: String? = null,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}

@Serializable
data class LockedInterval(
    val id: Long = 0,
    val packageName: String,
    val date: String,
    val startTs: Long,
    val endTs: Long,
)

@Serializable
enum class UnlockReasonType(val label: String) {
    STUDY("Study"),
    COMMUNICATION("Communication"),
    ENTERTAINMENT("Entertainment"),
    OTHER("Other"),
}

@Serializable
data class UnlockReason(
    val id: Long = 0,
    val packageName: String,
    val date: String,
    val reason: UnlockReasonType,
    val note: String?,
    val ts: Long,
)

@Serializable
data class Baseline(
    val packageName: String,
    val avgDailyMs: Long,
    val avgDailyScrolls: Int,
    val finalizedOn: String,
    val unavailable: Boolean = false,
)

@Serializable
data class WeeklyReport(
    val weekStart: String,
    val totalMs: Long,
    val savedMs: Long?,
    val scrollsAvoided: Int?,
    val focusMs: Long,
    val trackedDays: Int,
    val deltaTotalPct: Double?,
    val deltaSavedPct: Double?,
    val deltaScrollsPct: Double?,
    val deltaFocusPct: Double?,
)

@Serializable
data class AppSettings(
    val unlockDurationMin: Int = DEFAULT_UNLOCK_DURATION_MIN,
    val breakReminderMin: Int = DEFAULT_BREAK_REMINDER_MIN,
    val breakGapSeconds: Int = DEFAULT_BREAK_GAP_SECONDS,
    val breakSnoozeMin: Int = DEFAULT_BREAK_SNOOZE_MIN,
    val warningThresholds: List<Int> = DEFAULT_WARNING_THRESHOLDS,
    val perAppScrollDebounceMs: Map<String, Long> = emptyMap(),
    val perAppMinVerticalDeltaPx: Map<String, Int> = emptyMap(),
    val perAppAllowUnknownDirection: Map<String, Boolean> = emptyMap(),
    val perAppCountingMode: Map<String, CountingMode> = emptyMap(),
    val perAppReliability: Map<String, ScrollReliability> = emptyMap(),
    val perAppLockExtensions: Map<String, LockExtensionGrant> = emptyMap(),
    val skipObserveBaseline: Boolean = true,
    val installTimestampMs: Long = 0L,
    val installDateKey: String = "",
    val onboardingCompleted: Boolean = false,
    val floatingShortcutEnabled: Boolean = false,
) {
    companion object {
        const val DEFAULT_UNLOCK_DURATION_MIN = 10
        const val DEFAULT_BREAK_REMINDER_MIN = 15
        const val DEFAULT_BREAK_GAP_SECONDS = 30
        const val DEFAULT_BREAK_SNOOZE_MIN = 10
        val DEFAULT_WARNING_THRESHOLDS = listOf(50, 80, 90, 100)
    }
}

@Serializable
enum class NotificationCategory {
    USAGE_WARNING,
    BREAK_REMINDER,
    LIMIT_LOCKED,
    WEEKLY_REPORT,
}

@Serializable
data class AppNotificationEntry(
    val id: String,
    val title: String,
    val body: String,
    val packageName: String? = null,
    val category: NotificationCategory,
    val timestampMs: Long,
    val isBreakReminder: Boolean = false,
)
