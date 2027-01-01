package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.ScrollReliability
import com.scrollix.core.model.ScrollSample
import com.scrollix.core.model.ScrollThresholdConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollBurstDetectorTest {

    private val pkg = AppCatalog.INSTAGRAM_PACKAGE

    @Test
    fun `every qualifying swipe counts immediately once even when swipes are over 5s apart`() {
        val detector = ScrollBurstDetector()
        val cfg = ScrollThresholdConfig()

        val first = detector.onSample(ScrollSample(pkg, elapsedMs = 80L, dx = 0, dy = 120), cfg)
        assertEquals(1, first.countedScrolls)

        // Swiping after watching a 20-second Reel/Short still increments immediately by 1.
        val second = detector.onSample(ScrollSample(pkg, elapsedMs = 20_600L, dx = 0, dy = 120), cfg)
        assertEquals(1, second.countedScrolls)

        val third = detector.onSample(ScrollSample(pkg, elapsedMs = 21_100L, dx = 0, dy = 100), cfg)
        val fourth = detector.onSample(ScrollSample(pkg, elapsedMs = 21_600L, dx = 0, dy = 100), cfg)
        val fifth = detector.onSample(ScrollSample(pkg, elapsedMs = 22_100L, dx = 0, dy = 100), cfg)
        assertEquals(5, first.countedScrolls + second.countedScrolls + third.countedScrolls + fourth.countedScrolls + fifth.countedScrolls)
    }

    @Test
    fun `debounce drops events faster than 400ms`() {
        val detector = ScrollBurstDetector()
        val cfg = ScrollThresholdConfig(debounceMs = 400L)

        val first = detector.onSample(ScrollSample(pkg, elapsedMs = 1_000L, dx = 0, dy = 100), cfg)
        assertEquals(1, first.countedScrolls)
        val tooFast = detector.onSample(ScrollSample(pkg, elapsedMs = 1_250L, dx = 0, dy = 100), cfg)
        assertEquals(0, tooFast.countedScrolls)

        val valid = detector.onSample(ScrollSample(pkg, elapsedMs = 1_450L, dx = 0, dy = 100), cfg)
        assertEquals(1, valid.countedScrolls)
    }

    @Test
    fun `horizontal and diagonal and low delta samples never count`() {
        val detector = ScrollBurstDetector()
        val cfg = ScrollThresholdConfig(minVerticalDeltaPx = 40)

        assertEquals(0, detector.onSample(ScrollSample(pkg, 100L, dx = 120, dy = 0), cfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 600L, dx = 120, dy = 0), cfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 1_100L, dx = 45, dy = 60), cfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 1_600L, dx = 0, dy = 20), cfg).countedScrolls)
    }

    @Test
    fun `unknown stream counts immediately only when allowUnknownDirection true and caps at APPROXIMATE`() {
        val detectorOn = ScrollBurstDetector()
        val cfgOn = ScrollThresholdConfig(allowUnknownDirection = true)
        val first = detectorOn.onSample(ScrollSample(pkg, 100L, 0, 0), cfgOn)
        assertEquals(1, first.countedScrolls)
        assertTrue(first.usedUnknownDirection)
        val second = detectorOn.onSample(ScrollSample(pkg, 600L, 0, 0), cfgOn)
        assertEquals(1, second.countedScrolls)
        assertTrue(second.usedUnknownDirection)

        val capped = CalibrationClassifier.effectiveReliability(
            calibratedReliability = null,
            allowUnknownDirection = true,
            sawUnknownSamples = true,
            defaultReliability = ScrollReliability.GOOD,
        )
        assertEquals(ScrollReliability.APPROXIMATE, capped)

        val detectorOff = ScrollBurstDetector()
        val cfgOff = ScrollThresholdConfig(allowUnknownDirection = false)
        assertEquals(0, detectorOff.onSample(ScrollSample(pkg, 100L, 0, 0), cfgOff).countedScrolls)
        val blocked = detectorOff.onSample(ScrollSample(pkg, 600L, 0, 0), cfgOff)
        assertEquals(0, blocked.countedScrolls)
        assertFalse(blocked.usedUnknownDirection)
    }

    @Test
    fun `singleSwipeFlingTailExceeding400msAndZeroDeltaReplaysCountAtMostOnceForShortsAndReels`() {
        val detector = ScrollBurstDetector()
        val igCfg = AppCatalog.findByPackage(AppCatalog.INSTAGRAM_PACKAGE)!!.defaultThresholdConfig

        // Realistic multi-event ViewPager/RecyclerView fling spanning 650ms (0, 80, 190, 310, 460, 650ms)
        val flingTimestamps = listOf(1_000L, 1_080L, 1_190L, 1_310L, 1_460L, 1_650L)
        val counted = flingTimestamps.sumOf { ts ->
            detector.onSample(ScrollSample(pkg, ts, dx = 0, dy = 140), igCfg).countedScrolls
        }
        assertEquals(1, counted)

        // Video loop, replay, pause, like, UI updates with (0, 0) never count on Reels/Shorts
        assertEquals(0, detector.onSample(ScrollSample(pkg, 4_000L, dx = 0, dy = 0), igCfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 8_000L, dx = 0, dy = 0), igCfg).countedScrolls)

        // Next genuine swipe 10s later counts as 1
        assertEquals(1, detector.onSample(ScrollSample(pkg, 12_000L, dx = 0, dy = 180), igCfg).countedScrolls)
    }

    @Test
    fun `instagramReelsPagerCountsOnlyWhenVisibleReelIndexAdvancesForward`() {
        val detector = ScrollBurstDetector()
        val igCfg = AppCatalog.findByPackage(AppCatalog.INSTAGRAM_PACKAGE)!!.defaultThresholdConfig
        val pagerId = AppCatalog.INSTAGRAM_REELS_PAGER_VIEW_ID

        // Initial entry + idle background android:id/list RecyclerView scroll must count 0
        assertEquals(0, detector.onSample(ScrollSample(pkg, 100L, 0, 0, viewId = pagerId, fromIndex = 0), igCfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 1_000L, 0, 200, viewId = "android:id/list", fromIndex = 6), igCfg).countedScrolls)

        // Split swipe spanning > 450ms (drag start at index 0 -> settle at index 1 at +499ms -> settle repeat) counts once
        assertEquals(0, detector.onSample(ScrollSample(pkg, 2_000L, 0, 548, viewId = pagerId, fromIndex = 0), igCfg).countedScrolls)
        assertEquals(1, detector.onSample(ScrollSample(pkg, 2_499L, 0, 764, viewId = pagerId, fromIndex = 1), igCfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 2_700L, 0, 309, viewId = pagerId, fromIndex = 1), igCfg).countedScrolls)

        // Partial swipe that snaps back to index 1 counts 0
        assertEquals(0, detector.onSample(ScrollSample(pkg, 5_000L, 0, 120, viewId = pagerId, fromIndex = 1), igCfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 5_200L, 0, -120, viewId = pagerId, fromIndex = 1), igCfg).countedScrolls)

        // Forward (1 -> 2) then backward (2 -> 1) counts +1 (forward only)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 8_000L, 0, 550, viewId = pagerId, fromIndex = 1), igCfg).countedScrolls)
        assertEquals(1, detector.onSample(ScrollSample(pkg, 8_200L, 0, 800, viewId = pagerId, fromIndex = 2), igCfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 11_000L, 0, -550, viewId = pagerId, fromIndex = 2), igCfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(pkg, 11_200L, 0, -800, viewId = pagerId, fromIndex = 1), igCfg).countedScrolls)
    }

    @Test
    fun `youtubeShortsIgnoresBackgroundListsAndBackwardSwipesWhileAllowingBrowserWebScrolls`() {
        val detector = ScrollBurstDetector()
        val ytCfg = AppCatalog.findByPackage(AppCatalog.YOUTUBE_PACKAGE)!!.defaultThresholdConfig
        val ytPkg = AppCatalog.YOUTUBE_PACKAGE
        val reelId = AppCatalog.YOUTUBE_SHORTS_RECYCLER_VIEW_ID

        // Non-pager list ignored, forward swipe counted, backward swipe ignored
        assertEquals(0, detector.onSample(ScrollSample(ytPkg, 500L, 0, 400, viewId = "com.google.android.youtube:id/results"), ytCfg).countedScrolls)
        assertEquals(1, detector.onSample(ScrollSample(ytPkg, 1_000L, 0, 848, viewId = reelId), ytCfg).countedScrolls)
        assertEquals(0, detector.onSample(ScrollSample(ytPkg, 4_000L, 0, -1041, viewId = reelId), ytCfg).countedScrolls)

        // Browser web Short uses Chrome viewId and isWeb=true, so requiredViewId does not block it
        assertEquals(1, detector.onSample(ScrollSample(ytPkg, 7_000L, 0, 300, viewId = "com.android.chrome:id/compositor_view_holder", isWeb = true), ytCfg).countedScrolls)
    }
}
