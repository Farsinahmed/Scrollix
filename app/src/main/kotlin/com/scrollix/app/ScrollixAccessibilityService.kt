package com.scrollix.app

import android.accessibilityservice.AccessibilityService
import android.app.ForegroundServiceStartNotAllowedException
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.scrollix.app.accessibility.BrowserUrlReader
import com.scrollix.app.accessibility.ShortFormSurfaceDetector
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.overlay.FloatingShortcutController
import com.scrollix.app.overlay.FocusOverlayController
import com.scrollix.app.overlay.MainActivityForegroundTracker
import com.scrollix.app.service.TrackingForegroundService
import com.scrollix.app.tracking.QuickUsageSnapshot
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.tracking.TrackingHost
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.repository.UsageRepository
import com.scrollix.core.model.LimitTriggerReason
import com.scrollix.core.model.ScrollSample
import com.scrollix.core.model.WebBrowserCatalog
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ScrollixAccessibilityService : AccessibilityService(), TrackingHost {

    @Inject
    lateinit var trackingEngine: TrackingEngine

    @Inject
    lateinit var notificationHelper: NotificationHelper

    @Inject
    lateinit var settingsDataStore: SettingsDataStore

    @Inject
    lateinit var usageRepository: UsageRepository

    private var overlayController: FocusOverlayController? = null
    private var floatingShortcutController: FloatingShortcutController? = null
    private var serviceScope: CoroutineScope? = null
    private var latestShortcutEnabled: Boolean = false
    private var latestScreenInteractive: Boolean = true

    @Volatile
    private var scrollEventsEnabledFlag: Boolean = true
    @Volatile
    private var browserContentEventsEnabledFlag: Boolean = false
    @Volatile
    private var cachedSurfacePackage: String? = null
    @Volatile
    private var cachedSurfaceShortForm: Boolean = false
    @Volatile
    private var cachedSurfaceCheckedElapsedMs: Long = Long.MIN_VALUE
    @Volatile
    private var cachedWebShortFormBrowser: String? = null
    @Volatile
    private var cachedWebShortFormValue: Boolean = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        serviceScope = scope

        overlayController = FocusOverlayController(
            service = this,
            trackingEngine = trackingEngine,
            notificationHelper = notificationHelper,
            spikeOverlayLaunchSupported = null,
        )
        floatingShortcutController = FloatingShortcutController(
            service = this,
            onRequestSnapshot = { onReady ->
                scope.launch {
                    val snap = runCatching { trackingEngine.getQuickUsageSnapshot() }
                        .getOrElse {
                            QuickUsageSnapshot(
                                observeOnly = false,
                                totalUsedMsToday = 0L,
                                apps = emptyList(),
                            )
                        }
                    onReady(snap)
                }
            },
        )
        startFloatingShortcutObservers(scope)

        scrollEventsEnabledFlag = true
        browserContentEventsEnabledFlag = false
        updateServiceEventTypes()
        trackingEngine.onHostConnected(this)
        startOptionalKeepAliveService()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val eventType = event.eventType
        val pkg = event.packageName?.toString()

        if (eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            if (trackingEngine.canDropScrollEventImmediately(pkg)) return
            val sample = extractScrollSample(pkg!!, event, trackingEngine.nowElapsedMs())
            if (WebBrowserCatalog.isBrowser(pkg)) {
                if (trackingEngine.needsBrowserProbeOnScroll(pkg)) {
                    val webMatch = BrowserUrlReader.resolveTrackedWebMatch(this, pkg)
                    updateCachedWebShortForm(pkg, webMatch.isShortFormScrollSurface)
                    trackingEngine.onBrowserUrlAndScrollSample(
                        pkg,
                        webMatch.trackedPackage,
                        sample,
                        webMatch.isShortFormScrollSurface,
                    )
                } else {
                    val webShortForm = if (cachedWebShortFormBrowser == pkg) {
                        cachedWebShortFormValue
                    } else {
                        val resolved = BrowserUrlReader.resolveTrackedWebMatch(this, pkg).isShortFormScrollSurface
                        updateCachedWebShortForm(pkg, resolved)
                        resolved
                    }
                    trackingEngine.onScrollSample(sample, isShortFormSurface = webShortForm)
                }
            } else {
                val isShortForm = resolveNativeShortFormSurfaceForScroll(pkg, sample.elapsedMs)
                trackingEngine.onScrollSample(sample, isShortFormSurface = isShortForm)
            }
        } else if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pkg.isNullOrBlank()) return
            if (pkg == packageName && !MainActivityForegroundTracker.isMainActivityForeground) {
                return
            }
            val elapsedMs = trackingEngine.nowElapsedMs()
            val webMatch = if (WebBrowserCatalog.isBrowser(pkg)) {
                BrowserUrlReader.resolveTrackedWebMatch(this, pkg)
            } else {
                null
            }
            if (webMatch != null) {
                updateCachedWebShortForm(pkg, webMatch.isShortFormScrollSurface)
            } else {
                clearCachedWebShortForm()
            }
            if (ShortFormSurfaceDetector.requiresShortFormFiltering(pkg)) {
                updateNativeShortFormSurfaceCache(pkg, elapsedMs)
            } else {
                clearNativeShortFormSurfaceCache()
            }
            trackingEngine.onWindowStateChanged(pkg, resolveActiveImePackage(), elapsedMs, webMatch?.trackedPackage)
        } else if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (WebBrowserCatalog.isBrowser(pkg)) {
                val resolvedWebMatch = BrowserUrlReader.resolveTrackedWebMatch(this, pkg)
                updateCachedWebShortForm(pkg!!, resolvedWebMatch.isShortFormScrollSurface)
                trackingEngine.onBrowserUrlResolved(pkg, resolvedWebMatch.trackedPackage)
            } else if (ShortFormSurfaceDetector.requiresShortFormFiltering(pkg)) {
                val nowElapsed = event.eventTime.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
                if (cachedSurfacePackage != pkg || (nowElapsed - cachedSurfaceCheckedElapsedMs) >= SURFACE_CONTENT_THROTTLE_MS) {
                    updateNativeShortFormSurfaceCache(pkg!!, nowElapsed)
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayController?.onConfigurationChanged()
        floatingShortcutController?.onConfigurationChanged()
    }

    override fun onInterrupt() {
        trackingEngine.onHostInterruptOrDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        trackingEngine.onHostDisconnected()
        tearDownOverlaysAndScope()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        trackingEngine.onHostInterruptOrDestroy()
        tearDownOverlaysAndScope()
        super.onDestroy()
    }

    private fun tearDownOverlaysAndScope() {
        serviceScope?.cancel()
        serviceScope = null
        overlayController?.hide()
        overlayController = null
        floatingShortcutController?.hideAll()
        floatingShortcutController = null
    }

    override fun setScrollEvents(enabled: Boolean) {
        if (scrollEventsEnabledFlag != enabled) {
            scrollEventsEnabledFlag = enabled
            runOnMain { updateServiceEventTypes() }
        }
    }

    override fun setBrowserContentEvents(enabled: Boolean) {
        if (browserContentEventsEnabledFlag != enabled) {
            browserContentEventsEnabledFlag = enabled
            runOnMain { updateServiceEventTypes() }
        }
    }

    private fun resolveNativeShortFormSurfaceForScroll(pkg: String, elapsedMs: Long): Boolean {
        if (!ShortFormSurfaceDetector.requiresShortFormFiltering(pkg)) return true
        // Always perform a fresh structural check so comment/like/share sheets block immediately.
        updateNativeShortFormSurfaceCache(pkg, elapsedMs)
        return cachedSurfaceShortForm
    }

    private fun updateNativeShortFormSurfaceCache(pkg: String, elapsedMs: Long) {
        cachedSurfaceShortForm = ShortFormSurfaceDetector.isInShortFormPlayer(this, pkg)
        cachedSurfacePackage = pkg
        cachedSurfaceCheckedElapsedMs = elapsedMs
    }

    private fun clearNativeShortFormSurfaceCache() {
        cachedSurfacePackage = null
        cachedSurfaceShortForm = false
        cachedSurfaceCheckedElapsedMs = Long.MIN_VALUE
    }

    private fun updateCachedWebShortForm(browserPkg: String, isShortForm: Boolean) {
        cachedWebShortFormBrowser = browserPkg
        cachedWebShortFormValue = isShortForm
    }

    private fun clearCachedWebShortForm() {
        cachedWebShortFormBrowser = null
        cachedWebShortFormValue = false
    }

    private fun updateServiceEventTypes() {
        val info = serviceInfo ?: return
        val types = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            (if (scrollEventsEnabledFlag) AccessibilityEvent.TYPE_VIEW_SCROLLED else 0) or
            (if (browserContentEventsEnabledFlag) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED else 0)
        if (info.eventTypes != types) {
            info.eventTypes = types
            serviceInfo = info
        }
    }

    override fun performHomeAction(): Boolean =
        performGlobalAction(GLOBAL_ACTION_HOME)

    override fun isOverlayVisible(): Boolean =
        overlayController?.isOverlayVisible() == true

    override fun showFocusOverlay(packageName: String, triggerReason: LimitTriggerReason) {
        runOnMain {
            overlayController?.show(packageName, triggerReason)
            syncFloatingShortcutVisibility()
        }
    }

    override fun hideFocusOverlay() {
        runOnMain {
            overlayController?.hide()
            syncFloatingShortcutVisibility()
        }
    }

    override fun onForegroundPackageChanged(packageName: String, isNeutral: Boolean) {
        runOnMain {
            overlayController?.onForegroundPackageChanged(packageName, isNeutral)
            syncFloatingShortcutVisibility()
        }
    }

    private fun startFloatingShortcutObservers(scope: CoroutineScope) {
        scope.launch {
            combine(
                settingsDataStore.settings.map { it.floatingShortcutEnabled }.distinctUntilChanged(),
                trackingEngine.liveState.map { it.isScreenInteractive }.distinctUntilChanged(),
            ) { enabled, interactive ->
                enabled to interactive
            }.collect { (enabled, interactive) ->
                latestShortcutEnabled = enabled
                latestScreenInteractive = interactive
                syncFloatingShortcutVisibility()
            }
        }
        scope.launch {
            trackingEngine.usageSnapshot.collect { snapshot ->
                floatingShortcutController?.updateSnapshot(snapshot)
            }
        }
        scope.launch {
            usageRepository.observeTrackedApps().collect {
                floatingShortcutController?.refreshIfVisible()
            }
        }
    }

    private fun syncFloatingShortcutVisibility() {
        val suppressed = !latestScreenInteractive || (overlayController?.isOverlayVisible() == true)
        floatingShortcutController?.setState(
            enabled = latestShortcutEnabled,
            suppressed = suppressed,
        )
    }

    override fun postUsageWarningNotification(packageName: String, label: String, thresholdPct: Int) {
        notificationHelper.postUsageWarning(packageName, label, thresholdPct)
    }

    override fun postBreakReminderNotification(packageName: String, label: String) {
        notificationHelper.postBreakReminder(packageName, label)
    }

    private fun runOnMain(block: () -> Unit) {
        if (mainLooper.isCurrentThread) {
            block()
        } else {
            mainExecutor.execute(block)
        }
    }

    private fun startOptionalKeepAliveService() {
        try {
            val intent = Intent(this, TrackingForegroundService::class.java)
            startForegroundService(intent)
            trackingEngine.setKeepAliveUnavailable(false)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException || e is SecurityException) {
                if (BuildConfig.DEBUG) {
                    Log.d("ScrollixA11y", "Optional keep-alive service unavailable", e)
                }
                trackingEngine.setKeepAliveUnavailable(true)
            } else {
                if (BuildConfig.DEBUG) {
                    Log.d("ScrollixA11y", "Optional keep-alive service start failed", e)
                }
                trackingEngine.setKeepAliveUnavailable(true)
            }
        }
    }

    private fun resolveActiveImePackage(): String? {
        val flat = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?: return null
        return flat.substringBefore('/').takeIf { it.isNotBlank() }
    }

    companion object {
        private const val SURFACE_CONTENT_THROTTLE_MS = 100L

        fun extractScrollSample(
            packageName: String,
            event: AccessibilityEvent,
            overrideElapsedMs: Long? = null,
        ): ScrollSample {
            val elapsed = overrideElapsedMs ?: (event.eventTime.takeIf { it > 0L } ?: SystemClock.elapsedRealtime())
            return ScrollSample(
                packageName = packageName,
                elapsedMs = elapsed,
                dx = event.scrollDeltaX,
                dy = event.scrollDeltaY,
            )
        }
    }
}
