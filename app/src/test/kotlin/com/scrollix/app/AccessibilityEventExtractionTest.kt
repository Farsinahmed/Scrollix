package com.scrollix.app

import android.view.accessibility.AccessibilityEvent
import com.scrollix.core.model.AppCatalog
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccessibilityEventExtractionTest {

    @Test
    fun `extractScrollSampleReadsOnlyAllowedFieldsOnMockedAccessibilityEvent`() {
        val mockEvent = Mockito.mock(AccessibilityEvent::class.java) { invocation ->
            when (invocation.method.name) {
                "getEventType" -> AccessibilityEvent.TYPE_VIEW_SCROLLED
                "getPackageName" -> AppCatalog.INSTAGRAM_PACKAGE
                "getEventTime" -> 12_345L
                "getScrollDeltaX" -> -4
                "getScrollDeltaY" -> 180
                else -> throw AssertionError("Forbidden AccessibilityEvent method called: ${invocation.method.name}")
            }
        }

        val sample = ScrollixAccessibilityService.extractScrollSample(
            packageName = AppCatalog.INSTAGRAM_PACKAGE,
            event = mockEvent,
        )
        assertEquals(AppCatalog.INSTAGRAM_PACKAGE, sample.packageName)
        assertEquals(12_345L, sample.elapsedMs)
        assertEquals(-4, sample.dx)
        assertEquals(180, sample.dy)
    }
}
