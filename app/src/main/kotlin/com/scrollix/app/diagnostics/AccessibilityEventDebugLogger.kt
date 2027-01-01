package com.scrollix.app.diagnostics

import android.view.accessibility.AccessibilityEvent
import com.scrollix.core.model.ScrollDirection
import com.scrollix.core.model.ScrollSample

/**
 * Verbose accessibility event diagnostics hook.
 * Enabled only in debug builds; release builds bind a strict no-op implementation.
 */
interface AccessibilityEventDebugLogger {
    fun logNonScrollEvent(event: AccessibilityEvent, elapsedMs: Long, note: String)
    fun logDroppedScrollEvent(event: AccessibilityEvent, elapsedMs: Long, reason: String)
    fun captureIncomingScrollEvent(event: AccessibilityEvent, sample: ScrollSample)
    fun logScrollDecision(
        sample: ScrollSample,
        shortForm: Boolean,
        direction: ScrollDirection?,
        counted: Boolean,
        reason: String,
        total: Int? = null,
    )
}

object NoOpAccessibilityEventDebugLogger : AccessibilityEventDebugLogger {
    override fun logNonScrollEvent(event: AccessibilityEvent, elapsedMs: Long, note: String) = Unit
    override fun logDroppedScrollEvent(event: AccessibilityEvent, elapsedMs: Long, reason: String) = Unit
    override fun captureIncomingScrollEvent(event: AccessibilityEvent, sample: ScrollSample) = Unit
    override fun logScrollDecision(
        sample: ScrollSample,
        shortForm: Boolean,
        direction: ScrollDirection?,
        counted: Boolean,
        reason: String,
        total: Int?,
    ) = Unit
}
