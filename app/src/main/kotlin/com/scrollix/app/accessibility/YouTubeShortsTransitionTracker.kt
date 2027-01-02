package com.scrollix.app.accessibility

/**
 * Structural-only snapshot of YouTube's Shorts pager ([reel_recycler] and its top child bounds).
 * Never reads text, content descriptions, or any user content.
 */
data class YouTubeShortsStructureSnapshot(
    val hasPlayer: Boolean,
    val hasBlocker: Boolean,
    val recyclerTop: Int,
    val recyclerBottom: Int,
    val childCount: Int,
    val firstChildTop: Int,
    val firstChildBottom: Int,
) {
    val recyclerHeight: Int
        get() = (recyclerBottom - recyclerTop).coerceAtLeast(0)

    val firstChildHeight: Int
        get() = (firstChildBottom - firstChildTop).coerceAtLeast(0)

    fun toDebugSummary(): String =
        "hasPlayer=$hasPlayer hasBlocker=$hasBlocker recycler=[$recyclerTop..$recyclerBottom] children=$childCount c0=[$firstChildTop..$firstChildBottom]"
}

/**
 * Detects forward YouTube Shorts transitions from structural RecyclerView paging changes
 * ([TYPE_WINDOW_CONTENT_CHANGED]) because YouTube's [reel_recycler] suppresses
 * [TYPE_VIEW_SCROLLED] on most swipes.
 *
 * Pure state machine: safe to unit test without Android framework dependencies.
 */
class YouTubeShortsTransitionTracker {

    private var hasSettledOnce: Boolean = false
    private var inTransition: Boolean = false
    private var transitionStartedElapsedMs: Long = Long.MIN_VALUE
    private var transitionFrames: Int = 0
    private var transitionRecyclerTop: Int = 0
    private var transitionRecyclerBottom: Int = 0
    private var initialTransitionBottom: Int = 0
    private var lastTransitionBottom: Int = 0
    private var minTransitionBottom: Int = Int.MAX_VALUE
    private var lastCountedElapsedMs: Long = Long.MIN_VALUE

    fun reset() {
        hasSettledOnce = false
        clearTransition()
    }

    fun shouldSuppressTrailingViewScrolled(nowElapsedMs: Long): Boolean {
        if (lastCountedElapsedMs == Long.MIN_VALUE) return false
        return (nowElapsedMs - lastCountedElapsedMs) in 0L..TRAILING_SCROLL_SUPPRESS_MS
    }

    fun onStructureSnapshot(
        snapshot: YouTubeShortsStructureSnapshot,
        elapsedMs: Long,
    ): Boolean {
        if (!snapshot.hasPlayer || snapshot.hasBlocker || snapshot.recyclerHeight <= 0 || snapshot.childCount <= 0) {
            reset()
            return false
        }

        val recyclerHeight = snapshot.recyclerHeight
        val isSettled = snapshot.childCount == 1 &&
            snapshot.firstChildHeight >= (recyclerHeight * SETTLED_HEIGHT_RATIO).toInt()

        if (isSettled) {
            val counted = if (inTransition) {
                evaluateCompletedTransition(snapshot, elapsedMs)
            } else {
                false
            }
            hasSettledOnce = true
            clearTransition()
            return counted
        }

        if (inTransition && (elapsedMs - transitionStartedElapsedMs) > MAX_TRANSITION_DURATION_MS) {
            clearTransition()
        }

        if (snapshot.childCount >= 2 && hasSettledOnce) {
            if (!inTransition) {
                inTransition = true
                transitionStartedElapsedMs = elapsedMs
                transitionFrames = 1
                transitionRecyclerTop = snapshot.recyclerTop
                transitionRecyclerBottom = snapshot.recyclerBottom
                initialTransitionBottom = snapshot.firstChildBottom
                lastTransitionBottom = snapshot.firstChildBottom
                minTransitionBottom = snapshot.firstChildBottom
            } else {
                transitionFrames++
                lastTransitionBottom = snapshot.firstChildBottom
                minTransitionBottom = minOf(minTransitionBottom, snapshot.firstChildBottom)
            }
        }
        return false
    }

    private fun evaluateCompletedTransition(
        settledSnapshot: YouTubeShortsStructureSnapshot,
        elapsedMs: Long,
    ): Boolean {
        if (lastCountedElapsedMs != Long.MIN_VALUE &&
            (elapsedMs - lastCountedElapsedMs) < MIN_TRANSITION_COOLDOWN_MS
        ) {
            return false
        }

        val recyclerHeight = maxOf(
            settledSnapshot.recyclerHeight,
            transitionRecyclerBottom - transitionRecyclerTop,
        )
        val minAdvancePx = maxOf(MIN_ADVANCE_PX, (recyclerHeight * MIN_ADVANCE_RATIO).toInt())
        val monotonicShrink = lastTransitionBottom <= minTransitionBottom + REBOUND_TOLERANCE_PX
        val advancedFarEnough = (transitionRecyclerBottom - minTransitionBottom) >= minAdvancePx

        val isForward = if (transitionFrames >= 2) {
            monotonicShrink && advancedFarEnough && lastTransitionBottom < initialTransitionBottom
        } else {
            val outgoingTopShare = initialTransitionBottom - transitionRecyclerTop
            val minOutgoingHeight = (recyclerHeight * SINGLE_FRAME_OUTGOING_RATIO).toInt()
            advancedFarEnough && outgoingTopShare >= minOutgoingHeight
        }

        if (!isForward) return false
        lastCountedElapsedMs = elapsedMs
        return true
    }

    private fun clearTransition() {
        inTransition = false
        transitionStartedElapsedMs = Long.MIN_VALUE
        transitionFrames = 0
        transitionRecyclerTop = 0
        transitionRecyclerBottom = 0
        initialTransitionBottom = 0
        lastTransitionBottom = 0
        minTransitionBottom = Int.MAX_VALUE
    }

    companion object {
        private const val SETTLED_HEIGHT_RATIO = 0.80f
        private const val MIN_ADVANCE_PX = 160
        private const val MIN_ADVANCE_RATIO = 0.08f
        private const val REBOUND_TOLERANCE_PX = 40
        private const val SINGLE_FRAME_OUTGOING_RATIO = 0.45f
        private const val MIN_TRANSITION_COOLDOWN_MS = 350L
        private const val MAX_TRANSITION_DURATION_MS = 4_000L
        const val TRAILING_SCROLL_SUPPRESS_MS = 1_800L
    }
}
