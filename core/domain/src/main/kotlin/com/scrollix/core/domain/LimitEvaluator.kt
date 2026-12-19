package com.scrollix.core.domain

import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.LockState
import com.scrollix.core.model.TrackedApp
import kotlin.math.abs

object EffectiveUsageCalculator {
    const val RECONCILE_DRIFT_THRESHOLD_MS = 15_000L

    fun effectiveForegroundMs(row: DailyUsage?): Long {
        if (row == null) return 0L
        val sys = row.systemMs ?: return row.accessibilityMs
        val snapshot = row.a11yMsAtReconcile ?: 0L
        return if (abs(sys - snapshot) <= RECONCILE_DRIFT_THRESHOLD_MS) {
            row.accessibilityMs
        } else {
            (sys + (row.accessibilityMs - snapshot)).coerceAtLeast(0L)
        }
    }

    fun liveUsedMs(
        row: DailyUsage?,
        liveSegmentMs: Long,
    ): Long = effectiveForegroundMs(row) + liveSegmentMs.coerceAtLeast(0L)
}

/**
 * Pure derived lock-state and Doze-safe timer evaluator. Never stores a separate locked boolean.
 */
object LimitEvaluator {

    fun isInUnlockWindow(
        lockState: LockState?,
        nowElapsedMs: Long,
        currentBootCount: Int,
    ): Boolean {
        if (lockState == null) return false
        return lockState.bootCount == currentBootCount && nowElapsedMs < lockState.unlockedUntilElapsed
    }

    fun isLimitExceeded(
        app: TrackedApp,
        usage: DailyUsage?,
        liveSegmentMs: Long,
        liveScrolls: Int,
        effectiveCountingMode: CountingMode,
    ): Boolean {
        if (!app.enabled) return false
        val usedMs = EffectiveUsageCalculator.liveUsedMs(usage, liveSegmentMs)
        val timeLimitMs = app.timeLimitMin.coerceAtLeast(0) * 60_000L
        val timeHit = timeLimitMs > 0L && usedMs >= timeLimitMs
        val scrollHit = effectiveCountingMode != CountingMode.TIME_ONLY &&
            app.scrollLimit > 0 &&
            ((usage?.scrollCount ?: 0) + liveScrolls.coerceAtLeast(0)) >= app.scrollLimit
        return timeHit || scrollHit
    }

    fun isLocked(
        app: TrackedApp,
        usage: DailyUsage?,
        liveSegmentMs: Long,
        liveScrolls: Int,
        lockState: LockState?,
        nowElapsedMs: Long,
        currentBootCount: Int,
        observeOnly: Boolean,
        effectiveCountingMode: CountingMode,
    ): Boolean {
        if (observeOnly || !app.enabled) return false
        if (!isLimitExceeded(app, usage, liveSegmentMs, liveScrolls, effectiveCountingMode)) return false
        return !isInUnlockWindow(lockState, nowElapsedMs, currentBootCount)
    }

    /**
     * Computes remaining ms until the time limit is reached, or null if not applicable / already exceeded / observeOnly.
     */
    fun remainingTimeUntilLockMs(
        app: TrackedApp,
        usage: DailyUsage?,
        liveSegmentMs: Long,
        lockState: LockState?,
        nowElapsedMs: Long,
        currentBootCount: Int,
        observeOnly: Boolean,
    ): Long? {
        if (observeOnly || !app.enabled || app.timeLimitMin <= 0) return null
        if (isInUnlockWindow(lockState, nowElapsedMs, currentBootCount)) return null
        val limitMs = app.timeLimitMin * 60_000L
        val usedMs = EffectiveUsageCalculator.liveUsedMs(usage, liveSegmentMs)
        return (limitMs - usedMs).coerceAtLeast(0L)
    }

    fun remainingUnlockMs(
        lockState: LockState?,
        nowElapsedMs: Long,
        currentBootCount: Int,
    ): Long? {
        if (!isInUnlockWindow(lockState, nowElapsedMs, currentBootCount)) return null
        return (lockState!!.unlockedUntilElapsed - nowElapsedMs).coerceAtLeast(0L)
    }
}
