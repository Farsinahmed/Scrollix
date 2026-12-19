package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.LockedInterval
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class FocusIntervalCalculatorTest {

    private val zone = ZoneId.of("UTC")

    @Test
    fun `overlapping locked intervals merge into single daily union`() {
        val t15 = Instant.parse("2026-12-19T15:00:00Z").toEpochMilli()
        val t16 = Instant.parse("2026-12-19T16:00:00Z").toEpochMilli()
        val t1530 = Instant.parse("2026-12-19T15:30:00Z").toEpochMilli()
        val t17 = Instant.parse("2026-12-19T17:00:00Z").toEpochMilli()

        val intervals = listOf(
            LockedInterval(packageName = AppCatalog.INSTAGRAM_PACKAGE, date = "2026-12-19", startTs = t15, endTs = t16),
            LockedInterval(packageName = AppCatalog.YOUTUBE_PACKAGE, date = "2026-12-19", startTs = t1530, endTs = t17),
        )
        // Union 15:00..17:00 = 2 hours (7,200,000 ms)
        assertEquals(7_200_000L, FocusIntervalCalculator.computeDailyUnionFocusMs(intervals, "2026-12-19", null, zone))
    }

    @Test
    fun `screen on off twice and lock released mid interval and screen off until 23 give exact screen on focus`() {
        val t15 = Instant.parse("2026-12-19T15:00:00Z").toEpochMilli()
        val t1510 = Instant.parse("2026-12-19T15:10:00Z").toEpochMilli()
        // Screen off 15:10..23:00 produces NO locked_interval row -> zero for off period
        val t23 = Instant.parse("2026-12-19T23:00:00Z").toEpochMilli()
        val t2305 = Instant.parse("2026-12-19T23:05:00Z").toEpochMilli()

        val intervals = listOf(
            LockedInterval(packageName = AppCatalog.INSTAGRAM_PACKAGE, date = "2026-12-19", startTs = t15, endTs = t1510),
            LockedInterval(packageName = AppCatalog.INSTAGRAM_PACKAGE, date = "2026-12-19", startTs = t23, endTs = t2305),
        )
        assertEquals(900_000L, FocusIntervalCalculator.computeDailyUnionFocusMs(intervals, "2026-12-19", null, zone))
    }

    @Test
    fun `interval crossing midnight splits into two rows and open interval clips at report time`() {
        val start = Instant.parse("2026-12-19T23:50:00Z").toEpochMilli()
        val end = Instant.parse("2026-12-20T00:20:00Z").toEpochMilli()
        val split = FocusIntervalCalculator.splitAcrossMidnight(AppCatalog.INSTAGRAM_PACKAGE, start, end, zone)

        assertEquals(2, split.size)
        assertEquals("2026-12-19", split[0].date)
        assertEquals("2026-12-20", split[1].date)
        assertEquals(600_000L, FocusIntervalCalculator.computeDailyUnionFocusMs(split, "2026-12-19", null, zone))
        assertEquals(1_200_000L, FocusIntervalCalculator.computeDailyUnionFocusMs(split, "2026-12-20", null, zone))

        val openStart = Instant.parse("2026-12-20T19:45:00Z").toEpochMilli()
        val reportTs = Instant.parse("2026-12-20T20:00:00Z").toEpochMilli()
        val openInterval = listOf(LockedInterval(packageName = AppCatalog.YOUTUBE_PACKAGE, date = "2026-12-20", startTs = openStart, endTs = 0L))
        assertEquals(900_000L, FocusIntervalCalculator.computeDailyUnionFocusMs(openInterval, "2026-12-20", openIntervalClipTs = reportTs, zone))
    }
}
