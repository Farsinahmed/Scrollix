package com.scrollix.app.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeShortsTransitionTrackerTest {

    private fun settled(top: Int = 117, bottom: Int = 2199): YouTubeShortsStructureSnapshot =
        YouTubeShortsStructureSnapshot(
            hasPlayer = true,
            hasBlocker = false,
            recyclerTop = top,
            recyclerBottom = bottom,
            childCount = 1,
            firstChildTop = top,
            firstChildBottom = bottom,
        )

    private fun transitioning(firstChildBottom: Int, top: Int = 117, bottom: Int = 2199): YouTubeShortsStructureSnapshot =
        YouTubeShortsStructureSnapshot(
            hasPlayer = true,
            hasBlocker = false,
            recyclerTop = top,
            recyclerBottom = bottom,
            childCount = 2,
            firstChildTop = top,
            firstChildBottom = firstChildBottom,
        )

    @Test
    fun countsFiveForwardSwipesMatchingCapturedMotoG64Events() {
        val tracker = YouTubeShortsTransitionTracker()
        var t = 10_000L

        // Initial settled Short on open must not count
        assertFalse(tracker.onStructureSnapshot(settled(), t))

        // Captured transitions from Moto G64 5G logs (Swipes 1..5)
        val swipeSequences = listOf(
            listOf(1869, 1314), // Swipe 1
            listOf(2089, 1492), // Swipe 2
            listOf(1913, 287),  // Swipe 3
            listOf(1929, 400),  // Swipe 4
            listOf(1892),       // Swipe 5 (single-frame fling before settle)
        )

        var total = 0
        for (frames in swipeSequences) {
            for (bottom in frames) {
                t += 150L
                assertFalse(tracker.onStructureSnapshot(transitioning(bottom), t))
            }
            t += 150L
            if (tracker.onStructureSnapshot(settled(), t)) {
                total++
            }
            t += 2_500L
        }

        assertEquals(5, total)
        // Trailing delayed TYPE_VIEW_SCROLLED within 1.8s after Swipe 5 is suppressed
        assertTrue(tracker.shouldSuppressTrailingViewScrolled(t - 2_500L + 871L))
        // Later TYPE_VIEW_SCROLLED beyond suppression window is allowed
        assertFalse(tracker.shouldSuppressTrailingViewScrolled(t + 2_000L))
    }

    @Test
    fun ignoresBackwardSwipeAndSlowReboundDrag() {
        val tracker = YouTubeShortsTransitionTracker()
        var t = 1_000L
        assertFalse(tracker.onStructureSnapshot(settled(), t))

        // Backward swipe: previous child(0) enters small from top and grows downward (423 -> 788 -> settled)
        t += 200L
        assertFalse(tracker.onStructureSnapshot(transitioning(423), t))
        t += 200L
        assertFalse(tracker.onStructureSnapshot(transitioning(788), t))
        t += 200L
        assertFalse(tracker.onStructureSnapshot(settled(), t))

        // Partial drag up and release back to same Short (2050 -> 1950 -> 2120 -> settled)
        t += 2_000L
        assertFalse(tracker.onStructureSnapshot(transitioning(2050), t))
        t += 150L
        assertFalse(tracker.onStructureSnapshot(transitioning(1950), t))
        t += 150L
        assertFalse(tracker.onStructureSnapshot(transitioning(2120), t))
        t += 150L
        assertFalse(tracker.onStructureSnapshot(settled(), t))
    }

    @Test
    fun ignoresEventsWhenBlockerIsVisibleOrLeftShortsPlayer() {
        val tracker = YouTubeShortsTransitionTracker()
        var t = 1_000L
        assertFalse(tracker.onStructureSnapshot(settled(), t))

        // Swipe starts, then comments sheet (hasBlocker=true) opens -> resets state
        t += 150L
        assertFalse(tracker.onStructureSnapshot(transitioning(1800), t))
        t += 150L
        assertFalse(
            tracker.onStructureSnapshot(
                YouTubeShortsStructureSnapshot(
                    hasPlayer = false,
                    hasBlocker = true,
                    recyclerTop = 117,
                    recyclerBottom = 2199,
                    childCount = 1,
                    firstChildTop = 117,
                    firstChildBottom = 2199,
                ),
                t,
            ),
        )

        // Closing comments returns to settled Short -> must NOT count as a swipe
        t += 300L
        assertFalse(tracker.onStructureSnapshot(settled(), t))
    }
}
