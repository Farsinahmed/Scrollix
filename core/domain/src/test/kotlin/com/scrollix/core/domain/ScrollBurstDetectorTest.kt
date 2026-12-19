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
    fun `first sample of vertical burst is counted retroactively`() {
        val detector = ScrollBurstDetector()
        val cfg = ScrollThresholdConfig()

        val first = detector.onSample(ScrollSample(pkg, elapsedMs = 80L, dx = 0, dy = 120), cfg)
        assertEquals(0, first.countedScrolls)

        // 2nd vertical swipe arrives after 400ms debounce and within 5s -> counts 2 retroactively
        val second = detector.onSample(ScrollSample(pkg, elapsedMs = 600L, dx = 0, dy = 120), cfg)
        assertEquals(2, second.countedScrolls)

        val third = detector.onSample(ScrollSample(pkg, elapsedMs = 1_100L, dx = 0, dy = 100), cfg)
        val fourth = detector.onSample(ScrollSample(pkg, elapsedMs = 1_600L, dx = 0, dy = 100), cfg)
        val fifth = detector.onSample(ScrollSample(pkg, elapsedMs = 2_100L, dx = 0, dy = 100), cfg)
        assertEquals(5, first.countedScrolls + second.countedScrolls + third.countedScrolls + fourth.countedScrolls + fifth.countedScrolls)
    }

    @Test
    fun `debounce drops events faster than 400ms`() {
        val detector = ScrollBurstDetector()
        val cfg = ScrollThresholdConfig(debounceMs = 400L)

        detector.onSample(ScrollSample(pkg, elapsedMs = 1_000L, dx = 0, dy = 100), cfg)
        val tooFast = detector.onSample(ScrollSample(pkg, elapsedMs = 1_250L, dx = 0, dy = 100), cfg)
        assertEquals(0, tooFast.countedScrolls)

        val valid = detector.onSample(ScrollSample(pkg, elapsedMs = 1_450L, dx = 0, dy = 100), cfg)
        assertEquals(2, valid.countedScrolls)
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
    fun `unknown stream counts only when allowUnknownDirection true and caps at APPROXIMATE`() {
        val detectorOn = ScrollBurstDetector()
        val cfgOn = ScrollThresholdConfig(allowUnknownDirection = true)
        assertEquals(0, detectorOn.onSample(ScrollSample(pkg, 100L, 0, 0), cfgOn).countedScrolls)
        val burst = detectorOn.onSample(ScrollSample(pkg, 600L, 0, 0), cfgOn)
        assertEquals(2, burst.countedScrolls)
        assertTrue(burst.usedUnknownDirection)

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
}
