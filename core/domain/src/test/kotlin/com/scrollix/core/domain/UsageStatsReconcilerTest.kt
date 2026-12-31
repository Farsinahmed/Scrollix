package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageStatsReconcilerTest {

    private val ig = AppCatalog.INSTAGRAM_PACKAGE
    private val yt = AppCatalog.YOUTUBE_PACKAGE

    @Test
    fun `orphaned background event never backfills from midnight`() {
        val midnight = 0L
        val events = listOf(
            // Unopened app emitting a leftover ACTIVITY_PAUSED at 07:30 AM must yield 0 ms.
            RawUsageEvent(yt, RawUsageEventType.BACKGROUND, 27_000_000L),
        )

        val result = UsageStatsReconciler.computeForegroundMsByPackage(
            events = events,
            windowStartMs = midnight,
            windowEndMs = 28_000_000L,
            clockSuspect = false,
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun `pairs foreground and background handles duplicate out of order 1s switch and foreign drop`() {
        val events = listOf(
            // Foreign package -> must be dropped immediately
            RawUsageEvent("com.example.other", RawUsageEventType.FOREGROUND, 1_000L),
            RawUsageEvent("com.example.other", RawUsageEventType.BACKGROUND, 50_000L),
            // Orphaned background at 5_000 -> ignored (does not backfill to windowStart 0)
            RawUsageEvent(ig, RawUsageEventType.BACKGROUND, 5_000L),
            // Out of order + duplicate FOREGROUND + 500ms activity switch (continuous)
            RawUsageEvent(ig, RawUsageEventType.BACKGROUND, 20_000L),
            RawUsageEvent(ig, RawUsageEventType.FOREGROUND, 12_000L), // duplicate, ignored
            RawUsageEvent(ig, RawUsageEventType.FOREGROUND, 10_000L), // earliest start -> 10_000..20_000 = 10_000ms
            RawUsageEvent(ig, RawUsageEventType.FOREGROUND, 20_500L), // <=1s after 20_000 -> merges with open at end (30_000) -> 10_000..30_000 = 20_000ms
        )

        val result = UsageStatsReconciler.computeForegroundMsByPackage(
            events = events,
            windowStartMs = 0L,
            windowEndMs = 30_000L,
            clockSuspect = false,
        )

        assertEquals(setOf(ig), result.keys)
        // Only 10_000..30_000 = 20_000ms
        assertEquals(20_000L, result[ig])
    }

    @Test
    fun `boundary close stops session on screen off or lock or other app and does not merge across boundary`() {
        val events = listOf(
            RawUsageEvent(yt, RawUsageEventType.FOREGROUND, 10_000L),
            RawUsageEvent(UsageStatsReconciler.BOUNDARY_PACKAGE, RawUsageEventType.BOUNDARY_CLOSE, 20_000L),
            // Late BACKGROUND after screen off (before next FOREGROUND) must not add time.
            RawUsageEvent(yt, RawUsageEventType.BACKGROUND, 20_200L),
            // Re-opened after boundary within 1s must not bridge the locked/screen-off gap.
            RawUsageEvent(yt, RawUsageEventType.FOREGROUND, 20_500L),
            RawUsageEvent(yt, RawUsageEventType.BACKGROUND, 30_500L),
        )

        val result = UsageStatsReconciler.computeForegroundMsByPackage(
            events = events,
            windowStartMs = 0L,
            windowEndMs = 100_000L,
            clockSuspect = false,
        )

        assertEquals(20_000L, result[yt]) // 10s + 10s = 20s, never 20.5s or 100s
    }

    @Test
    fun `unclosed foreground is not stretched to windowEnd when screen off or locked`() {
        val events = listOf(
            RawUsageEvent(yt, RawUsageEventType.FOREGROUND, 10_000L),
        )

        val result = UsageStatsReconciler.computeForegroundMsByPackage(
            events = events,
            windowStartMs = 0L,
            windowEndMs = 5_000_000L,
            clockSuspect = false,
            closeOpenAtWindowEnd = false,
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun `clock suspect interval skips reconciliation`() {
        val events = listOf(
            RawUsageEvent(ig, RawUsageEventType.FOREGROUND, 1_000L),
            RawUsageEvent(ig, RawUsageEventType.BACKGROUND, 10_000L),
        )
        val result = UsageStatsReconciler.computeForegroundMsByPackage(events, 0L, 20_000L, clockSuspect = true)
        assertTrue(result.isEmpty())
    }
}
