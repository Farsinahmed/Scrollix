package com.scrollix.core.model

import kotlin.math.abs

/**
 * Pure direction classifier shared by the domain burst detector and debug spike diagnostics.
 */
object ScrollDirectionClassifier {
    fun classify(
        dx: Int,
        dy: Int,
        minVerticalDeltaPx: Int,
    ): ScrollDirection {
        val ax = abs(dx)
        val ay = abs(dy)
        return when {
            ax == 0 && ay == 0 -> ScrollDirection.UNKNOWN
            ay >= minVerticalDeltaPx && ay >= 2 * ax -> ScrollDirection.VERTICAL
            ax > 0 && ax > 2 * ay -> ScrollDirection.HORIZONTAL
            else -> ScrollDirection.DIAGONAL
        }
    }
}
