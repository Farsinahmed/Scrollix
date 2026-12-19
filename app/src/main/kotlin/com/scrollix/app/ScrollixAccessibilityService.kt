package com.scrollix.app

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.scrollix.core.model.ScrollSample

class ScrollixAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
    }

    override fun onInterrupt() = Unit

    companion object {
        fun extractScrollSample(
            packageName: String,
            event: AccessibilityEvent,
            fallbackElapsedMs: Long = SystemClock.elapsedRealtime(),
        ): ScrollSample {
            val elapsed = event.eventTime.takeIf { it > 0L } ?: fallbackElapsedMs
            return ScrollSample(
                packageName = packageName,
                elapsedMs = elapsed,
                dx = event.scrollDeltaX,
                dy = event.scrollDeltaY,
            )
        }
    }
}
