package com.scrollix.app.spike

import android.accessibilityservice.AccessibilityService
import androidx.compose.runtime.Composable
import com.scrollix.app.SpikeHook
import com.scrollix.app.SpikeHostCallbacks
import com.scrollix.core.model.ScrollSample

object SpikeBridge : SpikeHook {

    private var hostCallbacks: SpikeHostCallbacks? = null
    private var overlayController: SpikeOverlayController? = null

    override fun onServiceConnected(service: AccessibilityService, host: SpikeHostCallbacks) {
        hostCallbacks = host
        overlayController = SpikeOverlayController(service)
        SpikeDiagnosticsStore.setServiceConnected(true)
    }

    override fun onServiceDisconnected() {
        overlayController?.hide()
        overlayController = null
        hostCallbacks = null
        SpikeDiagnosticsStore.setServiceConnected(false)
    }

    override fun onWindowStateChanged(
        packageName: String,
        activeImePackage: String?,
        toggleScrollEvents: (Boolean) -> Unit,
    ) {
        SpikeDiagnosticsStore.recordWindowState(packageName)
    }

    override fun onScrollSample(sample: ScrollSample) {
        SpikeDiagnosticsStore.recordScrollSample(sample)
    }

    override fun onScrollEventsFlagChanged(enabled: Boolean) {
        SpikeDiagnosticsStore.setScrollEventsEnabled(enabled)
    }

    fun showOverlay() {
        overlayController?.show()
    }

    fun hideOverlay() {
        overlayController?.hide()
    }

    fun triggerOverlayFromUi(delayMs: Long) {
        if (delayMs <= 0L) {
            hostCallbacks?.requestOverlayNow()
        } else {
            hostCallbacks?.requestOverlayDelayed(delayMs)
        }
    }

    @Composable
    override fun SpikeContent(onLaunchUnlockFromOverlay: Boolean) {
        SpikeScreen(launchedFromOverlay = onLaunchUnlockFromOverlay)
    }
}
