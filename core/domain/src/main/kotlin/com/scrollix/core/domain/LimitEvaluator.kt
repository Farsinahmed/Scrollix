package com.scrollix.core.domain

import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.LimitTriggerReason
import com.scrollix.core.model.LockExtensionGrant
import com.scrollix.core.model.LockState
import com.scrollix.core.model.TrackedApp

object EffectiveUsageCalculator {
    const val RECONCILE_DRIFT_THRESHOLD_MS = 15_000L

    /**
     * Single source of truth: foreground session time measured by the Accessibility tracker.
     */
    fun effectiveForegroundMs(row: DailyUsage?): Long =
        (row?.accessibilityMs ?: 0L).coerceAtLeast(0L)

    fun liveUsedMs(
        row: DailyUsage?,
        liveSegmentMs: Long,
    ): Long = effectiveForegroundMs(row) + liveSegmentMs.coerceAtLeast(0L)
}

/**
 * Pure derived lock-state and Doze-safe timer evaluator. Never stores a separate locked boolean.
 */
object LimitEvaluator {

    private fun isExtensionDateValid(
        extensionGrant: LockExtensionGrant?,
        effectiveDate: String?,
        currentBootCount: Int,
    ): Boolean {
        if (extensionGrant == null) return true
        if (extensionGrant.bootCount != currentBootCount) return false
        return effectiveDate.isNullOrBlank() || extensionGrant.dateKey == effectiveDate
    }

    fun isInUnlockWindow(
        lockState: LockState?,
        nowElapsedMs: Long,
        currentBootCount: Int,
        extensionGrant: LockExtensionGrant? = null,
        effectiveDate: String? = null,
    ): Boolean {
        if (lockState == null) return false
        if (lockState.bootCount != currentBootCount || nowElapsedMs >= lockState.unlockedUntilElapsed) {
            return false
        }
        return isExtensionDateValid(extensionGrant, effectiveDate, currentBootCount)
    }

    fun isInScrollExtensionWindow(
        totalScrolls: Int,
        extensionGrant: LockExtensionGrant?,
        currentBootCount: Int,
        effectiveDate: String?,
    ): Boolean {
        val untilScrolls = extensionGrant?.unlockedUntilScrolls ?: return false
        if (!isExtensionDateValid(extensionGrant, effectiveDate, currentBootCount)) return false
        return totalScrolls < untilScrolls
    }

    fun activeLockReason(
        app: TrackedApp,
        usage: DailyUsage?,
        liveSegmentMs: Long,
        liveScrolls: Int,
        lockState: LockState?,
        nowElapsedMs: Long,
        currentBootCount: Int,
        observeOnly: Boolean,
        effectiveCountingMode: CountingMode,
        extensionGrant: LockExtensionGrant? = null,
        effectiveDate: String? = null,
    ): LimitTriggerReason? {
        if (observeOnly || !app.enabled) return null

        val usedMs = EffectiveUsageCalculator.liveUsedMs(usage, liveSegmentMs)
        val timeLimitMs = app.timeLimitMin.coerceAtLeast(0) * 60_000L
        val timeHit = timeLimitMs > 0L && usedMs >= timeLimitMs

        val totalScrolls = (usage?.scrollCount ?: 0) + liveScrolls.coerceAtLeast(0)
        val scrollHit = effectiveCountingMode != CountingMode.TIME_ONLY &&
            app.scrollLimit > 0 &&
            totalScrolls >= app.scrollLimit

        val inTimeWindow = isInUnlockWindow(
            lockState = lockState,
            nowElapsedMs = nowElapsedMs,
            currentBootCount = currentBootCount,
            extensionGrant = extensionGrant,
            effectiveDate = effectiveDate,
        )
        val inScrollWindow = isInScrollExtensionWindow(
            totalScrolls = totalScrolls,
            extensionGrant = extensionGrant,
            currentBootCount = currentBootCount,
            effectiveDate = effectiveDate,
        )

        if (timeHit && !inTimeWindow) {
            return LimitTriggerReason.TIME
        }
        if (scrollHit && !inScrollWindow && !inTimeWindow) {
            return LimitTriggerReason.REELS
        }
        return null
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
        extensionGrant: LockExtensionGrant? = null,
        effectiveDate: String? = null,
    ): Boolean = activeLockReason(
        app = app,
        usage = usage,
        liveSegmentMs = liveSegmentMs,
        liveScrolls = liveScrolls,
        lockState = lockState,
        nowElapsedMs = nowElapsedMs,
        currentBootCount = currentBootCount,
        observeOnly = observeOnly,
        effectiveCountingMode = effectiveCountingMode,
        extensionGrant = extensionGrant,
        effectiveDate = effectiveDate,
    ) != null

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
        extensionGrant: LockExtensionGrant? = null,
        effectiveDate: String? = null,
    ): Long? {
        if (observeOnly || !app.enabled || app.timeLimitMin <= 0) return null
        if (isInUnlockWindow(lockState, nowElapsedMs, currentBootCount, extensionGrant, effectiveDate)) return null
        val limitMs = app.timeLimitMin * 60_000L
        val usedMs = EffectiveUsageCalculator.liveUsedMs(usage, liveSegmentMs)
        return (limitMs - usedMs).coerceAtLeast(0L)
    }

    fun remainingUnlockMs(
        lockState: LockState?,
        nowElapsedMs: Long,
        currentBootCount: Int,
        extensionGrant: LockExtensionGrant? = null,
        effectiveDate: String? = null,
    ): Long? {
        if (!isInUnlockWindow(lockState, nowElapsedMs, currentBootCount, extensionGrant, effectiveDate)) return null
        return (lockState!!.unlockedUntilElapsed - nowElapsedMs).coerceAtLeast(0L)
    }
}
