package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.Baseline
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.DateKeyUtils
import java.time.ZoneId

/**
 * Isolated baseline calculator implementing 7-day observe-only window, post-18:00 extension,
 * and early "Start enforcing now" handling.
 */
object BaselineCalculator {
    const val BASELINE_DAYS = 7L
    const val MIN_FULL_DAYS_FOR_EARLY_FINALIZE = 3
    const val LATE_INSTALL_HOUR = 18

    fun baselineStartDate(
        installDateKey: String,
        installTimestampMs: Long,
        zoneId: ZoneId,
    ): String {
        val hour = DateKeyUtils.localHourFromEpochMillis(installTimestampMs, zoneId)
        return if (hour >= LATE_INSTALL_HOUR) {
            DateKeyUtils.plusDays(installDateKey, 1)
        } else {
            installDateKey
        }
    }

    fun baselineEndDate(
        installDateKey: String,
        installTimestampMs: Long,
        zoneId: ZoneId,
    ): String {
        val start = baselineStartDate(installDateKey, installTimestampMs, zoneId)
        return DateKeyUtils.plusDays(start, BASELINE_DAYS)
    }

    fun isObserveOnly(
        effectiveDate: String,
        installDateKey: String,
        installTimestampMs: Long,
        skipObserve: Boolean,
        zoneId: ZoneId,
    ): Boolean {
        if (skipObserve || installDateKey.isBlank()) return false
        val end = baselineEndDate(installDateKey, installTimestampMs, zoneId)
        return effectiveDate < end
    }

    fun collectingDayNumber(
        effectiveDate: String,
        installDateKey: String,
        installTimestampMs: Long,
        zoneId: ZoneId,
    ): Int {
        if (installDateKey.isBlank()) return 1
        val start = baselineStartDate(installDateKey, installTimestampMs, zoneId)
        val diff = DateKeyUtils.daysBetween(start, effectiveDate) + 1
        return diff.coerceIn(1L, BASELINE_DAYS).toInt()
    }

    fun finalizeNormal(
        effectiveDate: String,
        installDateKey: String,
        installTimestampMs: Long,
        usages: List<DailyUsage>,
        zoneId: ZoneId,
        packageNames: List<String> = AppCatalog.orderedApps.map { it.packageName },
    ): List<Baseline> {
        val start = baselineStartDate(installDateKey, installTimestampMs, zoneId)
        val endExclusive = baselineEndDate(installDateKey, installTimestampMs, zoneId)
        if (effectiveDate < endExclusive) return emptyList()

        val lastDayInclusive = DateKeyUtils.minusDays(endExclusive, 1)
        val windowUsages = usages.filter { it.date in start..lastDayInclusive }
        return packageNames.map { pkg ->
            val appRows = windowUsages.filter { it.packageName == pkg }
            val totalMs = appRows.sumOf { EffectiveUsageCalculator.effectiveForegroundMs(it) }
            val totalScrolls = appRows.sumOf { it.scrollCount }
            Baseline(
                packageName = pkg,
                avgDailyMs = totalMs / BASELINE_DAYS,
                avgDailyScrolls = (totalScrolls / BASELINE_DAYS.toInt()),
                finalizedOn = effectiveDate,
                unavailable = false,
            )
        }
    }

    fun finalizeEarlySkip(
        effectiveDate: String,
        installDateKey: String,
        installTimestampMs: Long,
        usages: List<DailyUsage>,
        zoneId: ZoneId,
        packageNames: List<String> = AppCatalog.orderedApps.map { it.packageName },
    ): List<Baseline> {
        val start = baselineStartDate(installDateKey, installTimestampMs, zoneId)
        val yesterday = DateKeyUtils.minusDays(effectiveDate, 1)
        val fullDaysUsages = if (yesterday >= start) {
            usages.filter { it.date in start..yesterday }
        } else {
            emptyList()
        }
        val fullTrackedDays = fullDaysUsages.map { it.date }.distinct().size
        if (fullTrackedDays < MIN_FULL_DAYS_FOR_EARLY_FINALIZE) {
            return packageNames.map { pkg ->
                Baseline(
                    packageName = pkg,
                    avgDailyMs = 0L,
                    avgDailyScrolls = 0,
                    finalizedOn = effectiveDate,
                    unavailable = true,
                )
            }
        }
        return packageNames.map { pkg ->
            val appRows = fullDaysUsages.filter { it.packageName == pkg }
            val totalMs = appRows.sumOf { EffectiveUsageCalculator.effectiveForegroundMs(it) }
            val totalScrolls = appRows.sumOf { it.scrollCount }
            Baseline(
                packageName = pkg,
                avgDailyMs = totalMs / fullTrackedDays,
                avgDailyScrolls = totalScrolls / fullTrackedDays,
                finalizedOn = effectiveDate,
                unavailable = false,
            )
        }
    }
}
