package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog

enum class RawUsageEventType {
    FOREGROUND,
    BACKGROUND,
    BOUNDARY_CLOSE,
}

data class RawUsageEvent(
    val packageName: String,
    val type: RawUsageEventType,
    val timestampMs: Long,
)

/**
 * Reconstructs foreground-only intervals for supported apps from UsageEvents inside [windowStartMs, windowEndMs].
 * - Never backfills unmatched BACKGROUND events to windowStartMs (midnight).
 * - Closes any open session immediately on BOUNDARY_CLOSE (screen off, keyguard lock, or another app foregrounding).
 */
object UsageStatsReconciler {
    const val SAME_APP_CONTINUITY_GAP_MS = 1_000L
    const val BOUNDARY_PACKAGE = ""

    private data class Interval(
        val startMs: Long,
        val endMs: Long,
        var mergeableAfter: Boolean = true,
    )

    fun computeForegroundMsByPackage(
        events: List<RawUsageEvent>,
        windowStartMs: Long,
        windowEndMs: Long,
        clockSuspect: Boolean,
        closeOpenAtWindowEnd: Boolean = true,
        supportedPackages: Set<String> = AppCatalog.supportedPackages,
    ): Map<String, Long> {
        if (clockSuspect || windowEndMs <= windowStartMs || events.isEmpty()) return emptyMap()

        // Filter strictly to tracked package foreground/background events plus package-free boundary closes.
        val sorted = events
            .asSequence()
            .filter { it.timestampMs in windowStartMs..windowEndMs }
            .filter { it.type == RawUsageEventType.BOUNDARY_CLOSE || it.packageName in supportedPackages }
            .sortedWith(
                compareBy<RawUsageEvent> { it.timestampMs }
                    .thenBy { typeSortOrder(it.type) },
            )
            .toList()

        if (sorted.isEmpty()) return emptyMap()

        val intervalsByPkg = mutableMapOf<String, MutableList<Interval>>()
        var activePkg: String? = null
        var activeStartMs: Long? = null

        fun markBoundaryBarrierForAllClosedIntervals() {
            intervalsByPkg.values.forEach { list ->
                list.lastOrNull()?.mergeableAfter = false
            }
        }

        for (event in sorted) {
            when (event.type) {
                RawUsageEventType.FOREGROUND -> {
                    val pkg = event.packageName
                    val current = activePkg
                    if (current == null) {
                        activePkg = pkg
                        activeStartMs = event.timestampMs
                    } else if (current == pkg) {
                        // Duplicate FOREGROUND keeps earliest start.
                    } else {
                        // Switched directly to another supported package.
                        val start = activeStartMs
                        if (start != null && event.timestampMs >= start) {
                            intervalsByPkg.getOrPut(current) { mutableListOf() }
                                .add(Interval(start, event.timestampMs, mergeableAfter = false))
                        }
                        activePkg = pkg
                        activeStartMs = event.timestampMs
                    }
                }
                RawUsageEventType.BACKGROUND -> {
                    // Only close an observed FOREGROUND start for this same package.
                    if (activePkg == event.packageName && activeStartMs != null) {
                        val start = activeStartMs!!
                        if (event.timestampMs >= start) {
                            intervalsByPkg.getOrPut(event.packageName) { mutableListOf() }
                                .add(Interval(start, event.timestampMs, mergeableAfter = true))
                        }
                        activePkg = null
                        activeStartMs = null
                    }
                }
                RawUsageEventType.BOUNDARY_CLOSE -> {
                    val pkg = activePkg
                    val start = activeStartMs
                    if (pkg != null && start != null && event.timestampMs >= start) {
                        intervalsByPkg.getOrPut(pkg) { mutableListOf() }
                            .add(Interval(start, event.timestampMs, mergeableAfter = false))
                    } else {
                        markBoundaryBarrierForAllClosedIntervals()
                    }
                    activePkg = null
                    activeStartMs = null
                }
            }
        }

        if (closeOpenAtWindowEnd) {
            val pkg = activePkg
            val start = activeStartMs
            if (pkg != null && start != null && windowEndMs >= start) {
                intervalsByPkg.getOrPut(pkg) { mutableListOf() }
                    .add(Interval(start, windowEndMs, mergeableAfter = false))
            }
        }

        return intervalsByPkg.mapValues { (_, rawIntervals) ->
            mergeCloseIntervals(rawIntervals).sumOf { (it.endMs - it.startMs).coerceAtLeast(0L) }
        }.filterValues { it > 0L }
    }

    private fun typeSortOrder(type: RawUsageEventType): Int = when (type) {
        RawUsageEventType.BACKGROUND -> 0
        RawUsageEventType.BOUNDARY_CLOSE -> 1
        RawUsageEventType.FOREGROUND -> 2
    }

    private fun mergeCloseIntervals(rawIntervals: List<Interval>): List<Interval> {
        if (rawIntervals.size <= 1) return rawIntervals

        // Merge same-package activity switches with gaps <= 1 second only when no boundary occurred in between.
        val merged = mutableListOf<Interval>()
        var current = rawIntervals.first().copy()
        for (i in 1 until rawIntervals.size) {
            val next = rawIntervals[i]
            if (current.mergeableAfter && next.startMs - current.endMs <= SAME_APP_CONTINUITY_GAP_MS) {
                current = Interval(
                    startMs = current.startMs,
                    endMs = maxOf(current.endMs, next.endMs),
                    mergeableAfter = next.mergeableAfter,
                )
            } else {
                merged.add(current)
                current = next.copy()
            }
        }
        merged.add(current)
        return merged
    }
}
