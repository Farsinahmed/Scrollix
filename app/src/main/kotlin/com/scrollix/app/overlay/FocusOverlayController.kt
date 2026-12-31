package com.scrollix.app.overlay

import android.accessibilityservice.AccessibilityService
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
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
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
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

        if (packageName == service.packageName && MainActivityForegroundTracker.isMainActivityForeground) {
            hide()
            return
        }
        if (isNeutral || packageName == lockedPkg) {
            cancelWatchdog()
            return
        }
        // Keep the full-screen lock screen visible over Home after GLOBAL_ACTION_HOME until
        // the user taps Close, Back, or an Extend option.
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
        requestedExtensionMin: Int? = null,
        isAppResumedProvider: () -> Boolean = {
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        },
        pendingIntentSender: (PendingIntent) -> Unit = { it.send() },
    ) {
        val pkg = activeLockedPackage ?: return
        cancelActivePendingIntentAndNotification()
        cancelResumeCheck()

        val token = trackingEngine.unlockTokenManager.createToken(pkg, requestedExtensionMin)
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
        val appLabel = trackingEngine.resolveAppLabel(packageName)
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
        val appLabel = trackingEngine.resolveAppLabel(packageName)
        val minTouchPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            48f,
            uiContext.resources.displayMetrics,
        ).toInt()
        val padPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            24f,
            uiContext.resources.displayMetrics,
        ).toInt()

        val closeToHome: () -> Unit = {
            hide()
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        }

        val container = object : LinearLayout(uiContext) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    closeToHome()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#FF2A2E35"))
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(padPx, padPx, padPx, padPx)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val backCallback = OnBackInvokedCallback { closeToHome() }
            container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                        backCallback,
                    )
                    v.requestFocus()
                }

                override fun onViewDetachedFromWindow(v: View) {
                    v.findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(backCallback)
                }
            })
        }

        val maxCardWidthPx = minOf(
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 320f, uiContext.resources.displayMetrics).toInt(),
            (uiContext.resources.displayMetrics.widthPixels * 0.88f).toInt(),
        )
        val iconSizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            72f,
            uiContext.resources.displayMetrics,
        ).toInt()

        val logoDrawable = runCatching { uiContext.packageManager.getApplicationIcon(packageName) }.getOrNull()
            ?: AppBrandDrawable(packageName)
        val grayscaleFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        val logoView = ImageView(uiContext).apply {
            setImageDrawable(logoDrawable)
            colorFilter = grayscaleFilter
            alpha = 0.85f
            layoutParams = LinearLayout.LayoutParams(iconSizePx, iconSizePx).apply {
                bottomMargin = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    16f,
                    uiContext.resources.displayMetrics,
                ).toInt()
            }
        }

        val titleView = TextView(uiContext).apply {
            text = "$appLabel is locked"
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
            width = maxCardWidthPx
        }

        val subtitleView = TextView(uiContext).apply {
            text = primaryMessage
            setTextColor(Color.parseColor("#FFD2D6DF"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 8)
            width = maxCardWidthPx
        }
        statusMessageView = subtitleView

        val hintView = TextView(uiContext).apply {
            text = "Choose an extension (requires your phone PIN, pattern, or password):"
            setTextColor(Color.parseColor("#FF9BA3B4"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 20)
            width = maxCardWidthPx
        }

        val cornerRadiusPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            14f,
            uiContext.resources.displayMetrics,
        )
        val btnGapPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            10f,
            uiContext.resources.displayMetrics,
        ).toInt()

        val extend5Btn = Button(uiContext).apply {
            text = "Extend 5 minutes"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF00A86B"))
                cornerRadius = cornerRadiusPx
            }
            minimumHeight = minTouchPx
            layoutParams = LinearLayout.LayoutParams(maxCardWidthPx, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = btnGapPx
            }
            setOnClickListener { onUnlockButtonClicked(requestedExtensionMin = 5) }
        }

        val extend10Btn = Button(uiContext).apply {
            text = "Extend 10 minutes"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF3B424D"))
                cornerRadius = cornerRadiusPx
                setStroke(1, Color.parseColor("#FF6B7280"))
            }
            minimumHeight = minTouchPx
            layoutParams = LinearLayout.LayoutParams(maxCardWidthPx, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = btnGapPx
            }
            setOnClickListener { onUnlockButtonClicked(requestedExtensionMin = 10) }
        }

        val closeBtn = Button(uiContext).apply {
            text = "Close"
            contentDescription = "Close $appLabel lock screen and stay on Home"
            isAllCaps = false
            setTextColor(Color.parseColor("#FFD2D6DF"))
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = cornerRadiusPx
            }
            minimumHeight = minTouchPx
            layoutParams = LinearLayout.LayoutParams(maxCardWidthPx, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { closeToHome() }
        }

        container.addView(logoView)
        container.addView(titleView)
        container.addView(subtitleView)
        container.addView(hintView)
        container.addView(extend5Btn)
        container.addView(extend10Btn)
        container.addView(closeBtn)

        runCatching {
            windowManager.addView(container, params)
            container.requestFocus()
            overlayView = container
            currentLayoutParams = params
        }.onFailure {
            closeToHome()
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
        const val DEFAULT_SUBTITLE = "Daily limit reached. Locked until local midnight."
        const val EXTRA_UNLOCK_NONCE = "extra_unlock_nonce"
        const val EXTRA_UNLOCK_PACKAGE = "extra_unlock_package"

        fun buildOverlayLayoutParams(): WindowManager.LayoutParams =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.CENTER
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
    }
}
