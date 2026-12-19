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
 * Debounces scroll events, enforces directional filtering, and retroactively counts the 1st event of a burst.
 */
class ScrollBurstDetector {

    private var lastAcceptedElapsedMs: Long = -1L
    private var pendingFirstInBurst: Boolean = false
    private var inActiveBurst: Boolean = false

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

        val withinWindow = lastAcceptedElapsedMs >= 0L && (now - lastAcceptedElapsedMs) <= config.burstWindowMs
        lastAcceptedElapsedMs = now
        val usedUnknown = direction == ScrollDirection.UNKNOWN

        if (!withinWindow) {
            pendingFirstInBurst = true
            inActiveBurst = false
            return ScrollDetectionResult(
                direction = direction,
                countedScrolls = 0,
                usedUnknownDirection = usedUnknown,
            )
        }

        return if (pendingFirstInBurst && !inActiveBurst) {
            pendingFirstInBurst = false
            inActiveBurst = true
            // Retroactively count the 1st sample of the qualifying burst together with the 2nd.
            ScrollDetectionResult(
                direction = direction,
                countedScrolls = config.minEventsInBurst.coerceAtLeast(2),
                usedUnknownDirection = usedUnknown,
            )
        } else {
            inActiveBurst = true
            ScrollDetectionResult(
                direction = direction,
                countedScrolls = 1,
                usedUnknownDirection = usedUnknown,
            )
        }
    }

    fun reset() {
        lastAcceptedElapsedMs = -1L
        pendingFirstInBurst = false
        inActiveBurst = false
    }
}
