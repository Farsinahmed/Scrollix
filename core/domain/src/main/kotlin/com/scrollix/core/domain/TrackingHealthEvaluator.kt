package com.scrollix.core.domain

import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.FlushCheckpoint
import com.scrollix.core.model.TrackedApp
import com.scrollix.core.model.TrackingHealthState

object TrackingHealthEvaluator {
    const val HEARTBEAT_STALE_MS = 60_000L

    fun evaluate(
        serviceEnabledInSettings: Boolean,
        isScreenOff: Boolean,
        heartbeatElapsedMs: Long,
        heartbeatBootCount: Int,
        nowElapsedMs: Long,
        currentBootCount: Int,
    ): TrackingHealthState {
        if (!serviceEnabledInSettings) return TrackingHealthState.SERVICE_DISABLED
        if (isScreenOff) return TrackingHealthState.OK
        if (heartbeatElapsedMs <= 0L || heartbeatBootCount != currentBootCount) {
            return TrackingHealthState.SERVICE_NOT_RUNNING
        }
        val age = (nowElapsedMs - heartbeatElapsedMs).coerceAtLeast(0L)
        return if (age >= HEARTBEAT_STALE_MS) {
            TrackingHealthState.SERVICE_NOT_RUNNING
        } else {
            TrackingHealthState.OK
        }
    }
}

object TrackingGapCalculator {
    const val GAP_THRESHOLD_MS = 120_000L

    data class GapResult(
        val discardOpenSession: Boolean,
        val trackingGapMsToAdd: Long,
    )

    fun evaluateRestartGap(
        checkpoint: FlushCheckpoint?,
        nowWallMs: Long,
        nowElapsedMs: Long,
        currentBootCount: Int,
    ): GapResult {
        if (checkpoint == null || checkpoint.openSessionPackage == null) {
            return GapResult(discardOpenSession = false, trackingGapMsToAdd = 0L)
        }
        val gapMs = if (checkpoint.lastSeenBootCount == currentBootCount) {
            (nowElapsedMs - checkpoint.heartbeatElapsedMs).coerceAtLeast(0L)
        } else {
            (nowWallMs - checkpoint.lastSeenWallMs).coerceAtLeast(0L)
        }
        val overThreshold = gapMs > GAP_THRESHOLD_MS
        return GapResult(
            discardOpenSession = true, // Always discard open session across process death
            trackingGapMsToAdd = if (overThreshold) gapMs else 0L,
        )
    }
}

class WarningThresholdEvaluator {
    private val sentKeys = mutableSetOf<String>()

    fun evaluate(
        dateKey: String,
        app: TrackedApp,
        usage: DailyUsage?,
        liveSegmentMs: Long,
        liveScrolls: Int,
        thresholds: List<Int>,
        observeOnly: Boolean,
        effectiveCountingMode: CountingMode,
    ): List<Int> {
        if (observeOnly || !app.enabled) return emptyList()

        val usedMs = EffectiveUsageCalculator.liveUsedMs(usage, liveSegmentMs)
        val timeLimitMs = app.timeLimitMin * 60_000L
        val timePct = if (timeLimitMs > 0L) ((usedMs * 100.0) / timeLimitMs) else 0.0

        val scrollPct = if (effectiveCountingMode != CountingMode.TIME_ONLY && app.scrollLimit > 0) {
            val totalScrolls = (usage?.scrollCount ?: 0) + liveScrolls.coerceAtLeast(0)
            (totalScrolls * 100.0) / app.scrollLimit
        } else {
            0.0
        }

        val maxPct = maxOf(timePct, scrollPct)
        val newlyTriggered = mutableListOf<Int>()
        thresholds.sorted().forEach { threshold ->
            if (maxPct >= threshold) {
                val key = "$dateKey|${app.packageName}|$threshold"
                if (sentKeys.add(key)) {
                    newlyTriggered.add(threshold)
                }
            }
        }
        return newlyTriggered
    }

    fun restoreSentKeys(keys: Collection<String>) {
        sentKeys.addAll(keys)
    }

    fun clear() {
        sentKeys.clear()
    }
}
