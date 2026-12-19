package com.scrollix.app.overlay

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tracks whether MainActivity itself is in the resumed foreground so Scrollix's own TYPE_ACCESSIBILITY_OVERLAY
 * window events are not misinterpreted as leaving the locked app.
 */
object MainActivityForegroundTracker {
    private val foreground = AtomicBoolean(false)

    val isMainActivityForeground: Boolean
        get() = foreground.get()

    fun setForeground(isForeground: Boolean) {
        foreground.set(isForeground)
    }
}
