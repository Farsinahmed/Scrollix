package com.scrollix.core.domain

import com.scrollix.core.model.Baseline
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.LockedInterval
import com.scrollix.core.model.TrackedApp
import com.scrollix.core.model.WeeklyReport
import java.time.ZoneId

object WeeklyReportCalculator {
    const val MIN_TRACKED_DAYS_FOR_DELTA = 4

    fun partialWeekLabel(trackedDays: Int): String? =
        if (trackedDays in 1..6) "Partial week ($trackedDays days)" else null

    fun generateReport(
        weekStart: String,
        effectiveDate: String,
        installDateKey: String,
        apps: List<TrackedApp>,
        dailyUsages: List<DailyUsage>,
        lockedIntervals: List<LockedInterval>,
        baselines: List<Baseline>,
        previousReport: WeeklyReport?,
        effectiveCountingModes: Map<String, CountingMode>,
        observeOnly: Boolean,
        openIntervalClipTs: Long?,
        zoneId: ZoneId,
    ): WeeklyReport {
        val weekEnd = DateKeyUtils.weekEndSunday(weekStart)
        val weekUsages = dailyUsages.filter { it.date in weekStart..weekEnd }
        val totalMs = weekUsages.sumOf { EffectiveUsageCalculator.effectiveForegroundMs(it) }

        val activeDates = mutableListOf<String>()
        var cursor = weekStart
        val maxDay = minOf(weekEnd, effectiveDate)
        while (cursor <= maxDay) {
            if (installDateKey.isBlank() || cursor >= installDateKey) {
                activeDates.add(cursor)
            }
            cursor = DateKeyUtils.plusDays(cursor, 1)
        }

        val trackedDates = weekUsages.map { it.date }.distinct()
        val trackedDays = trackedDates.size.coerceAtLeast(
            if (activeDates.isNotEmpty() && weekUsages.isNotEmpty()) trackedDates.size else 0,
        )

        var focusMs = 0L
        for (day in activeDates) {
            val dayIntervals = lockedIntervals.filter { it.date == day }
            focusMs += FocusIntervalCalculator.computeDailyUnionFocusMs(
                intervals = dayIntervals,
                dateKey = day,
                openIntervalClipTs = openIntervalClipTs,
                zoneId = zoneId,
            )
        }

        val baselineMap = baselines.associateBy { it.packageName }
        val allUnavailable = baselines.isNotEmpty() && baselines.all { it.unavailable }

        val savedMs: Long?
        val scrollsAvoided: Int?
        when {
            observeOnly || baselines.isEmpty() -> {
                savedMs = 0L
                scrollsAvoided = 0
            }
            allUnavailable -> {
                savedMs = null
                scrollsAvoided = null
            }
            else -> {
                val usageByDatePkg = weekUsages.associateBy { it.date to it.packageName }
                var sumSavedMs = 0L
                var sumScrollsAvoided = 0
                val countedDates = if (trackedDates.isNotEmpty()) trackedDates else emptyList()
                for (date in countedDates) {
                    for (app in apps) {
                        if (!app.enabled) continue
                        val b = baselineMap[app.packageName] ?: continue
                        if (b.unavailable) continue
                        val actual = usageByDatePkg[date to app.packageName]
                        val actualMs = EffectiveUsageCalculator.effectiveForegroundMs(actual)
                        sumSavedMs += (b.avgDailyMs - actualMs).coerceAtLeast(0L)
                        val mode = effectiveCountingModes[app.packageName] ?: CountingMode.SCROLL_AND_TIME
                        if (mode != CountingMode.TIME_ONLY) {
                            val actualScrolls = actual?.scrollCount ?: 0
                            sumScrollsAvoided += (b.avgDailyScrolls - actualScrolls).coerceAtLeast(0)
                        }
                    }
                }
                savedMs = sumSavedMs
                scrollsAvoided = sumScrollsAvoided
            }
        }

        val canComputeDelta = previousReport != null &&
            trackedDays >= MIN_TRACKED_DAYS_FOR_DELTA &&
            previousReport.trackedDays >= MIN_TRACKED_DAYS_FOR_DELTA

        val deltaTotalPct = if (canComputeDelta) pctChange(totalMs.toDouble(), previousReport!!.totalMs.toDouble()) else null
        val deltaSavedPct = if (canComputeDelta && savedMs != null && previousReport!!.savedMs != null) {
            pctChange(savedMs.toDouble(), previousReport.savedMs!!.toDouble())
        } else {
            null
        }
        val deltaScrollsPct = if (canComputeDelta && scrollsAvoided != null && previousReport!!.scrollsAvoided != null) {
            pctChange(scrollsAvoided.toDouble(), previousReport.scrollsAvoided!!.toDouble())
        } else {
            null
        }
        val deltaFocusPct = if (canComputeDelta) pctChange(focusMs.toDouble(), previousReport!!.focusMs.toDouble()) else null

        return WeeklyReport(
            weekStart = weekStart,
            totalMs = totalMs,
            savedMs = savedMs,
            scrollsAvoided = scrollsAvoided,
            focusMs = focusMs,
            trackedDays = trackedDays,
            deltaTotalPct = deltaTotalPct,
            deltaSavedPct = deltaSavedPct,
            deltaScrollsPct = deltaScrollsPct,
            deltaFocusPct = deltaFocusPct,
        )
    }

