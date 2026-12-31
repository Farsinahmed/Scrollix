package com.scrollix.app.overlay

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PixelFormat
import android.graphics.Typeface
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
import android.widget.FrameLayout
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
import com.scrollix.core.model.LimitTriggerReason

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
    private var activeTriggerReason: LimitTriggerReason = LimitTriggerReason.TIME
    private var showingStayOptions: Boolean = false
    private var statusMessageView: TextView? = null
    private var primaryMessage: String = DEFAULT_SUBTITLE
    private var audioFocusRequest: AudioFocusRequest? = null
    private var activePendingIntent: PendingIntent? = null
    private var activeTokenNonce: String? = null

    private var watchdogRunnable: Runnable? = null
    private var resumeTimeoutRunnable: Runnable? = null

    fun isOverlayVisible(): Boolean = overlayView != null
    fun currentPackage(): String? = activeLockedPackage
    fun currentTriggerReason(): LimitTriggerReason = activeTriggerReason
    fun currentParams(): WindowManager.LayoutParams? = currentLayoutParams
    fun isAudioFocusHeld(): Boolean = audioFocusRequest != null
    fun hasActivePendingIntent(): Boolean = activePendingIntent != null

    fun show(
        packageName: String,
        triggerReason: LimitTriggerReason = LimitTriggerReason.TIME,
    ) {
        if (overlayView != null && activeLockedPackage == packageName && activeTriggerReason == triggerReason) return
        if (overlayView != null) {
            hide()
        }
        activeLockedPackage = packageName
        activeTriggerReason = triggerReason
        showingStayOptions = false
        primaryMessage = subtitleForReason(triggerReason)

        requestTransientMediaFocusAndPause()
        attachOverlayView(packageName, triggerReason)
    }

    private fun subtitleForReason(reason: LimitTriggerReason): String = when (reason) {
        LimitTriggerReason.TIME -> "Daily time limit reached. Locked until local midnight."
        LimitTriggerReason.REELS -> "Daily reel limit reached. Locked until local midnight."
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
        showingStayOptions = false
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
    }

    fun onConfigurationChanged() {
        val pkg = activeLockedPackage ?: return
        val reason = activeTriggerReason
        val existingView = overlayView ?: return
        runCatching { windowManager.removeViewImmediate(existingView) }
        overlayView = null
        statusMessageView = null
        attachOverlayView(pkg, reason)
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
        armFiveSecondWatchdogIfForeignForeground(packageName, isNeutral)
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
        triggerReason: LimitTriggerReason = activeTriggerReason,
        isAppResumedProvider: () -> Boolean = {
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        },
        pendingIntentSender: (PendingIntent) -> Unit = { pi ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle()
                pi.send(uiContext, 0, null, null, null, null, opts)
            } else {
                pi.send()
            }
        },
    ) {
        val pkg = activeLockedPackage ?: return
        cancelActivePendingIntentAndNotification()
        cancelResumeCheck()

        val token = trackingEngine.unlockTokenManager.createToken(pkg, requestedExtensionMin, triggerReason)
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

    private fun attachOverlayView(
        packageName: String,
        triggerReason: LimitTriggerReason,
    ) {
        val params = buildOverlayLayoutParams()
        val appLabel = trackingEngine.resolveAppLabel(packageName)
        val snapItem = trackingEngine.usageSnapshot.value.apps.firstOrNull { it.packageName == packageName }
        val minTouchPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            48f,
            uiContext.resources.displayMetrics,
        ).toInt()
        val padPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            20f,
            uiContext.resources.displayMetrics,
        ).toInt()

        val backToHome: () -> Unit = {
            trackingEngine.onLockPopupDismissedToHome()
            hide()
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        }

        var stayChoicesGroup: LinearLayout? = null
        var primaryActionsGroup: LinearLayout? = null
        var hintViewRef: TextView? = null

        val handleSystemBack: () -> Boolean = {
            // System Back NEVER unlocks or hides the lock popup over the app.
            if (showingStayOptions) {
                showingStayOptions = false
                stayChoicesGroup?.visibility = View.GONE
                primaryActionsGroup?.visibility = View.VISIBLE
                hintViewRef?.text = "Choose Stay to extend with your screen lock, or Back to go Home."
            }
            true
        }

        val scrim = object : FrameLayout(uiContext) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    return handleSystemBack()
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.argb(185, 17, 24, 39))
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(padPx, padPx, padPx, padPx)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val backCallback = OnBackInvokedCallback { handleSystemBack() }
            scrim.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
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
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 336f, uiContext.resources.displayMetrics).toInt(),
            (uiContext.resources.displayMetrics.widthPixels * 0.88f).toInt(),
        )
        val cornerRadiusPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            22f,
            uiContext.resources.displayMetrics,
        )
        val btnRadiusPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            14f,
            uiContext.resources.displayMetrics,
        )

        val card = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = cornerRadiusPx
                setStroke(2, Color.rgb(209, 250, 229))
            }
            elevation = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                16f,
                uiContext.resources.displayMetrics,
            )
            setPadding(padPx, padPx, padPx, padPx)
        }

        val iconSizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            60f,
            uiContext.resources.displayMetrics,
        ).toInt()
        val logoDrawable = runCatching { uiContext.packageManager.getApplicationIcon(packageName) }.getOrNull()
            ?: AppBrandDrawable(packageName)
        val grayscaleFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        val logoView = ImageView(uiContext).apply {
            setImageDrawable(logoDrawable)
            colorFilter = grayscaleFilter
            alpha = 0.88f
            layoutParams = LinearLayout.LayoutParams(iconSizePx, iconSizePx).apply {
                bottomMargin = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    12f,
                    uiContext.resources.displayMetrics,
                ).toInt()
            }
        }

        val titleView = TextView(uiContext).apply {
            text = "$appLabel is locked"
            setTextColor(Color.rgb(17, 24, 39))
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }

        val liveMetricsLine = buildLiveStatsLine(snapItem)
        val subtitleView = TextView(uiContext).apply {
            text = if (liveMetricsLine.isNotBlank()) "$primaryMessage\n$liveMetricsLine" else primaryMessage
            setTextColor(Color.rgb(75, 85, 99))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 8)
        }
        statusMessageView = subtitleView

        val hintView = TextView(uiContext).apply {
            text = "Choose Stay to extend with your screen lock, or Back to go Home."
            setTextColor(Color.rgb(107, 114, 128))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 16)
        }
        hintViewRef = hintView

        val btnGapPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            10f,
            uiContext.resources.displayMetrics,
        ).toInt()

        val unitLabel = if (triggerReason == LimitTriggerReason.REELS) "reels" else "minutes"

        val primaryGroup = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            visibility = if (showingStayOptions) View.GONE else View.VISIBLE
        }
        primaryActionsGroup = primaryGroup

        val stayGroup = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            visibility = if (showingStayOptions) View.VISIBLE else View.GONE
        }
        stayChoicesGroup = stayGroup

        val backBtn = Button(uiContext).apply {
            text = "Back"
            contentDescription = "Back to Home screen without unlocking $appLabel"
            isAllCaps = false
            setTextColor(Color.rgb(55, 65, 81))
            background = GradientDrawable().apply {
                setColor(Color.rgb(243, 244, 246))
                cornerRadius = btnRadiusPx
            }
            minimumHeight = minTouchPx
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = btnGapPx
            }
            setOnClickListener { backToHome() }
        }

        val stayBtn = Button(uiContext).apply {
            text = "Stay"
            contentDescription = "Stay and extend $appLabel"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.rgb(0, 168, 107))
                cornerRadius = btnRadiusPx
            }
            minimumHeight = minTouchPx
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                showingStayOptions = true
                primaryGroup.visibility = View.GONE
                stayGroup.visibility = View.VISIBLE
                hintView.text = "Pick +5 or +10 $unitLabel, then confirm with your phone lock:"
            }
        }

        primaryGroup.addView(backBtn)
        primaryGroup.addView(stayBtn)

        val extend5Btn = Button(uiContext).apply {
            text = "+5 $unitLabel"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.rgb(0, 168, 107))
                cornerRadius = btnRadiusPx
            }
            minimumHeight = minTouchPx
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = btnGapPx
            }
            setOnClickListener {
                onUnlockButtonClicked(requestedExtensionMin = 5, triggerReason = triggerReason)
            }
        }

        val extend10Btn = Button(uiContext).apply {
            text = "+10 $unitLabel"
            isAllCaps = false
            setTextColor(Color.rgb(0, 128, 82))
            background = GradientDrawable().apply {
                setColor(Color.rgb(230, 247, 240))
                cornerRadius = btnRadiusPx
                setStroke(2, Color.rgb(0, 168, 107))
            }
            minimumHeight = minTouchPx
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = btnGapPx
            }
            setOnClickListener {
                onUnlockButtonClicked(requestedExtensionMin = 10, triggerReason = triggerReason)
            }
        }

        val stayBackBtn = Button(uiContext).apply {
            text = "Back"
            contentDescription = "Close lock popup and go to Home screen"
            isAllCaps = false
            setTextColor(Color.rgb(75, 85, 99))
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = btnRadiusPx
            }
            minimumHeight = minTouchPx
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            setOnClickListener { backToHome() }
        }

        stayGroup.addView(extend5Btn)
        stayGroup.addView(extend10Btn)
        stayGroup.addView(stayBackBtn)

        card.addView(logoView)
        card.addView(titleView)
        card.addView(subtitleView)
        card.addView(hintView)
        card.addView(primaryGroup)
        card.addView(stayGroup)

        val cardParams = FrameLayout.LayoutParams(maxCardWidthPx, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        scrim.addView(card, cardParams)

        runCatching {
            windowManager.addView(scrim, params)
            scrim.requestFocus()
            overlayView = scrim
            currentLayoutParams = params
        }.onFailure { err ->
            android.util.Log.e("ScrollixSession", "overlay_add_failed pkg=$packageName", err)
            backToHome()
        }
    }

    private fun buildLiveStatsLine(item: com.scrollix.app.tracking.QuickUsageAppItem?): String {
        if (item == null) return ""
        val totalSec = item.usedMs / 1000L
        val min = totalSec / 60L
        val sec = totalSec % 60L
        val usedStr = if (min == 0L) "${sec}s" else "${min}m ${sec}s"
        val timePart = if (item.timeLimitMin > 0) "$usedStr / ${item.timeLimitMin}m" else usedStr
        return if (item.scrollLimit > 0 && item.countingMode != com.scrollix.core.model.CountingMode.TIME_ONLY) {
            "Today: $timePart · ${item.scrollCount} / ${item.scrollLimit} reels"
        } else {
            "Today: $timePart"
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
