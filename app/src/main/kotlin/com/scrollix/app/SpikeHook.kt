package com.scrollix.app

import android.accessibilityservice.AccessibilityService
import androidx.compose.runtime.Composable
import com.scrollix.core.model.ScrollSample

interface SpikeHostCallbacks {
    fun requestOverlayNow()
    fun requestOverlayDelayed(delayMs: Long)
    fun dismissOverlay()
    fun goHome()
}

interface SpikeHook {
    fun onServiceConnected(service: AccessibilityService, host: SpikeHostCallbacks)
    fun onServiceDisconnected()
    fun onWindowStateChanged(packageName: String, activeImePackage: String?, toggleScrollEvents: (Boolean) -> Unit)
    fun onScrollSample(sample: ScrollSample)
    fun onScrollEventsFlagChanged(enabled: Boolean)

    @Composable
    fun SpikeContent(onLaunchUnlockFromOverlay: Boolean)
}
