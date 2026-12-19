package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageStatsReconcilerTest {

    private val ig = AppCatalog.INSTAGRAM_PACKAGE

    @Test
    fun `pairs foreground and background handles open orphaned duplicate out of order 1s switch and foreign drop`() {
        val events = listOf(
            // Foreign package -> must be dropped immediately
            RawUsageEvent("com.example.other", RawUsageEventType.FOREGROUND, 1_000L),
            RawUsageEvent("com.example.other", RawUsageEventType.BACKGROUND, 50_000L),
            // Orphaned background at 5_000 -> starts at windowStart (0) = 5_000ms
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
        // 0..5_000 (5_000) + 10_000..30_000 (20_000) = 25_000ms
        assertEquals(25_000L, result[ig])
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
