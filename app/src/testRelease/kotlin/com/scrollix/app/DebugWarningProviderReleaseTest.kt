package com.scrollix.app

import com.scrollix.app.di.DebugWarningProviderImpl
import org.junit.Assert.assertNull
import org.junit.Test

class DebugWarningProviderReleaseTest {

    @Test
    fun `releaseProviderAlwaysReturnsNull`() {
        val provider = DebugWarningProviderImpl()
        assertNull(provider.getDualServiceWarning())
    }
}
