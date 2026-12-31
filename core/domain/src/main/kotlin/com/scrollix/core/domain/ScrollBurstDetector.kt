package com.scrollix.core.domain

import com.scrollix.core.model.ScrollDirection
import com.scrollix.core.model.ScrollDirectionClassifier
import com.scrollix.core.model.ScrollSample
import com.scrollix.core.model.ScrollThresholdConfig

data class ScrollDetectionResult(
    val direction: ScrollDirection,
    val countedScrolls: Int,
    val usedUnknownDirection: Boolean,
)

/**
 * Debounces scroll events, enforces directional filtering, and immediately counts each qualifying swipe once.
 */
class ScrollBurstDetector {

    private var lastAcceptedElapsedMs: Long = -1L

    fun onSample(
        sample: ScrollSample,
        config: ScrollThresholdConfig,
    ): ScrollDetectionResult {
        val direction = ScrollDirectionClassifier.classify(
            dx = sample.dx,
            dy = sample.dy,
            minVerticalDeltaPx = config.minVerticalDeltaPx,
        )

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
            )
        }

        val now = sample.elapsedMs
        if (lastAcceptedElapsedMs >= 0L && (now - lastAcceptedElapsedMs) < config.debounceMs) {
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = false,
            )
        }

        lastAcceptedElapsedMs = now
        return ScrollDetectionResult(
            direction = direction,
            countedScrolls = 1,
            usedUnknownDirection = direction == ScrollDirection.UNKNOWN,
        )
    }

    fun reset() {
        lastAcceptedElapsedMs = -1L
    }
}
