package com.scrollix.core.domain

import com.scrollix.core.model.ClockStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ClockGuardTest {

    private class FakeWallClock(var instant: Instant, var zoneId: ZoneId) : WallClock {
        override fun now(): Instant = instant
        override fun zone(): ZoneId = zoneId
    }

    private class FakeElapsedClock(var ms: Long) : ElapsedClock {
        override fun nowMs(): Long = ms
    }

    private class FakeBootInfo(var count: Int) : BootInfo {
        override fun bootCount(): Int = count
    }

    @Test
    fun `clock set back and set forward one day keep projected effective date and flag suspect`() {
        val wall = FakeWallClock(Instant.parse("2026-12-19T12:00:00Z"), ZoneId.of("UTC"))
        val elapsed = FakeElapsedClock(10_000L)
        val boot = FakeBootInfo(1)
        val guard = ClockGuard(wall, elapsed, boot)

        val init = guard.evaluate(null)
        assertEquals("2026-12-19", init.effectiveDate)
        assertEquals(ClockStatus.NORMAL, init.status)

        // User sets wall clock forward +1 day while only 60s elapsed -> projected date stays 2026-12-19
        wall.instant = Instant.parse("2026-12-20T12:01:00Z")
        elapsed.ms = 70_000L
        val forward = guard.evaluate(init.updatedState)
        assertEquals("2026-12-19", forward.effectiveDate)
        assertEquals(ClockStatus.CLOCK_SUSPECT, forward.status)
        assertFalse(forward.canRunMaintenance)

        // User sets wall clock back to yesterday -> date never moves backwards
        wall.instant = Instant.parse("2026-12-18T12:02:00Z")
        elapsed.ms = 130_000L
        val backward = guard.evaluate(forward.updatedState)
        assertEquals("2026-12-19", backward.effectiveDate)
        assertEquals(ClockStatus.CLOCK_SUSPECT, backward.status)

        // User restores real wall clock -> auto-recovers to NORMAL
        wall.instant = Instant.parse("2026-12-19T12:03:00Z")
        elapsed.ms = 190_000L
        val recovered = guard.evaluate(backward.updatedState)
        assertEquals("2026-12-19", recovered.effectiveDate)
        assertEquals(ClockStatus.NORMAL, recovered.status)
        assertTrue(recovered.canRunMaintenance)
    }

    @Test
    fun `timezone travel west keeps monotonic date without suspect banner and east advances`() {
        val wall = FakeWallClock(Instant.parse("2026-12-20T01:00:00Z"), ZoneId.of("UTC"))
        val elapsed = FakeElapsedClock(10_000L)
        val boot = FakeBootInfo(1)
        val guard = ClockGuard(wall, elapsed, boot)

        val init = guard.evaluate(null)
        assertEquals("2026-12-20", init.effectiveDate)

        // Fly west to America/Los_Angeles (local date would be 2026-12-19) -> keeps 2026-12-20, NO suspect!
        wall.zoneId = ZoneId.of("America/Los_Angeles")
        wall.instant = Instant.parse("2026-12-20T01:05:00Z")
        elapsed.ms = 310_000L
        val west = guard.evaluate(init.updatedState)
        assertEquals("2026-12-20", west.effectiveDate)
        assertEquals(ClockStatus.NORMAL, west.status)

        // Fly east to Asia/Tokyo -> local date advances cleanly
        wall.zoneId = ZoneId.of("Asia/Tokyo")
        wall.instant = Instant.parse("2026-12-20T01:10:00Z")
        elapsed.ms = 610_000L
        val east = guard.evaluate(west.updatedState)
        assertEquals("2026-12-20", east.effectiveDate)
        assertEquals(ClockStatus.NORMAL, east.status)
    }

    @Test
    fun `reboot with wrong year clock stays suspect and recovers via resync`() {
        val wall = FakeWallClock(Instant.parse("2026-12-19T12:00:00Z"), ZoneId.of("UTC"))
        val elapsed = FakeElapsedClock(50_000L)
        val boot = FakeBootInfo(1)
        val guard = ClockGuard(wall, elapsed, boot)
        val init = guard.evaluate(null)

        // Reboot with clock jumped +1 year
        boot.count = 2
        elapsed.ms = 5_000L
        wall.instant = Instant.parse("2027-12-19T12:00:00Z")
        val afterBadReboot = guard.evaluate(init.updatedState)
        assertEquals(ClockStatus.CLOCK_SUSPECT, afterBadReboot.status)
        assertEquals("2026-12-19", afterBadReboot.effectiveDate)
        assertFalse(afterBadReboot.canRunMaintenance)

        // User corrects wall clock back to 2026-12-20 and triggers protected Re-sync
        wall.instant = Instant.parse("2026-12-20T12:00:00Z")
        val resynced = guard.resyncToWallClock()
        assertEquals("2026-12-20", resynced.lastSeenDate)
        assertEquals(ClockStatus.NORMAL, resynced.status)
    }

    @Test
    fun `reboot with valid clock within one day stays normal`() {
        val wall = FakeWallClock(Instant.parse("2026-12-19T23:55:00Z"), ZoneId.of("UTC"))
        val elapsed = FakeElapsedClock(50_000L)
        val boot = FakeBootInfo(1)
        val guard = ClockGuard(wall, elapsed, boot)
        val init = guard.evaluate(null)

        boot.count = 2
        elapsed.ms = 2_000L
        wall.instant = Instant.parse("2026-12-20T00:05:00Z")
        val next = guard.evaluate(init.updatedState)
        assertEquals("2026-12-20", next.effectiveDate)
        assertEquals(ClockStatus.NORMAL, next.status)
        assertTrue(next.canRunMaintenance)
    }
}
