package com.scrollix.app.overlay

import android.accessibilityservice.AccessibilityService
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.scrollix.app.MainActivity
import com.scrollix.app.notification.NotificationHelper
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.core.domain.UnlockLaunchDecision
import com.scrollix.core.domain.UnlockLaunchStrategy
import com.scrollix.core.domain.UnlockToken
import com.scrollix.core.model.AppCatalog

/**
 * Renders the opaque full-screen TYPE_ACCESSIBILITY_OVERLAY, pauses media via AudioFocus + KEYCODE_MEDIA_PAUSE,
 * executes the 3-strategy unlock launch with strict PendingIntent hygiene, and runs a 5s removal watchdog.
 */
class FocusOverlayController(
    private val service: AccessibilityService,
    private val trackingEngine: TrackingEngine,
    private val notificationHelper: NotificationHelper,
    private val spikeOverlayLaunchSupported: Boolean? = null,
    private val uiContext: Context = service,
) {
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val audioManager = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var overlayView: View? = null
    private var currentLayoutParams: WindowManager.LayoutParams? = null
    private var activeLockedPackage: String? = null
    private var statusMessageView: TextView? = null
    private var primaryMessage: String = DEFAULT_SUBTITLE
    private var audioFocusRequest: AudioFocusRequest? = null
    private var activePendingIntent: PendingIntent? = null
    private var activeTokenNonce: String? = null

    private var watchdogRunnable: Runnable? = null
    private var resumeTimeoutRunnable: Runnable? = null

    fun isOverlayVisible(): Boolean = overlayView != null
    fun currentPackage(): String? = activeLockedPackage
    fun currentParams(): WindowManager.LayoutParams? = currentLayoutParams
    fun isAudioFocusHeld(): Boolean = audioFocusRequest != null
    fun hasActivePendingIntent(): Boolean = activePendingIntent != null

    fun show(packageName: String) {
        if (overlayView != null && activeLockedPackage == packageName) return
        if (overlayView != null) {
            hide()
        }
        activeLockedPackage = packageName
        primaryMessage = DEFAULT_SUBTITLE

        requestTransientMediaFocusAndPause()
        attachOverlayView(packageName)
    }

    fun hide() {
        cancelWatchdog()
        cancelResumeCheck()
        cancelActivePendingIntentAndNotification()
        abandonAudioFocus()

        val view = overlayView
        overlayView = null
        currentLayoutParams = null
        statusMessageView = null
        activeLockedPackage = null
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
    }

    fun onConfigurationChanged() {
        val pkg = activeLockedPackage ?: return
        val existingView = overlayView ?: return
        runCatching { windowManager.removeViewImmediate(existingView) }
        overlayView = null
        statusMessageView = null
        attachOverlayView(pkg)
    }

    fun onForegroundPackageChanged(packageName: String, isNeutral: Boolean) {
        val lockedPkg = activeLockedPackage ?: return
        if (overlayView == null) return

        if (isNeutral || packageName == lockedPkg) {
            cancelWatchdog()
            return
        }

        // Another regular app came to foreground: remove immediately and arm 5s fallback watchdog.
        hide()
    }

    fun armFiveSecondWatchdogIfForeignForeground(packageName: String, isNeutral: Boolean) {
        val lockedPkg = activeLockedPackage ?: return
        if (overlayView == null) return
        if (isNeutral || packageName == lockedPkg) {
            cancelWatchdog()
            return
        }
        if (watchdogRunnable == null) {
            val runnable = Runnable {
                watchdogRunnable = null
                hide()
            }
            watchdogRunnable = runnable
            mainHandler.postDelayed(runnable, WATCHDOG_TIMEOUT_MS)
        }
    }

    internal fun onUnlockButtonClicked(
        isAppResumedProvider: () -> Boolean = {
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        },
        pendingIntentSender: (PendingIntent) -> Unit = { it.send() },
    ) {
        val pkg = activeLockedPackage ?: return
        cancelActivePendingIntentAndNotification()
        cancelResumeCheck()

        val token = trackingEngine.unlockTokenManager.createToken(pkg)
        activeTokenNonce = token.nonce
        val pendingIntent = buildUnlockPendingIntent(token)
        activePendingIntent = pendingIntent

        val notificationsAllowed = notificationHelper.areNotificationsAllowed()
        val initialDecision = UnlockLaunchStrategy.decideInitial(
            packageName = pkg,
            nonce = token.nonce,
            spikeOverlayLaunchSupported = spikeOverlayLaunchSupported,
            notificationsAllowed = notificationsAllowed,
            hasUserClick = true,
        )

        when (initialDecision) {
            is UnlockLaunchDecision.SendPendingIntent -> {
                val sent = runCatching { pendingIntentSender(pendingIntent) }.isSuccess
                if (!sent) {
                    applyFallback(
                        UnlockLaunchStrategy.fallbackFromStrategy1(pkg, token.nonce, notificationsAllowed),
                        pkg,
                        pendingIntent,
                    )
                } else {
                    val timeoutRunnable = Runnable {
                        val reachedResumed = isAppResumedProvider()
                        val timeoutDecision = UnlockLaunchStrategy.onResumedCheck(
                            packageName = pkg,
                            nonce = token.nonce,
                            elapsedSinceSendMs = UnlockLaunchStrategy.RESUMED_TIMEOUT_MS,
                            reachedResumed = reachedResumed,
                            notificationsAllowed = notificationHelper.areNotificationsAllowed(),
                        )
                        if (timeoutDecision != null) {
                            applyFallback(timeoutDecision, pkg, pendingIntent)
                        }
                    }
                    resumeTimeoutRunnable = timeoutRunnable
                    mainHandler.postDelayed(timeoutRunnable, UnlockLaunchStrategy.RESUMED_TIMEOUT_MS)
                }
            }
            is UnlockLaunchDecision.FallbackNotification,
            is UnlockLaunchDecision.InAppFallbackOnly,
            -> applyFallback(initialDecision, pkg, pendingIntent)
            UnlockLaunchDecision.BlockedNoClick -> Unit
        }
    }

    private fun applyFallback(
        decision: UnlockLaunchDecision,
        packageName: String,
        pendingIntent: PendingIntent,
    ) {
        val appLabel = AppCatalog.findByPackage(packageName)?.displayName ?: packageName
        when (decision) {
            is UnlockLaunchDecision.FallbackNotification -> {
                notificationHelper.postUnlockFallbackNotification(appLabel, pendingIntent)
                primaryMessage = decision.overlayMessage
                statusMessageView?.text = decision.overlayMessage
            }
            is UnlockLaunchDecision.InAppFallbackOnly -> {
                primaryMessage = decision.primaryMessage
                statusMessageView?.text = decision.primaryMessage
            }
            else -> Unit
        }
    }

    private fun buildUnlockPendingIntent(token: UnlockToken): PendingIntent {
        val intent = Intent(uiContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_UNLOCK_NONCE, token.nonce)
            putExtra(EXTRA_UNLOCK_PACKAGE, token.packageName)
        }
        return PendingIntent.getActivity(
            uiContext,
            token.requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun cancelActivePendingIntentAndNotification() {
        activePendingIntent?.cancel()
        activePendingIntent = null
        activeTokenNonce = null
        notificationHelper.cancelUnlockNotification()
    }

    private fun attachOverlayView(packageName: String) {
        val params = buildOverlayLayoutParams()
        val appLabel = AppCatalog.findByPackage(packageName)?.displayName ?: packageName
        val minTouchPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            48f,
            uiContext.resources.displayMetrics,
        ).toInt()

        val container = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#FF0F1218"))
            setPadding(48, 48, 48, 48)
        }

        val titleView = TextView(uiContext).apply {
            text = "$appLabel is in Focus Lock"
            setTextColor(Color.WHITE)
            textSize = 22f
            gravity = Gravity.CENTER
        }

        val subtitleView = TextView(uiContext).apply {
            text = primaryMessage
            setTextColor(Color.parseColor("#FFD2D6DF"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 12)
        }
        statusMessageView = subtitleView

        val hintView = TextView(uiContext).apply {
            text = UnlockLaunchDecision.IN_APP_HINT_TEXT
            setTextColor(Color.parseColor("#FF9BA3B4"))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 36)
        }

        val unlockBtn = Button(uiContext).apply {
            text = "Unlock"
            contentDescription = "Unlock $appLabel and open Scrollix"
            minimumHeight = minTouchPx
            minimumWidth = minTouchPx
            setOnClickListener { onUnlockButtonClicked() }
        }

        val closeBtn = Button(uiContext).apply {
            text = "Close"
            contentDescription = "Close $appLabel and return to home screen"
            minimumHeight = minTouchPx
            minimumWidth = minTouchPx
            setOnClickListener {
                hide()
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            }
        }

        container.addView(titleView)
        container.addView(subtitleView)
        container.addView(hintView)
        container.addView(unlockBtn)
        container.addView(closeBtn)

        runCatching {
            windowManager.addView(container, params)
            overlayView = container
            currentLayoutParams = params
        }.onFailure {
            hide()
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        }
    }

    private fun requestTransientMediaFocusAndPause() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { /* Held transiently while overlay is shown */ }
            .build()
        audioFocusRequest = req
        runCatching { audioManager.requestAudioFocus(req) }
        runCatching {
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
        }
    }

    private fun abandonAudioFocus() {
        val req = audioFocusRequest ?: return
        audioFocusRequest = null
        runCatching { audioManager.abandonAudioFocusRequest(req) }
    }

    private fun cancelWatchdog() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        watchdogRunnable = null
    }

    private fun cancelResumeCheck() {
        resumeTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        resumeTimeoutRunnable = null
    }

    companion object {
        const val WATCHDOG_TIMEOUT_MS = 5_000L
        const val DEFAULT_SUBTITLE = "Daily limit reached. Take a mindful pause."
        const val EXTRA_UNLOCK_NONCE = "extra_unlock_nonce"
        const val EXTRA_UNLOCK_PACKAGE = "extra_unlock_package"

        fun buildOverlayLayoutParams(): WindowManager.LayoutParams =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.OPAQUE,
            ).apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
    }
}
