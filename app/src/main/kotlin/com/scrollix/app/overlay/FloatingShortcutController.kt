package com.scrollix.app.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.scrollix.app.MainActivity
import com.scrollix.app.R
import com.scrollix.app.tracking.QuickUsageAppItem
import com.scrollix.app.tracking.QuickUsageSnapshot
import com.scrollix.core.model.CountingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

object FloatingShortcutSnapper {
    fun computeSnapTargetX(
        currentX: Int,
        badgeWidthPx: Int,
        screenWidthPx: Int,
        marginPx: Int,
    ): Int {
        val maxLeft = (screenWidthPx - badgeWidthPx - marginPx).coerceAtLeast(marginPx)
        val badgeCenter = currentX + badgeWidthPx / 2
        return if (badgeCenter <= screenWidthPx / 2) marginPx else maxLeft
    }
}

/**
 * Renders an always-accessible draggable + edge-snapping Scrollix floating badge and a quick-usage
 * summary popup using TYPE_ACCESSIBILITY_OVERLAY (zero SYSTEM_ALERT_WINDOW permission required).
 */
class FloatingShortcutController(
    private val service: AccessibilityService,
    private val onRequestSnapshot: ((QuickUsageSnapshot) -> Unit) -> Unit,
    private val uiContext: Context = service,
) {
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var badgeView: View? = null
    private var badgeParams: WindowManager.LayoutParams? = null
    private var badgeTimeText: TextView? = null
    private var snapAnimator: ValueAnimator? = null

    private var popupScrimView: FrameLayout? = null
    private var popupRowsContainer: LinearLayout? = null
    private var popupModePill: TextView? = null

    private var isEnabled: Boolean = false
    private var suppressedByFocusOrScreen: Boolean = false
    private var latestSnapshot: QuickUsageSnapshot = QuickUsageSnapshot(
        observeOnly = false,
        totalUsedMsToday = 0L,
        apps = emptyList(),
    )

    private var snapToRightEdge: Boolean = true
    private var savedYFraction: Float = 0.42f

    fun isBadgeVisible(): Boolean = badgeView != null
    fun isPopupVisible(): Boolean = popupScrimView != null

    fun setState(enabled: Boolean, suppressed: Boolean) {
        isEnabled = enabled
        suppressedByFocusOrScreen = suppressed
        if (!enabled || suppressed) {
            hideAll()
            return
        }
        ensureBadgeAttached()
        refreshSnapshotAsync()
    }

    fun updateSnapshot(snapshot: QuickUsageSnapshot) {
        latestSnapshot = snapshot
        badgeTimeText?.text = formatCompactMinutes(snapshot.totalUsedMsToday)
        if (popupScrimView != null) {
            renderPopupContent(snapshot)
        }
    }

    fun refreshIfVisible() {
        if (!isEnabled || suppressedByFocusOrScreen) return
        if (badgeView != null || popupScrimView != null) {
            refreshSnapshotAsync()
        }
    }

    fun hidePopupOnly() {
        val scrim = popupScrimView
        popupScrimView = null
        popupRowsContainer = null
        popupModePill = null
        if (scrim != null) {
            runCatching { windowManager.removeViewImmediate(scrim) }
        }
        if (isEnabled && !suppressedByFocusOrScreen) {
            ensureBadgeAttached()
        }
    }

    fun hideAll() {
        snapAnimator?.cancel()
        snapAnimator = null
        val scrim = popupScrimView
        popupScrimView = null
        popupRowsContainer = null
        popupModePill = null
        if (scrim != null) {
            runCatching { windowManager.removeViewImmediate(scrim) }
        }

        val badge = badgeView
        badgeView = null
        badgeParams = null
        badgeTimeText = null
        if (badge != null) {
            runCatching { windowManager.removeViewImmediate(badge) }
        }
    }

    fun onConfigurationChanged() {
        if (!isEnabled || suppressedByFocusOrScreen) return
        val wasPopupOpen = popupScrimView != null
        hideAll()
        if (wasPopupOpen) {
            showPopup()
        } else {
            ensureBadgeAttached()
        }
    }

    private fun refreshSnapshotAsync() {
        onRequestSnapshot { snapshot ->
            mainHandler.post {
                updateSnapshot(snapshot)
            }
        }
    }

    private fun ensureBadgeAttached() {
        if (badgeView != null || popupScrimView != null) return
        val dm = uiContext.resources.displayMetrics
        val badgeWidth = dp(58)
        val badgeHeight = dp(68)
        val margin = dp(10)

        val root = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            contentDescription = "Scrollix quick usage shortcut"
            isClickable = true
            isFocusable = true
        }

        val circleSize = dp(52)
        val circleHolder = FrameLayout(uiContext).apply {
            layoutParams = LinearLayout.LayoutParams(circleSize, circleSize)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(dp(2), COLOR_EMERALD)
            }
            elevation = dpF(6)
        }
        val logo = ImageView(uiContext).apply {
            setImageResource(R.drawable.scrollix_brand_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(6)
            setPadding(pad, pad, pad, pad)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        circleHolder.addView(logo)

        val pillText = TextView(uiContext).apply {
            text = formatCompactMinutes(latestSnapshot.totalUsedMsToday)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(1), dp(7), dp(2))
            background = GradientDrawable().apply {
                setColor(COLOR_EMERALD)
                cornerRadius = dpF(50)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = -dp(6)
            }
            elevation = dpF(7)
        }

        root.addView(circleHolder)
        root.addView(pillText)

        val startX = if (snapToRightEdge) {
            (dm.widthPixels - badgeWidth - margin).coerceAtLeast(margin)
        } else {
            margin
        }
        val startY = (dm.heightPixels * savedYFraction).roundToInt()
            .coerceIn(dp(64), (dm.heightPixels - badgeHeight - dp(64)).coerceAtLeast(dp(64)))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }

        val touchSlop = ViewConfiguration.get(uiContext).scaledTouchSlop
        root.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isDragging = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val lp = badgeParams ?: return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        snapAnimator?.cancel()
                        initialX = lp.x
                        initialY = lp.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDragging = false
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).roundToInt()
                        val dy = (event.rawY - initialTouchY).roundToInt()
                        if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            isDragging = true
                        }
                        if (isDragging) {
                            val currentDm = uiContext.resources.displayMetrics
                            val actualW = max(v.width, badgeWidth)
                            val actualH = max(v.height, badgeHeight)
                            lp.x = (initialX + dx).coerceIn(0, (currentDm.widthPixels - actualW).coerceAtLeast(0))
                            lp.y = (initialY + dy).coerceIn(dp(32), (currentDm.heightPixels - actualH - dp(32)).coerceAtLeast(dp(32)))
                            runCatching { windowManager.updateViewLayout(v, lp) }
                        }
                        return true
                    }

                    MotionEvent.ACTION_UP -> {
                        if (!isDragging) {
                            showPopup()
                        } else {
                            val currentDm = uiContext.resources.displayMetrics
                            val actualW = max(v.width, badgeWidth)
                            val targetX = FloatingShortcutSnapper.computeSnapTargetX(
                                currentX = lp.x,
                                badgeWidthPx = actualW,
                                screenWidthPx = currentDm.widthPixels,
                                marginPx = margin,
                            )
                            snapToRightEdge = targetX > currentDm.widthPixels / 2
                            savedYFraction = (lp.y.toFloat() / currentDm.heightPixels.coerceAtLeast(1).toFloat()).coerceIn(0.1f, 0.85f)
                            animateSnapX(v, lp, targetX)
                        }
                        return true
                    }

                    MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        })

        runCatching {
            windowManager.addView(root, params)
            badgeView = root
            badgeParams = params
            badgeTimeText = pillText
        }
    }

    private fun animateSnapX(view: View, lp: WindowManager.LayoutParams, targetX: Int) {
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                if (badgeView === view) {
                    runCatching { windowManager.updateViewLayout(view, lp) }
                }
            }
            start()
        }
    }

    fun showPopup() {
        if (!isEnabled || suppressedByFocusOrScreen) return
        if (popupScrimView != null) {
            refreshSnapshotAsync()
            return
        }

        // Temporarily remove the small badge so the quick popup stays visually uncluttered.
        val badge = badgeView
        badgeView = null
        badgeParams = null
        badgeTimeText = null
        if (badge != null) {
            runCatching { windowManager.removeViewImmediate(badge) }
        }

        val dm = uiContext.resources.displayMetrics
        val scrim = FrameLayout(uiContext).apply {
            setBackgroundColor(Color.argb(95, 0, 0, 0))
            isClickable = true
            isFocusable = false
            setOnClickListener { hidePopupOnly() }
        }

        val maxCardWidth = minOf(dp(348), (dm.widthPixels * 0.90f).roundToInt())
        val card = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dpF(24)
                setStroke(dp(1), COLOR_BORDER_MINT)
            }
            elevation = dpF(14)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        // Header row
        val header = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerLogo = ImageView(uiContext).apply {
            setImageResource(R.drawable.scrollix_brand_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginEnd = dp(10)
            }
        }
        val titleCol = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val headerTitle = TextView(uiContext).apply {
            text = "Today's Usage"
            setTextColor(COLOR_INK_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val modePill = TextView(uiContext).apply {
            text = if (latestSnapshot.observeOnly) "Baseline Observation" else "Focus Guard Active"
            setTextColor(COLOR_EMERALD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
        }
        titleCol.addView(headerTitle)
        titleCol.addView(modePill)

        val closeIcon = TextView(uiContext).apply {
            text = "✕"
            setTextColor(COLOR_INK_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            contentDescription = "Close quick usage popup"
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            setOnClickListener { hidePopupOnly() }
        }

        header.addView(headerLogo)
        header.addView(titleCol)
        header.addView(closeIcon)
        card.addView(header)

        val divider = View(uiContext).apply {
            setBackgroundColor(COLOR_MINT_SOFT)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1),
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
        }
        card.addView(divider)

        val scrollContainer = ScrollView(uiContext).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                weight = 1f
            }
        }
        val rowsLayout = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollContainer.addView(rowsLayout)
        card.addView(scrollContainer)

        // Footer buttons
        val footer = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(12)
            }
        }
        val closeBtn = Button(uiContext).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(COLOR_EMERALD)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dpF(14)
                setStroke(dp(1), COLOR_BORDER_MINT)
            }
            minimumHeight = dp(44)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { hidePopupOnly() }
        }
        val openAppBtn = Button(uiContext).apply {
            text = "Open Scrollix"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(COLOR_EMERALD)
                cornerRadius = dpF(14)
            }
            minimumHeight = dp(44)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
            setOnClickListener {
                launchMainActivity()
            }
        }
        footer.addView(closeBtn)
        footer.addView(openAppBtn)
        card.addView(footer)

        val cardParams = FrameLayout.LayoutParams(
            maxCardWidth,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        )
        scrim.addView(card, cardParams)

        val scrimParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        runCatching {
            windowManager.addView(scrim, scrimParams)
            popupScrimView = scrim
            popupRowsContainer = rowsLayout
            popupModePill = modePill
            renderPopupContent(latestSnapshot)
            refreshSnapshotAsync()
        }.onFailure {
            if (isEnabled && !suppressedByFocusOrScreen) {
                ensureBadgeAttached()
            }
        }
    }

    private fun renderPopupContent(snapshot: QuickUsageSnapshot) {
        val rows = popupRowsContainer ?: return
        popupModePill?.text = if (snapshot.observeOnly) "Baseline Observation" else "Focus Guard Active"
        rows.removeAllViews()
        snapshot.apps.forEachIndexed { idx, item ->
            rows.addView(buildAppRowView(item, addBottomMargin = idx < snapshot.apps.lastIndex))
        }
    }

    private fun buildAppRowView(item: QuickUsageAppItem, addBottomMargin: Boolean): View {
        val container = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(248, 253, 250))
                cornerRadius = dpF(16)
                setStroke(dp(1), if (item.isLocked) Color.rgb(245, 194, 194) else COLOR_BORDER_MINT)
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (addBottomMargin) bottomMargin = dp(8)
            }
        }

        val topRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val iconView = ImageView(uiContext).apply {
            setImageDrawable(AppBrandDrawable(item.packageName))
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginEnd = dp(10)
            }
        }

        val nameView = TextView(uiContext).apply {
            text = item.label
            setTextColor(COLOR_INK_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val statusLabel = when {
            !item.enabled -> "Paused"
            item.observeOnly -> "Observe-only"
            item.isLocked -> "Locked"
            else -> "Active"
        }
        val statusColor = if (item.isLocked) COLOR_ALERT_RED else COLOR_EMERALD
        val statusBg = if (item.isLocked) Color.rgb(254, 242, 242) else COLOR_MINT_SOFT
        val badgeView = TextView(uiContext).apply {
            text = statusLabel
            setTextColor(statusColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable().apply {
                setColor(statusBg)
                cornerRadius = dpF(50)
            }
        }

        topRow.addView(iconView)
        topRow.addView(nameView)
        topRow.addView(badgeView)
        container.addView(topRow)

        val scrollSummary = if (item.countingMode == CountingMode.TIME_ONLY) {
            "Time-only"
        } else {
            "${item.scrollCount} / ${item.scrollLimit} scrolls"
        }
        val metricsView = TextView(uiContext).apply {
            text = "${formatDetailedTime(item.usedMs)} / ${item.timeLimitMin}m  •  $scrollSummary"
            setTextColor(COLOR_INK_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(5)
                bottomMargin = dp(6)
            }
        }
        container.addView(metricsView)

        val timePct = ((item.usedMs.toFloat() / (item.timeLimitMin * 60_000L).coerceAtLeast(1L).toFloat()) * 100f)
            .coerceIn(0f, 100f)
        val scrollPct = if (item.countingMode == CountingMode.TIME_ONLY) {
            0f
        } else {
            ((item.scrollCount.toFloat() / item.scrollLimit.coerceAtLeast(1).toFloat()) * 100f).coerceIn(0f, 100f)
        }
        val peakPct = max(timePct, scrollPct).roundToInt()

        val progressBar = ProgressBar(uiContext, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = peakPct
            val trackBg = GradientDrawable().apply {
                setColor(COLOR_MINT_SOFT)
                cornerRadius = dpF(50)
            }
            val fillDrawable = ClipDrawable(
                GradientDrawable().apply {
                    setColor(if (item.isLocked || peakPct >= 100) COLOR_ALERT_RED else COLOR_EMERALD)
                    cornerRadius = dpF(50)
                },
                Gravity.START,
                ClipDrawable.HORIZONTAL,
            )
            progressDrawable = LayerDrawable(arrayOf(trackBg, fillDrawable)).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6),
            )
        }
        container.addView(progressBar)

        return container
    }

    private fun launchMainActivity() {
        val intent = Intent(service, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            service,
            POPUP_OPEN_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val launched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val opts = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
            runCatching { pi.send(service, 0, null, null, null, null, opts) }.isSuccess
        } else {
            runCatching { pi.send() }.isSuccess
        }
        if (!launched) {
            runCatching { service.startActivity(intent) }
        }
        hidePopupOnly()
    }

    private fun formatCompactMinutes(ms: Long): String {
        val min = ms / 60_000L
        return if (min < 60L) "${min}m" else "${min / 60}h${min % 60}m"
    }

    private fun formatDetailedTime(ms: Long): String {
        val totalSec = ms / 1000L
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return if (min == 0L) "${sec}s" else "${min}m ${sec}s"
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        uiContext.resources.displayMetrics,
    ).toInt()

    private fun dpF(value: Int): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        uiContext.resources.displayMetrics,
    )

    companion object {
        private const val POPUP_OPEN_REQUEST_CODE = 42_101
        private val COLOR_EMERALD = Color.rgb(0, 168, 107)
        private val COLOR_MINT_SOFT = Color.rgb(230, 247, 240)
        private val COLOR_BORDER_MINT = Color.rgb(209, 250, 229)
        private val COLOR_INK_DARK = Color.rgb(17, 24, 39)
        private val COLOR_INK_MUTED = Color.rgb(75, 85, 99)
        private val COLOR_ALERT_RED = Color.rgb(220, 38, 38)
    }
}
