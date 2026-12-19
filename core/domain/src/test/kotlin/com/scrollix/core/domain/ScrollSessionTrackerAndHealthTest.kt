package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.FlushCheckpoint
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.TrackedApp
import com.scrollix.core.model.TrackingHealthState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollSessionTrackerAndHealthTest {

    @Test
    fun `fifteen minute continuous session triggers break reminder and ten minute snooze`() {
        val tracker = ScrollSessionTracker()
        val gap = 30_000L
        val breakInterval = 15 * 60_000L

        // Continuous scroll events spaced 20s apart (< 30s gap) up to 15 minutes
        var now = 1_000L
        val start = tracker.onActivity(AppCatalog.INSTAGRAM_PACKAGE, "2026-12-19", now, now, 1, gap, breakInterval)
        assertFalse(start.triggerBreakReminder)
        while (now < 1_000L + breakInterval - 20_000L) {
            now += 20_000L
            val tick = tracker.onActivity(AppCatalog.INSTAGRAM_PACKAGE, "2026-12-19", now, now, 1, gap, breakInterval)
            assertFalse(tick.triggerBreakReminder)
        }

        val at15Min = tracker.onActivity(AppCatalog.INSTAGRAM_PACKAGE, "2026-12-19", 1_000L + breakInterval, 1_000L + breakInterval, 1, gap, breakInterval)
        assertTrue(at15Min.triggerBreakReminder)

        tracker.snoozeBreak(1_000L + breakInterval, snoozeMin = 10)
        val duringSnooze = tracker.onActivity(AppCatalog.INSTAGRAM_PACKAGE, "2026-12-19", 1_000L + breakInterval + 10_000L, 1_000L + breakInterval + 10_000L, 1, gap, breakInterval)
        assertFalse(duringSnooze.triggerBreakReminder)

        // Gap > 30s closes session and resets continuous timer
        val afterGap = tracker.onActivity(AppCatalog.INSTAGRAM_PACKAGE, "2026-12-19", 1_000L + breakInterval + 50_000L, 1_000L + breakInterval + 50_000L, 1, gap, breakInterval)
        assertFalse(afterGap.triggerBreakReminder)
        assertTrue(afterGap.closedSession != null)
    }

    @Test
    fun `calibration classifier thresholds and counting mode resolution`() {
        assertEquals(ScrollReliability.GOOD, CalibrationClassifier.classify(20, 20))
        assertEquals(ScrollReliability.GOOD, CalibrationClassifier.classify(16, 20))
        assertEquals(ScrollReliability.APPROXIMATE, CalibrationClassifier.classify(12, 20))
        assertEquals(ScrollReliability.APPROXIMATE, CalibrationClassifier.classify(30, 20))
        assertEquals(ScrollReliability.UNRELIABLE, CalibrationClassifier.classify(9, 20))
        assertEquals(ScrollReliability.UNRELIABLE, CalibrationClassifier.classify(42, 20))

        assertEquals(CountingMode.TIME_ONLY, CalibrationClassifier.resolveCountingMode(CountingMode.AUTO, ScrollReliability.UNRELIABLE))
        assertEquals(CountingMode.SCROLL_AND_TIME, CalibrationClassifier.resolveCountingMode(CountingMode.AUTO, ScrollReliability.APPROXIMATE))
    }

    @Test
    fun `tracking health states and gap threshold over two minutes`() {
        assertEquals(
            TrackingHealthState.SERVICE_DISABLED,
            TrackingHealthEvaluator.evaluate(false, false, 10_000L, 1, 15_000L, 1),
        )
        assertEquals(
            TrackingHealthState.OK,
            TrackingHealthEvaluator.evaluate(true, false, 10_000L, 1, 40_000L, 1),
        )
        assertEquals(
            TrackingHealthState.SERVICE_NOT_RUNNING,
            TrackingHealthEvaluator.evaluate(true, false, 10_000L, 1, 80_000L, 1),
        )
        assertEquals(
            TrackingHealthState.OK,
            TrackingHealthEvaluator.evaluate(true, true, 10_000L, 1, 500_000L, 1),
        )

        val cp = FlushCheckpoint(
            lastSeenWallMs = 1_000_000L,
            lastSeenElapsedMs = 100_000L,
            lastSeenDate = "2026-12-19",
            lastSeenBootCount = 1,
            heartbeatElapsedMs = 100_000L,
            openSessionPackage = AppCatalog.INSTAGRAM_PACKAGE,
        )
        assertEquals(0L, TrackingGapCalculator.evaluateRestartGap(cp, 1_060_000L, 160_000L, 1).trackingGapMsToAdd)
        val over2Min = TrackingGapCalculator.evaluateRestartGap(cp, 1_300_000L, 400_000L, 1)
        assertTrue(over2Min.discardOpenSession)
        assertEquals(300_000L, over2Min.trackingGapMsToAdd)
    }

    @Test
    fun `each threshold fires once per app per day`() {
        val eval = WarningThresholdEvaluator()
        val app = TrackedApp(AppCatalog.INSTAGRAM_PACKAGE, "Instagram", timeLimitMin = 10, scrollLimit = 100, enabled = true)
        val usage60 = DailyUsage("2026-12-19", app.packageName, accessibilityMs = 360_000L, scrollCount = 10)
        assertEquals(listOf(50), eval.evaluate("2026-12-19", app, usage60, 0L, 0, listOf(50, 80, 90, 100), observeOnly = false, CountingMode.SCROLL_AND_TIME))
        assertTrue(eval.evaluate("2026-12-19", app, usage60, 0L, 0, listOf(50, 80, 90, 100), observeOnly = false, CountingMode.SCROLL_AND_TIME).isEmpty())

        // Suppressed in observeOnly
        val usage100 = usage60.copy(accessibilityMs = 600_000L)
        assertTrue(eval.evaluate("2026-12-19", app, usage100, 0L, 0, listOf(50, 80, 90, 100), observeOnly = true, CountingMode.SCROLL_AND_TIME).isEmpty())
    }
}
