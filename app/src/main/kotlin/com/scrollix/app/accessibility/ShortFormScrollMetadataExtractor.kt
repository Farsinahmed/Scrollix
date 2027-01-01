package com.scrollix.app.accessibility

import android.view.accessibility.AccessibilityEvent
import com.scrollix.core.model.ScrollSample

/**
 * Extracts ONLY structural pager identity (source view resource ID and adapter fromIndex)
 * for supported native short-form video apps so Scrollix counts only when the visible Reel/Short
 * changes. Never reads text, content descriptions, class names, or user content.
 */
object ShortFormScrollMetadataExtractor {

    fun attachPagerMetadata(
        sample: ScrollSample,
        event: AccessibilityEvent,
        isWeb: Boolean,
    ): ScrollSample {
        if (isWeb) return sample.copy(isWeb = true)
        if (!ShortFormSurfaceDetector.requiresShortFormFiltering(sample.packageName)) return sample

        val viewId = runCatching {
            val src = event.source ?: return@runCatching null
            try {
                src.viewIdResourceName
            } finally {
                @Suppress("DEPRECATION")
                runCatching { src.recycle() }
            }
        }.getOrNull()

        val fromIdx = runCatching { event.fromIndex }.getOrDefault(-1)
        return sample.copy(
            viewId = viewId,
            fromIndex = fromIdx,
            isWeb = false,
        )
    }
}
