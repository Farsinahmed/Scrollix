package com.scrollix.app.spike

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.NeutralWindowConfig
import com.scrollix.core.model.ScrollSample

class SpikeAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayController: SpikeOverlayController? = null
    private var currentForegroundPackage: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlayController = SpikeOverlayController(this)
        currentForegroundPackage = null
        setScrollEvents(true)
        SpikeDiagnosticsStore.setServiceConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val eventType = event.eventType
        val pkg = event.packageName?.toString()
        val elapsedMs = event.eventTime.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()

        when (eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg.isNullOrBlank()) return
                val activeIme = resolveActiveImePackage()
                if (!NeutralWindowConfig.isNeutralPackage(pkg, activeIme)) {
                    currentForegroundPackage = pkg
                    setScrollEvents(AppCatalog.isSupported(pkg))
                }
                SpikeDiagnosticsStore.recordWindowState(pkg)
            }

            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (pkg == null || !AppCatalog.isSupported(pkg)) return
                val fg = currentForegroundPackage
                if (fg != null && fg != pkg) return
                if (fg == null) {
                    currentForegroundPackage = pkg
                    setScrollEvents(true)
                }
                SpikeDiagnosticsStore.recordScrollSample(
                    ScrollSample(
                        packageName = pkg,
                        elapsedMs = elapsedMs,
                        dx = event.scrollDeltaX,
                        dy = event.scrollDeltaY,
                    ),
                )
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        mainHandler.removeCallbacksAndMessages(null)
        overlayController?.hide()
        overlayController = null
        instance = null
        SpikeDiagnosticsStore.setServiceConnected(false)
        return super.onUnbind(intent)
    }

    fun showOverlayNow() {
        overlayController?.show()
    }

    fun showOverlayDelayed(delayMs: Long) {
        mainHandler.postDelayed({ overlayController?.show() }, delayMs)
    }

    private fun setScrollEvents(enabled: Boolean) {
        val info = serviceInfo ?: return
        val types = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            (if (enabled) AccessibilityEvent.TYPE_VIEW_SCROLLED else 0)
        if (info.eventTypes != types) {
            info.eventTypes = types
            serviceInfo = info
        }
        SpikeDiagnosticsStore.setScrollEventsEnabled(enabled)
    }

    private fun resolveActiveImePackage(): String? {
        val flat = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?: return null
        return flat.substringBefore('/').takeIf { it.isNotBlank() }
    }

    companion object {
        @Volatile
        var instance: SpikeAccessibilityService? = null
            private set
    }
}
