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
 * Debounces scroll events, enforces directional filtering + fling-settle quiet gap,
 * and immediately counts each qualifying swipe once.
 */
class ScrollBurstDetector {

    private var lastAcceptedElapsedMs: Long = -1L
    private var lastScrollActivityElapsedMs: Long = -1L

    fun onSample(
        sample: ScrollSample,
        config: ScrollThresholdConfig,
    ): ScrollDetectionResult {
        val direction = ScrollDirectionClassifier.classify(
            dx = sample.dx,
            dy = sample.dy,
            minVerticalDeltaPx = config.minVerticalDeltaPx,
        )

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

    fun reset() {
        lastAcceptedElapsedMs = -1L
        lastScrollActivityElapsedMs = -1L
    }
}
