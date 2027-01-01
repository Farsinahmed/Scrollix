package com.scrollix.core.domain

import com.scrollix.core.model.ScrollDirection
import com.scrollix.core.model.ScrollDirectionClassifier
import com.scrollix.core.model.ScrollSample
import com.scrollix.core.model.ScrollThresholdConfig

data class ScrollDetectionResult(
    val direction: ScrollDirection,
    val countedScrolls: Int,
    val usedUnknownDirection: Boolean,
    val dropReason: String? = null,
    val gapSinceLastEventMs: Long = Long.MAX_VALUE,
)

/**
 * Tracks visible Reel/Short transitions, enforces directional/pager-view filtering + fling-settle
 * quiet gap, and counts forward transitions when the visible reel changes.
 */
class ScrollBurstDetector {

    private var lastAcceptedElapsedMs: Long = -1L
    private var lastScrollActivityElapsedMs: Long = -1L
    private var highestVisibleIndex: Int? = null
    private var lastVisibleIndex: Int? = null

    fun onSample(
        sample: ScrollSample,
        config: ScrollThresholdConfig,
    ): ScrollDetectionResult {
        val now = sample.elapsedMs
        val gapSinceLastActivity = if (lastScrollActivityElapsedMs >= 0L) {
            (now - lastScrollActivityElapsedMs).coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE
        }
        val gapSinceLastAccepted = if (lastAcceptedElapsedMs >= 0L) {
            (now - lastAcceptedElapsedMs).coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE
        }

        if (!sample.isWeb && config.requiredViewId != null &&
            sample.viewId != null && sample.viewId != config.requiredViewId
        ) {
            return ScrollDetectionResult(
                direction = ScrollDirection.UNKNOWN,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "non_pager_view_${sample.viewId}",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        val direction = ScrollDirectionClassifier.classify(
            dx = sample.dx,
            dy = sample.dy,
            minVerticalDeltaPx = config.minVerticalDeltaPx,
        )

        if (config.requirePagerIndexAdvance && !sample.isWeb && sample.fromIndex >= 0) {
            return handlePagerIndexAdvance(sample, config, direction, now, gapSinceLastActivity)
        }

        val eligible = when (direction) {
            ScrollDirection.VERTICAL -> true
            ScrollDirection.UNKNOWN -> config.allowUnknownDirection
            ScrollDirection.HORIZONTAL,
            ScrollDirection.DIAGONAL,
            -> false
        }

        if (!eligible) {
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "direction_$direction",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        if (direction == ScrollDirection.VERTICAL && config.countForwardOnly && sample.dy <= 0) {
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "backward_scroll",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        // Track continuous fling/settle activity so multi-event flings count once per gesture.
        lastScrollActivityElapsedMs = now

        if (lastAcceptedElapsedMs >= 0L && gapSinceLastAccepted < config.debounceMs) {
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "debounce_${gapSinceLastAccepted}ms",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        if (gapSinceLastActivity < config.settleGapMs) {
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "fling_tail_${gapSinceLastActivity}ms",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        lastAcceptedElapsedMs = now
        return ScrollDetectionResult(
            direction = direction,
            countedScrolls = 1,
            usedUnknownDirection = direction == ScrollDirection.UNKNOWN,
            dropReason = null,
            gapSinceLastEventMs = gapSinceLastActivity,
        )
    }

    private fun handlePagerIndexAdvance(
        sample: ScrollSample,
        config: ScrollThresholdConfig,
        direction: ScrollDirection,
        now: Long,
        gapSinceLastActivity: Long,
    ): ScrollDetectionResult {
        if (direction == ScrollDirection.HORIZONTAL) {
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "direction_HORIZONTAL",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        val prevLast = lastVisibleIndex
        val prevMax = highestVisibleIndex
        lastVisibleIndex = sample.fromIndex

        // If the Reels pager reloads back to index 0 from a deeper reel (e.g. tab reload/refresh), reset cleanly.
        if (prevMax != null && prevMax >= 2 && sample.fromIndex == 0 && (prevLast == null || prevLast > 1)) {
            highestVisibleIndex = 0
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "pager_index_reset_0",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        if (sample.dx == 0 && sample.dy == 0) {
            highestVisibleIndex = maxOf(prevMax ?: sample.fromIndex, sample.fromIndex)
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "pager_index_seed_${sample.fromIndex}",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        if (prevMax == null) {
            highestVisibleIndex = sample.fromIndex
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "pager_index_init_${sample.fromIndex}",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        if (config.countForwardOnly && sample.dy < 0) {
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
                dropReason = "backward_scroll",
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        if (sample.fromIndex > prevMax) {
            highestVisibleIndex = sample.fromIndex
            lastScrollActivityElapsedMs = now
            lastAcceptedElapsedMs = now
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 1,
                usedUnknownDirection = false,
                dropReason = null,
                gapSinceLastEventMs = gapSinceLastActivity,
            )
        }

        return ScrollDetectionResult(
            direction = direction,
            countedScrolls = 0,
            usedUnknownDirection = false,
            dropReason = "same_or_prev_reel_${sample.fromIndex}_max_$prevMax",
            gapSinceLastEventMs = gapSinceLastActivity,
        )
    }

    fun reset() {
        lastAcceptedElapsedMs = -1L
        lastScrollActivityElapsedMs = -1L
        highestVisibleIndex = null
        lastVisibleIndex = null
    }
}
