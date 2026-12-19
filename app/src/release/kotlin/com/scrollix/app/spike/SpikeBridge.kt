package com.scrollix.app.spike

import android.accessibilityservice.AccessibilityService
import androidx.compose.runtime.Composable
import com.scrollix.app.SpikeHook
import com.scrollix.app.SpikeHostCallbacks
import com.scrollix.core.model.ScrollSample

/**
 * Release builds exclude all spike diagnostics and overlay test code.
 */
object SpikeBridge : SpikeHook {
    override fun onServiceConnected(service: AccessibilityService, host: SpikeHostCallbacks) = Unit
    override fun onServiceDisconnected() = Unit
    override fun onWindowStateChanged(packageName: String, activeImePackage: String?, toggleScrollEvents: (Boolean) -> Unit) = Unit
    override fun onScrollSample(sample: ScrollSample) = Unit
    override fun onScrollEventsFlagChanged(enabled: Boolean) = Unit
    fun showOverlay() = Unit
    fun hideOverlay() = Unit

    @Composable
    override fun SpikeContent(onLaunchUnlockFromOverlay: Boolean) = Unit
}
