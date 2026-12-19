package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.Baseline
import com.scrollix.core.model.ClockStatus
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.TrackedApp
import com.scrollix.core.model.WeeklyReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class BaselineReportAndRetentionTest {

    private val zone = ZoneId.of("UTC")
    private val ig = TrackedApp(AppCatalog.INSTAGRAM_PACKAGE, "Instagram", 30, 150, true)

    @Test
    fun `observe only disables locks and warnings until day 8 and extends for post 1800 install`() {
        val earlyInstallTs = Instant.parse("2026-12-10T10:00:00Z").toEpochMilli()
        assertTrue(BaselineCalculator.isObserveOnly("2026-12-16", "2026-12-10", earlyInstallTs, skipObserve = false, zone))
        assertFalse(BaselineCalculator.isObserveOnly("2026-12-17", "2026-12-10", earlyInstallTs, skipObserve = false, zone))

        val lateInstallTs = Instant.parse("2026-12-10T19:30:00Z").toEpochMilli()
        assertEquals("2026-12-11", BaselineCalculator.baselineStartDate("2026-12-10", lateInstallTs, zone))
        assertEquals("2026-12-18", BaselineCalculator.baselineEndDate("2026-12-10", lateInstallTs, zone))
        assertTrue(BaselineCalculator.isObserveOnly("2026-12-17", "2026-12-10", lateInstallTs, skipObserve = false, zone))
        assertFalse(BaselineCalculator.isObserveOnly("2026-12-18", "2026-12-10", lateInstallTs, skipObserve = false, zone))

        val highUsage = DailyUsage("2026-12-12", ig.packageName, accessibilityMs = 3_600_000L, scrollCount = 500)
        assertFalse(LimitEvaluator.isLocked(ig, highUsage, 0L, 0, null, 1_000L, 1, observeOnly = true, CountingMode.SCROLL_AND_TIME))
    }

    @Test
    fun `early skip with 2 days yields UNAVAILABLE and with 4 days finalizes from 4 days`() {
        val installTs = Instant.parse("2026-12-10T09:00:00Z").toEpochMilli()
        val twoDays = listOf(
            DailyUsage("2026-12-10", ig.packageName, 1_000_000L, scrollCount = 40),
            DailyUsage("2026-12-11", ig.packageName, 2_000_000L, scrollCount = 60),
        )
        val unavail = BaselineCalculator.finalizeEarlySkip("2026-12-12", "2026-12-10", installTs, twoDays, zone)
        assertTrue(unavail.all { it.unavailable })

        val fourDays = twoDays + listOf(
            DailyUsage("2026-12-12", ig.packageName, 1_000_000L, scrollCount = 20),
            DailyUsage("2026-12-13", ig.packageName, 4_000_000L, scrollCount = 80),
        )
        val valid = BaselineCalculator.finalizeEarlySkip("2026-12-14", "2026-12-10", installTs, fourDays, zone)
        val igBase = valid.first { it.packageName == ig.packageName }
        assertFalse(igBase.unavailable)
        assertEquals(2_000_000L, igBase.avgDailyMs)
        assertEquals(50, igBase.avgDailyScrolls)
    }

    @Test
    fun `first week shows null deltas and partial week and time only excludes scrolls avoided`() {
        val usages = listOf(
            DailyUsage("2026-12-17", ig.packageName, accessibilityMs = 600_000L, scrollCount = 30),
            DailyUsage("2026-12-18", ig.packageName, accessibilityMs = 600_000L, scrollCount = 30),
            DailyUsage("2026-12-19", ig.packageName, accessibilityMs = 600_000L, scrollCount = 30),
        )
        val baselines = listOf(Baseline(ig.packageName, avgDailyMs = 1_200_000L, avgDailyScrolls = 60, finalizedOn = "2026-12-17"))

        val report = WeeklyReportCalculator.generateReport(
            weekStart = "2026-12-14",
            effectiveDate = "2026-12-19",
            installDateKey = "2026-12-10",
            apps = listOf(ig),
            dailyUsages = usages,
            lockedIntervals = emptyList(),
            baselines = baselines,
            previousReport = null,
            effectiveCountingModes = mapOf(ig.packageName to CountingMode.TIME_ONLY),
            observeOnly = false,
            openIntervalClipTs = null,
            zoneId = zone,
        )
        assertEquals("Partial week (3 days)", WeeklyReportCalculator.partialWeekLabel(report.trackedDays))
        assertNull(report.deltaTotalPct)
        assertEquals(1_800_000L, report.savedMs)
        assertEquals(0, report.scrollsAvoided) // TIME_ONLY excludes app's scrolls avoided
    }

    @Test
    fun `missed sunday report detected on monday before retention cleanup`() {
        // Phone off Sunday 18:00 (2026-12-20) to Monday 09:00 (2026-12-21).
        // Week 2026-12-14..2026-12-20 was missed, and 2026-12-14 is exactly 7 days before 2026-12-21!
        val missed = WeeklyReportCalculator.findMissedPreviousWeekStart(
            effectiveDate = "2026-12-21",
            installDateKey = "2026-12-14",
            existingWeekStarts = emptySet(),
        )
        assertEquals("2026-12-14", missed)

        val planBeforeReport = RetentionCleanupPlanner.plan(
            effectiveDate = "2026-12-21",
            lastSeenDate = "2026-12-21",
            clockStatus = ClockStatus.NORMAL,
            installDateKey = "2026-12-14",
            installTimestampMs = DateKeyUtils.startOfDayEpochMillis("2026-12-14", zone),
            skipObserve = true,
            baselinesFinalized = true,
            existingReportWeekStarts = emptySet(),
            zoneId = zone,
        )
        assertEquals(CleanupPlan.DeleteOlderOrEqual("2026-12-13"), planBeforeReport)

        // Once report for 2026-12-14 is generated, cutoff advances to 2026-12-14.
        val planAfterReport = RetentionCleanupPlanner.plan(
            effectiveDate = "2026-12-21",
            lastSeenDate = "2026-12-21",
            clockStatus = ClockStatus.NORMAL,
            installDateKey = "2026-12-14",
            installTimestampMs = DateKeyUtils.startOfDayEpochMillis("2026-12-14", zone),
            skipObserve = true,
            baselinesFinalized = true,
            existingReportWeekStarts = setOf("2026-12-14"),
            zoneId = zone,
        )
        assertEquals(CleanupPlan.DeleteOlderOrEqual("2026-12-14"), planAfterReport)

        // Two weeks with >=4 days compute percentage deltas
        val prev = WeeklyReport("2026-12-07", 2000, 1000, 100, 500, 5, null, null, null, null)
        val cur = WeeklyReportCalculator.generateReport(
            weekStart = "2026-12-14",
            effectiveDate = "2026-12-20",
            installDateKey = "2026-12-07",
            apps = listOf(ig),
            dailyUsages = listOf(
                DailyUsage("2026-12-14", ig.packageName, 250L),
                DailyUsage("2026-12-15", ig.packageName, 250L),
                DailyUsage("2026-12-16", ig.packageName, 250L),
                DailyUsage("2026-12-17", ig.packageName, 250L),
            ),
            lockedIntervals = emptyList(),
            baselines = listOf(Baseline(ig.packageName, 500L, 50, "2026-12-14")),
            previousReport = prev,
            effectiveCountingModes = mapOf(ig.packageName to CountingMode.SCROLL_AND_TIME),
            observeOnly = false,
            openIntervalClipTs = null,
            zoneId = zone,
        )
        assertEquals(-50.0, cur.deltaTotalPct!!, 0.01)
    }
}
