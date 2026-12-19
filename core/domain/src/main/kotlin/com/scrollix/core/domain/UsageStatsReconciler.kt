package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog

enum class RawUsageEventType {
    FOREGROUND,
    BACKGROUND,
}

data class RawUsageEvent(
    val packageName: String,
    val type: RawUsageEventType,
    val timestampMs: Long,
)

/**
 * Pure pairing logic for UsageStats MOVE_TO_FOREGROUND / MOVE_TO_BACKGROUND events strictly for supported apps.
 */
object UsageStatsReconciler {
    const val SAME_APP_CONTINUITY_GAP_MS = 1_000L

    fun computeForegroundMsByPackage(
        events: List<RawUsageEvent>,
        windowStartMs: Long,
        windowEndMs: Long,
        clockSuspect: Boolean,
    ): Map<String, Long> {
        if (clockSuspect || windowEndMs <= windowStartMs) return emptyMap()

        // Filter strictly to the 4 supported packages and discard everything else immediately.
        val grouped = events
            .asSequence()
            .filter { AppCatalog.isSupported(it.packageName) }
            .filter { it.timestampMs in windowStartMs..windowEndMs }
            .groupBy { it.packageName }

        val totals = mutableMapOf<String, Long>()
        for ((pkg, pkgEvents) in grouped) {
            val sorted = pkgEvents.sortedBy { it.timestampMs }
            val intervals = pairPackageEvents(sorted, windowStartMs, windowEndMs)
            totals[pkg] = intervals.sumOf { (s, e) -> (e - s).coerceAtLeast(0L) }
        }
        return totals
    }

    private fun pairPackageEvents(
        sorted: List<RawUsageEvent>,
        windowStartMs: Long,
        windowEndMs: Long,
    ): List<Pair<Long, Long>> {
        val rawIntervals = mutableListOf<Pair<Long, Long>>()
        var openStart: Long? = null

        for (event in sorted) {
            when (event.type) {
                RawUsageEventType.FOREGROUND -> {
                    if (openStart == null) {
                        openStart = event.timestampMs
                    }
                    // Duplicate FOREGROUND keeps earliest start.
                }
                RawUsageEventType.BACKGROUND -> {
                    val start = openStart ?: windowStartMs
                    if (event.timestampMs >= start) {
                        rawIntervals.add(start to event.timestampMs)
                    }
                    openStart = null
                }
            }
        }

        if (openStart != null && windowEndMs >= openStart) {
            rawIntervals.add(openStart to windowEndMs)
        }

        if (rawIntervals.size <= 1) return rawIntervals

        // Merge same-package activity switches with gaps <= 1 second.
        val merged = mutableListOf<Pair<Long, Long>>()
        var curStart = rawIntervals.first().first
        var curEnd = rawIntervals.first().second
        for (i in 1 until rawIntervals.size) {
            val (nextStart, nextEnd) = rawIntervals[i]
            if (nextStart - curEnd <= SAME_APP_CONTINUITY_GAP_MS) {
                curEnd = maxOf(curEnd, nextEnd)
            } else {
                merged.add(curStart to curEnd)
                curStart = nextStart
                curEnd = nextEnd
            }
        }
        merged.add(curStart to curEnd)
        return merged
    }
}