    fun findMissedPreviousWeekStart(
        effectiveDate: String,
        installDateKey: String,
        existingWeekStarts: Set<String>,
    ): String? {
        if (installDateKey.isBlank()) return null
        val currentWeekStart = DateKeyUtils.weekStartMonday(effectiveDate)
        val prevWeekStart = DateKeyUtils.minusDays(currentWeekStart, 7)
        val installWeekStart = DateKeyUtils.weekStartMonday(installDateKey)
        if (prevWeekStart < installWeekStart) return null
        return if (prevWeekStart !in existingWeekStarts) prevWeekStart else null
    }

    private fun pctChange(current: Double, previous: Double): Double? {
        if (previous <= 0.0) return null
        return ((current - previous) / previous) * 100.0
    }
}

sealed interface CleanupPlan {
    data class DeleteOlderOrEqual(val cutoffDate: String) : CleanupPlan
    data class Skip(val reason: String) : CleanupPlan
}

object RetentionCleanupPlanner {
    const val RETENTION_DAYS = 7L

    fun plan(
        effectiveDate: String,
        lastSeenDate: String,
        clockStatus: com.scrollix.core.model.ClockStatus,
        installDateKey: String,
        installTimestampMs: Long,
        skipObserve: Boolean,
        baselinesFinalized: Boolean,
        existingReportWeekStarts: Set<String>,
        zoneId: ZoneId,
    ): CleanupPlan {
        if (clockStatus == com.scrollix.core.model.ClockStatus.CLOCK_SUSPECT) {
            return CleanupPlan.Skip("CLOCK_SUSPECT")
        }

        val anchorDate = minOf(effectiveDate, lastSeenDate)
        var cutoff = DateKeyUtils.minusDays(anchorDate, RETENTION_DAYS)

        if (installDateKey.isNotBlank() && !baselinesFinalized && !skipObserve) {
            val baselineStart = BaselineCalculator.baselineStartDate(installDateKey, installTimestampMs, zoneId)
            val beforeBaseline = DateKeyUtils.minusDays(baselineStart, 1)
            if (cutoff > beforeBaseline) {
                cutoff = beforeBaseline
            }
        }

        val missedWeekStart = WeeklyReportCalculator.findMissedPreviousWeekStart(
            effectiveDate = effectiveDate,
            installDateKey = installDateKey,
            existingWeekStarts = existingReportWeekStarts,
        )
        if (missedWeekStart != null) {
            val beforeMissedWeek = DateKeyUtils.minusDays(missedWeekStart, 1)
            if (cutoff > beforeMissedWeek) {
                cutoff = beforeMissedWeek
            }
        }

        if (cutoff >= anchorDate) {
            return CleanupPlan.Skip("FUTURE_CUTOFF_GUARD")
        }

        return CleanupPlan.DeleteOlderOrEqual(cutoff)
    }
}
