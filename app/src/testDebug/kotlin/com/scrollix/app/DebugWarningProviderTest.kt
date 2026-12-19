package com.scrollix.app

import com.scrollix.app.di.DebugWarningProviderImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DebugWarningProviderTest {

    @Test
    fun `debugWarningAppearsOnlyWhenBothServicesAreEnabled`() {
        val pkg = "test.scrollix.pkg"
        val realOnly = "$pkg/com.scrollix.app.ScrollixAccessibilityService"
        val spikeOnly = "$pkg/com.scrollix.app.spike.SpikeAccessibilityService"
        val both = "$realOnly:$spikeOnly"

        assertNull(DebugWarningProviderImpl.warningIfBothEnabled(null, pkg))
        assertNull(DebugWarningProviderImpl.warningIfBothEnabled("", pkg))
        assertNull(DebugWarningProviderImpl.warningIfBothEnabled(realOnly, pkg))
        assertNull(DebugWarningProviderImpl.warningIfBothEnabled(spikeOnly, pkg))
        assertEquals(
            DebugWarningProviderImpl.DUAL_SERVICE_WARNING,
            DebugWarningProviderImpl.warningIfBothEnabled(both, pkg),
        )
    }
}
