package com.scrollix.app.di

import android.view.accessibility.AccessibilityEvent
import com.scrollix.app.diagnostics.AccessibilityEventDebugLogger
import com.scrollix.core.model.ScrollDirection
import com.scrollix.core.model.ScrollSample
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Release builds never inspect viewIdResourceName/fromIndex or log accessibility events.
 */
@Singleton
class AccessibilityEventDebugLoggerImpl @Inject constructor() : AccessibilityEventDebugLogger {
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
