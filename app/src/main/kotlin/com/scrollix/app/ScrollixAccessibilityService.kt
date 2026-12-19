package com.scrollix.app

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.scrollix.app.spike.SpikeBridge
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.NeutralWindowConfig
import com.scrollix.core.model.ScrollSample

class ScrollixAccessibilityService : AccessibilityService(), SpikeHostCallbacks {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentForegroundPackage: String? = null
    private var scrollEventsEnabled: Boolean = true

    override fun onServiceConnected() {
        super.onServiceConnected()
        currentForegroundPackage = null
        setScrollEvents(true)
        SpikeBridge.onServiceConnected(this, this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val eventType = event.eventType
        val pkg = event.packageName?.toString()
        val elapsedMs = if (event.eventTime > 0L) event.eventTime else SystemClock.elapsedRealtime()

        when (eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg.isNullOrBlank()) return
                val activeIme = resolveActiveImePackage()
                if (!NeutralWindowConfig.isNeutralPackage(pkg, activeIme)) {
                    currentForegroundPackage = pkg
                    setScrollEvents(AppCatalog.isSupported(pkg))
                }
                SpikeBridge.onWindowStateChanged(pkg, activeIme, ::setScrollEvents)
            }

            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (pkg == null || !AppCatalog.isSupported(pkg)) return
                val fg = currentForegroundPackage
                if (fg != null && fg != pkg) return
                if (fg == null) {
                    currentForegroundPackage = pkg
                    setScrollEvents(true)
                }
                val sample = ScrollSample(
                    packageName = pkg,
                    elapsedMs = elapsedMs,
                    dx = event.scrollDeltaX,
                    dy = event.scrollDeltaY,
                )
                SpikeBridge.onScrollSample(sample)
            }
        }
    }

    override fun onInterrupt() {
        // No-op for Milestone 1.5 spike.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        mainHandler.removeCallbacksAndMessages(null)
        SpikeBridge.onServiceDisconnected()
        return super.onUnbind(intent)
    }

    override fun requestOverlayNow() {
        SpikeBridge.showOverlay()
    }

    override fun requestOverlayDelayed(delayMs: Long) {
        mainHandler.postDelayed({ SpikeBridge.showOverlay() }, delayMs)
    }

    override fun dismissOverlay() {
        SpikeBridge.hideOverlay()
    }

    override fun goHome() {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun setScrollEvents(enabled: Boolean) {
        val info = serviceInfo ?: return
        val types = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            (if (enabled) AccessibilityEvent.TYPE_VIEW_SCROLLED else 0)
        if (info.eventTypes != types) {
            info.eventTypes = types
            serviceInfo = info
        }
        scrollEventsEnabled = enabled
        SpikeBridge.onScrollEventsFlagChanged(enabled)
    }

    private fun resolveActiveImePackage(): String? {
        val flat = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?: return null
        return flat.substringBefore('/').takeIf { it.isNotBlank() }
    }
}
