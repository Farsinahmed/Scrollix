package com.scrollix.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollDirectionClassifierTest {

    private val minDy = 40

    @Test
    fun `vertical stream classifies as VERTICAL`() {
        assertEquals(ScrollDirection.VERTICAL, ScrollDirectionClassifier.classify(dx = 0, dy = 40, minVerticalDeltaPx = minDy))
        assertEquals(ScrollDirection.VERTICAL, ScrollDirectionClassifier.classify(dx = 20, dy = 120, minVerticalDeltaPx = minDy))
        assertEquals(ScrollDirection.VERTICAL, ScrollDirectionClassifier.classify(dx = 30, dy = 60, minVerticalDeltaPx = minDy))
    }

    @Test
    fun `horizontal carousel classifies as HORIZONTAL`() {
        assertEquals(ScrollDirection.HORIZONTAL, ScrollDirectionClassifier.classify(dx = 120, dy = 0, minVerticalDeltaPx = minDy))
        assertEquals(ScrollDirection.HORIZONTAL, ScrollDirectionClassifier.classify(dx = 90, dy = 20, minVerticalDeltaPx = minDy))
    }

    @Test
    fun `diagonal ratio below 2 classifies as DIAGONAL`() {
        assertEquals(ScrollDirection.DIAGONAL, ScrollDirectionClassifier.classify(dx = 35, dy = 60, minVerticalDeltaPx = minDy))
        assertEquals(ScrollDirection.DIAGONAL, ScrollDirectionClassifier.classify(dx = 60, dy = 35, minVerticalDeltaPx = minDy))
    }

    @Test
    fun `both deltas zero classifies as UNKNOWN`() {
        assertEquals(ScrollDirection.UNKNOWN, ScrollDirectionClassifier.classify(dx = 0, dy = 0, minVerticalDeltaPx = minDy))
        assertEquals(ScrollDirection.UNKNOWN, ScrollDirectionClassifier.classify(dx = 0, dy = 0, minVerticalDeltaPx = 0))
    }

    @Test
    fun `dy below minVerticalDeltaPx classifies as DIAGONAL`() {
        assertEquals(ScrollDirection.DIAGONAL, ScrollDirectionClassifier.classify(dx = 0, dy = 39, minVerticalDeltaPx = minDy))
        assertEquals(ScrollDirection.DIAGONAL, ScrollDirectionClassifier.classify(dx = 0, dy = -15, minVerticalDeltaPx = minDy))
    }

    @Test
    fun `negative deltas for scroll up classify properly`() {
        assertEquals(ScrollDirection.VERTICAL, ScrollDirectionClassifier.classify(dx = 0, dy = -150, minVerticalDeltaPx = minDy))
        assertEquals(ScrollDirection.VERTICAL, ScrollDirectionClassifier.classify(dx = -10, dy = -80, minVerticalDeltaPx = minDy))
        assertEquals(ScrollDirection.HORIZONTAL, ScrollDirectionClassifier.classify(dx = -120, dy = -10, minVerticalDeltaPx = minDy))
    }

    @Test
    fun `equal dx and dy classifies as DIAGONAL`() {
        assertEquals(ScrollDirection.DIAGONAL, ScrollDirectionClassifier.classify(dx = 80, dy = 80, minVerticalDeltaPx = minDy))
        assertEquals(ScrollDirection.DIAGONAL, ScrollDirectionClassifier.classify(dx = -50, dy = 50, minVerticalDeltaPx = minDy))
    }
}
