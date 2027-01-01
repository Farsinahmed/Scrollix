package com.scrollix.core.model

/**
 * Raw numeric scroll sample extracted from an AccessibilityEvent with zero content access.
 */
data class ScrollSample(
    val packageName: String,
    val elapsedMs: Long,
    val dx: Int,
    val dy: Int,
    val viewId: String? = null,
    val fromIndex: Int = -1,
    val isWeb: Boolean = false,
)

enum class ScrollDirection {
    VERTICAL,
    HORIZONTAL,
    DIAGONAL,
    UNKNOWN,
}

enum class CountingMode {
    AUTO,
    SCROLL_AND_TIME,
    TIME_ONLY,
}

/**
 * Per-app scroll burst and continuous session thresholds without reading view content.
 */
data class ScrollThresholdConfig(
    val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    val burstWindowMs: Long = DEFAULT_BURST_WINDOW_MS,
    val minEventsInBurst: Int = DEFAULT_MIN_EVENTS_IN_BURST,
    val sessionGapThresholdMs: Long = DEFAULT_SESSION_GAP_MS,
    val minVerticalDeltaPx: Int = DEFAULT_MIN_VERTICAL_DELTA_PX,
    val allowUnknownDirection: Boolean = true,
    val countingMode: CountingMode = CountingMode.AUTO,
    val approximate: Boolean = false,
    val settleGapMs: Long = 0L,
    val requiredViewId: String? = null,
    val countForwardOnly: Boolean = false,
    val requirePagerIndexAdvance: Boolean = false,
) {
    companion object {
        const val DEFAULT_DEBOUNCE_MS = 400L
        const val DEFAULT_SETTLE_GAP_MS = 320L
        const val MIN_DEBOUNCE_MS = 100L
        const val MAX_DEBOUNCE_MS = 2_000L
        const val DEFAULT_BURST_WINDOW_MS = 5_000L
        const val DEFAULT_MIN_EVENTS_IN_BURST = 2
        const val DEFAULT_SESSION_GAP_MS = 30_000L
        const val DEFAULT_MIN_VERTICAL_DELTA_PX = 40
    }
}

/**
 * Neutral system packages that must not end an active foreground session when shown transiently.
 */
object NeutralWindowConfig {
    val staticNeutralPackages: Set<String> = setOf(
        "com.android.systemui",
        "android",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.samsung.android.permissioncontroller",
    )

    fun isNeutralPackage(
        packageName: String?,
        activeImePackage: String?,
    ): Boolean {
        if (packageName.isNullOrBlank()) return true
        if (packageName in staticNeutralPackages) return true
        if (!activeImePackage.isNullOrBlank() && packageName == activeImePackage) return true
        return false
    }
}
