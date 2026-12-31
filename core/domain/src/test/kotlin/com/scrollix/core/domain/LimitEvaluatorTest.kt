package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DailyUsage
import com.scrollix.core.model.LimitTriggerReason
import com.scrollix.core.model.LockExtensionGrant
import com.scrollix.core.model.LockState
import com.scrollix.core.model.TrackedApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitEvaluatorTest {

    private val ig = TrackedApp(AppCatalog.INSTAGRAM_PACKAGE, "Instagram", timeLimitMin = 10, scrollLimit = 20, enabled = true)

    @Test
    fun `effectiveForegroundMs uses single source of truth accessibilityMs regardless of systemMs`() {
        val noSys = DailyUsage("2026-12-19", ig.packageName, accessibilityMs = 50_000L)
        assertEquals(50_000L, EffectiveUsageCalculator.effectiveForegroundMs(noSys))

        // Inflated systemMs from prior events must NEVER overwrite accessibilityMs.
        val inflatedSys = DailyUsage("2026-12-19", ig.packageName, accessibilityMs = 360_000L, systemMs = 2_640_000L, a11yMsAtReconcile = 0L)
        assertEquals(360_000L, EffectiveUsageCalculator.effectiveForegroundMs(inflatedSys))
    }

    @Test
    fun `reel limit triggers REELS reason and plus 5 or 10 reel extension re-locks when used up and resets at midnight`() {
        val yt = TrackedApp(AppCatalog.YOUTUBE_PACKAGE, "YouTube", timeLimitMin = 4, scrollLimit = 5, enabled = true)
        val usageAt5 = DailyUsage("2026-12-19", yt.packageName, accessibilityMs = 60_000L, scrollCount = 5)

        assertEquals(
            LimitTriggerReason.REELS,
            LimitEvaluator.activeLockReason(
                app = yt,
                usage = usageAt5,
                liveSegmentMs = 0L,
                liveScrolls = 0,
                lockState = null,
                nowElapsedMs = 1_000L,
                currentBootCount = 1,
                observeOnly = false,
                effectiveCountingMode = CountingMode.SCROLL_AND_TIME,
                extensionGrant = null,
                effectiveDate = "2026-12-19",
            ),
        )

        // User picks Stay -> +5 reels -> unlockedUntilScrolls = 10
        val grant5Reels = LockExtensionGrant(dateKey = "2026-12-19", bootCount = 1, unlockedUntilScrolls = 10)
        val usageAt9 = usageAt5.copy(scrollCount = 9)
        assertNull(
            LimitEvaluator.activeLockReason(
                app = yt,
                usage = usageAt9,
                liveSegmentMs = 0L,
                liveScrolls = 0,
                lockState = null,
                nowElapsedMs = 10_000L,
                currentBootCount = 1,
                observeOnly = false,
                effectiveCountingMode = CountingMode.SCROLL_AND_TIME,
                extensionGrant = grant5Reels,
                effectiveDate = "2026-12-19",
            ),
        )

        // On 10th reel, extra +5 reels are used up -> REELS lock fires again
        val usageAt10 = usageAt5.copy(scrollCount = 10)
        assertEquals(
            LimitTriggerReason.REELS,
            LimitEvaluator.activeLockReason(
                app = yt,
                usage = usageAt10,
                liveSegmentMs = 0L,
                liveScrolls = 0,
                lockState = null,
                nowElapsedMs = 15_000L,
                currentBootCount = 1,
                observeOnly = false,
                effectiveCountingMode = CountingMode.SCROLL_AND_TIME,
                extensionGrant = grant5Reels,
                effectiveDate = "2026-12-19",
            ),
        )

        // Crossing local midnight clears stale extension and resets lock
        assertNull(
            LimitEvaluator.activeLockReason(
                app = yt,
                usage = DailyUsage("2026-12-20", yt.packageName, accessibilityMs = 0L, scrollCount = 0),
                liveSegmentMs = 0L,
                liveScrolls = 0,
                lockState = LockState(yt.packageName, unlockedUntilElapsed = 500_000L, bootCount = 1),
                nowElapsedMs = 100_000L,
                currentBootCount = 1,
                observeOnly = false,
                effectiveCountingMode = CountingMode.SCROLL_AND_TIME,
                extensionGrant = grant5Reels,
                effectiveDate = "2026-12-20",
            ),
        )
    }

    @Test
    fun `time limit reached locks app when not in unlock window and unlocks on midnight rollover`() {
        val todayUsage = DailyUsage("2026-12-19", ig.packageName, accessibilityMs = 600_000L)
        assertTrue(
            LimitEvaluator.isLocked(ig, todayUsage, 0L, 0, null, nowElapsedMs = 1_000L, currentBootCount = 1, observeOnly = false, CountingMode.SCROLL_AND_TIME),
        )
        // New effective date has zero usage -> automatically unlocked
        val nextDayUsage: DailyUsage? = null
        assertFalse(
            LimitEvaluator.isLocked(ig, nextDayUsage, 0L, 0, null, nowElapsedMs = 1_000L, currentBootCount = 1, observeOnly = false, CountingMode.SCROLL_AND_TIME),
        )
    }

    @Test
    fun `unflushed live scroll hitting scroll limit locks immediately`() {
        val usage = DailyUsage("2026-12-19", ig.packageName, accessibilityMs = 10_000L, scrollCount = 18)
        assertFalse(
            LimitEvaluator.isLocked(ig, usage, 0L, liveScrolls = 1, null, 1_000L, 1, observeOnly = false, CountingMode.SCROLL_AND_TIME),
        )
        assertTrue(
            LimitEvaluator.isLocked(ig, usage, 0L, liveScrolls = 2, null, 1_000L, 1, observeOnly = false, CountingMode.SCROLL_AND_TIME),
        )
    }

    @Test
    fun `time only mode ignores scroll limit`() {
        val usage = DailyUsage("2026-12-19", ig.packageName, accessibilityMs = 10_000L, scrollCount = 999)
        assertFalse(
            LimitEvaluator.isLocked(ig, usage, 0L, liveScrolls = 10, null, 1_000L, 1, observeOnly = false, CountingMode.TIME_ONLY),
        )
    }

    @Test
    fun `expiry timer re-locks after 10 minute elapsed window and boot count change expires unlock`() {
        val usage = DailyUsage("2026-12-19", ig.packageName, accessibilityMs = 600_000L)
        val lockState = LockState(ig.packageName, unlockedUntilElapsed = 601_000L, bootCount = 5)

        assertFalse(LimitEvaluator.isLocked(ig, usage, 0L, 0, lockState, nowElapsedMs = 300_000L, currentBootCount = 5, observeOnly = false, CountingMode.SCROLL_AND_TIME))
        assertEquals(301_000L, LimitEvaluator.remainingUnlockMs(lockState, 300_000L, 5))

        // At exact expiry elapsed moment -> locked
        assertTrue(LimitEvaluator.isLocked(ig, usage, 0L, 0, lockState, nowElapsedMs = 601_000L, currentBootCount = 5, observeOnly = false, CountingMode.SCROLL_AND_TIME))

        // Reboot changed bootCount -> expired immediately even at smaller elapsedRealtime
        assertTrue(LimitEvaluator.isLocked(ig, usage, 0L, 0, lockState, nowElapsedMs = 10_000L, currentBootCount = 6, observeOnly = false, CountingMode.SCROLL_AND_TIME))
    }

    @Test
    fun `doze early wakeup recomputes remaining instead of locking and live segment is included`() {
        val usage = DailyUsage("2026-12-19", ig.packageName, accessibilityMs = 540_000L) // 9 min
        // Live segment 30s -> 9.5 min used -> remaining 30s
        val remaining = LimitEvaluator.remainingTimeUntilLockMs(ig, usage, liveSegmentMs = 30_000L, lockState = null, nowElapsedMs = 50_000L, currentBootCount = 1, observeOnly = false)
        assertEquals(30_000L, remaining)
        assertFalse(LimitEvaluator.isLocked(ig, usage, liveSegmentMs = 30_000L, 0, null, 50_000L, 1, observeOnly = false, CountingMode.SCROLL_AND_TIME))
        // At exact remaining elapsed (+60s) -> locked
        assertTrue(LimitEvaluator.isLocked(ig, usage, liveSegmentMs = 60_000L, 0, null, 80_000L, 1, observeOnly = false, CountingMode.SCROLL_AND_TIME))
    }

    @Test
    fun `mid day limit lower locks immediately and raise unlocks immediately`() {
        val usage = DailyUsage("2026-12-19", ig.packageName, accessibilityMs = 300_000L, scrollCount = 10) // 5 min
        val lowered = ig.copy(timeLimitMin = 4)
        assertTrue(LimitEvaluator.isLocked(lowered, usage, 0L, 0, null, 1_000L, 1, observeOnly = false, CountingMode.SCROLL_AND_TIME))

        val raised = ig.copy(timeLimitMin = 15, scrollLimit = 50)
        assertFalse(LimitEvaluator.isLocked(raised, usage, 0L, 0, null, 1_000L, 1, observeOnly = false, CountingMode.SCROLL_AND_TIME))
    }
}
