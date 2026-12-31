package com.scrollix.app.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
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
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.scrollix.app.MainActivity
import com.scrollix.app.R
import com.scrollix.app.tracking.QuickUsageAppItem
import com.scrollix.app.tracking.QuickUsageSnapshot
import com.scrollix.core.model.CountingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class EdgeHandleGestureAction {
    EXPAND_POPUP,
    SNAP_TO_EDGE,
}

object FloatingShortcutSnapper {
    fun computeSnapTargetX(
        currentX: Int,
        badgeWidthPx: Int,
        screenWidthPx: Int,
        marginPx: Int = 0,
    ): Int {
        val maxLeft = (screenWidthPx - badgeWidthPx - marginPx).coerceAtLeast(marginPx)
        val badgeCenter = currentX + badgeWidthPx / 2
        return if (badgeCenter <= screenWidthPx / 2) marginPx else maxLeft
    }

    fun classifyGestureAction(
        dx: Int,
        dy: Int,
        touchSlop: Int,
        inwardSwipeThresholdPx: Int,
        startedOnRightEdge: Boolean,
        crossEdgeFlipThresholdPx: Int,
    ): EdgeHandleGestureAction {
        if (abs(dx) <= touchSlop && abs(dy) <= touchSlop) {
            return EdgeHandleGestureAction.EXPAND_POPUP
        }
        val inwardDistance = if (startedOnRightEdge) -dx else dx
        val isCleanInwardSwipe = inwardDistance in inwardSwipeThresholdPx until crossEdgeFlipThresholdPx &&
            abs(dy) <= inwardSwipeThresholdPx
        return if (isCleanInwardSwipe) {
            EdgeHandleGestureAction.EXPAND_POPUP
        } else {
            EdgeHandleGestureAction.SNAP_TO_EDGE
        }
    }
}

/**
 * Renders a minimal, semi-translucent Samsung Edge Panel-style docked handle along the left or
 * right screen edge, expanding on tap or inward swipe into the Quick Usage panel via
 * TYPE_ACCESSIBILITY_OVERLAY (zero SYSTEM_ALERT_WINDOW permission required).
 */
class FloatingShortcutController(
    private val service: AccessibilityService,
    private val onRequestSnapshot: ((QuickUsageSnapshot) -> Unit) -> Unit,
    private val uiContext: Context = service,
) {
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var edgeHandleContainer: FrameLayout? = null
    private var edgeHandleTab: FrameLayout? = null
    private var edgeHandleParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null

    private var popupScrimView: FrameLayout? = null
    private var popupCardView: LinearLayout? = null
    private var popupScrollView: ScrollView? = null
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
    private val popupTickRunnable = object : Runnable {
        override fun run() {
            if (popupScrimView != null && isEnabled && !suppressedByFocusOrScreen) {
                refreshSnapshotAsync()
                mainHandler.postDelayed(this, 1_000L)
            }
        }
    }

    fun isHandleVisible(): Boolean = edgeHandleContainer != null
    fun isPopupVisible(): Boolean = popupScrimView != null

    fun setState(enabled: Boolean, suppressed: Boolean) {
        isEnabled = enabled
        suppressedByFocusOrScreen = suppressed
        if (!enabled || suppressed) {
            hideAll()
            return
        }
        ensureEdgeHandleAttached()
        refreshSnapshotAsync()
    }

    fun updateSnapshot(snapshot: QuickUsageSnapshot) {
        latestSnapshot = snapshot
        if (popupScrimView != null) {
            renderPopupContent(snapshot)
        }
    }

    fun refreshIfVisible() {
        if (!isEnabled || suppressedByFocusOrScreen) return
        if (popupScrimView != null) {
            refreshSnapshotAsync()
        }
    }

    fun hidePopupOnly() {
        mainHandler.removeCallbacks(popupTickRunnable)
        val scrim = popupScrimView
        popupScrimView = null
        popupCardView = null
        popupScrollView = null
        popupRowsContainer = null
        popupModePill = null
        if (scrim != null) {
            runCatching { windowManager.removeViewImmediate(scrim) }
        }
        if (isEnabled && !suppressedByFocusOrScreen) {
            ensureEdgeHandleAttached()
        }
    }

    fun hideAll() {
        mainHandler.removeCallbacks(popupTickRunnable)
        snapAnimator?.cancel()
        snapAnimator = null
        val scrim = popupScrimView
        popupScrimView = null
        popupCardView = null
        popupScrollView = null
        popupRowsContainer = null
        popupModePill = null
        if (scrim != null) {
            runCatching { windowManager.removeViewImmediate(scrim) }
        }

        val handle = edgeHandleContainer
        edgeHandleContainer = null
        edgeHandleTab = null
        edgeHandleParams = null
        if (handle != null) {
            runCatching { windowManager.removeViewImmediate(handle) }
        }
    }

    fun onConfigurationChanged() {
        if (!isEnabled || suppressedByFocusOrScreen) return
        val wasPopupOpen = popupScrimView != null
        hideAll()
        if (wasPopupOpen) {
            showPopup()
        } else {
            ensureEdgeHandleAttached()
        }
    }

    private fun refreshSnapshotAsync() {
        onRequestSnapshot { snapshot ->
            mainHandler.post {
                updateSnapshot(snapshot)
            }
        }
    }

    private fun ensureEdgeHandleAttached() {
        if (edgeHandleContainer != null || popupScrimView != null) return
        val dm = uiContext.resources.displayMetrics
        val hitWidth = dp(22)
        val tabWidth = dp(10)
        val handleHeight = dp(76)

        val container = FrameLayout(uiContext).apply {
            contentDescription = "Scrollix quick usage handle"
            isClickable = true
            isFocusable = false
            alpha = IDLE_HANDLE_ALPHA
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.width > 0 && v.height > 0) {
                    v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
                }
            }
        }

        val tabView = FrameLayout(uiContext).apply {
            elevation = dpF(4)
        }
        val gripView = View(uiContext).apply {
            background = GradientDrawable().apply {
                setColor(COLOR_EMERALD)
                cornerRadius = dpF(50)
            }
            layoutParams = FrameLayout.LayoutParams(
                dp(3),
                dp(28),
                Gravity.CENTER,
            )
        }
        tabView.addView(gripView)
        applyDockedTabAppearance(tabView, tabWidth, handleHeight, rightSide = snapToRightEdge)
        container.addView(tabView)

        val startX = if (snapToRightEdge) {
            (dm.widthPixels - hitWidth).coerceAtLeast(0)
        } else {
            0
        }
        val startY = (dm.heightPixels * savedYFraction).roundToInt()
            .coerceIn(dp(64), (dm.heightPixels - handleHeight - dp(64)).coerceAtLeast(dp(64)))

        val params = WindowManager.LayoutParams(
            hitWidth,
            handleHeight,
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
        val inwardSwipePx = dp(28)
        container.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var startedRight = snapToRightEdge
            private var isDragging = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val lp = edgeHandleParams ?: return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        snapAnimator?.cancel()
                        v.alpha = ACTIVE_HANDLE_ALPHA
                        initialX = lp.x
                        initialY = lp.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        startedRight = snapToRightEdge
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
                            val actualW = max(v.width, hitWidth)
                            val actualH = max(v.height, handleHeight)
                            lp.x = (initialX + dx).coerceIn(0, (currentDm.widthPixels - actualW).coerceAtLeast(0))
                            lp.y = (initialY + dy).coerceIn(dp(32), (currentDm.heightPixels - actualH - dp(32)).coerceAtLeast(dp(32)))
                            runCatching { windowManager.updateViewLayout(v, lp) }
                        }
                        return true
                    }

                    MotionEvent.ACTION_UP -> {
                        val dx = (event.rawX - initialTouchX).roundToInt()
                        val dy = (event.rawY - initialTouchY).roundToInt()
                        val currentDm = uiContext.resources.displayMetrics
                        val actualW = max(v.width, hitWidth)
                        val action = FloatingShortcutSnapper.classifyGestureAction(
                            dx = dx,
                            dy = dy,
                            touchSlop = touchSlop,
                            inwardSwipeThresholdPx = inwardSwipePx,
                            startedOnRightEdge = startedRight,
                            crossEdgeFlipThresholdPx = (currentDm.widthPixels * 0.45f).roundToInt(),
                        )
                        v.alpha = IDLE_HANDLE_ALPHA
                        if (action == EdgeHandleGestureAction.EXPAND_POPUP) {
                            lp.x = if (startedRight) (currentDm.widthPixels - actualW).coerceAtLeast(0) else 0
                            showPopup()
                        } else {
                            val targetX = FloatingShortcutSnapper.computeSnapTargetX(
                                currentX = lp.x,
                                badgeWidthPx = actualW,
                                screenWidthPx = currentDm.widthPixels,
                                marginPx = 0,
                            )
                            val onRight = targetX > currentDm.widthPixels / 2
                            snapToRightEdge = onRight
                            savedYFraction = (lp.y.toFloat() / currentDm.heightPixels.coerceAtLeast(1).toFloat())
                                .coerceIn(0.10f, 0.85f)
                            applyDockedTabAppearance(tabView, tabWidth, handleHeight, rightSide = onRight)
                            animateSnapX(v, lp, targetX)
                        }
                        return true
                    }

                    MotionEvent.ACTION_CANCEL -> {
                        v.alpha = IDLE_HANDLE_ALPHA
                        return true
                    }
                }
                return false
            }
        })

        runCatching {
            windowManager.addView(container, params)
            edgeHandleContainer = container
            edgeHandleTab = tabView
            edgeHandleParams = params
        }
    }

    private fun applyDockedTabAppearance(
        tabView: FrameLayout,
        tabWidthPx: Int,
        handleHeightPx: Int,
        rightSide: Boolean,
    ) {
        val radius = dpF(12)
        val radii = if (rightSide) {
            floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
        } else {
            floatArrayOf(0f, 0f, radius, radius, radius, radius, 0f, 0f)
        }
        tabView.background = GradientDrawable().apply {
            setColor(Color.argb(235, 248, 253, 250))
            cornerRadii = radii
            setStroke(dp(1), Color.argb(200, 0, 168, 107))
        }
        tabView.layoutParams = FrameLayout.LayoutParams(
            tabWidthPx,
            handleHeightPx,
            Gravity.CENTER_VERTICAL or if (rightSide) Gravity.END else Gravity.START,
        )
    }

    private fun animateSnapX(view: View, lp: WindowManager.LayoutParams, targetX: Int) {
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                if (edgeHandleContainer === view) {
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

        // Collapse edge handle cleanly while expanded panel is open.
        val handle = edgeHandleContainer
        edgeHandleContainer = null
        edgeHandleTab = null
        edgeHandleParams = null
        if (handle != null) {
            runCatching { windowManager.removeViewImmediate(handle) }
        }
        mainHandler.removeCallbacks(popupTickRunnable)
        mainHandler.postDelayed(popupTickRunnable, 1_000L)

        val dm = uiContext.resources.displayMetrics
        val scrim = object : FrameLayout(uiContext) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    hidePopupOnly()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.argb(95, 0, 0, 0))
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setOnClickListener { hidePopupOnly() }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val backCallback = OnBackInvokedCallback { hidePopupOnly() }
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

        val maxListHeightPx = (dm.heightPixels * 0.56f).roundToInt().coerceAtLeast(dp(180))
        val scrollContainer = object : ScrollView(uiContext) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cappedSpec = View.MeasureSpec.makeMeasureSpec(maxListHeightPx, View.MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cappedSpec)
            }
        }.apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val rowsLayout = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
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
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        runCatching {
            windowManager.addView(scrim, scrimParams)
            scrim.requestFocus()
            popupScrimView = scrim
            popupCardView = card
            popupScrollView = scrollContainer
            popupRowsContainer = rowsLayout
            popupModePill = modePill
            renderPopupContent(latestSnapshot)
            refreshSnapshotAsync()
        }.onFailure {
            if (isEnabled && !suppressedByFocusOrScreen) {
                ensureEdgeHandleAttached()
            }
        }
    }

    internal fun popupRowsContainerForTest(): LinearLayout? = popupRowsContainer

    private fun renderPopupContent(snapshot: QuickUsageSnapshot) {
        val rows = popupRowsContainer ?: return
        val savedScrollY = popupScrollView?.scrollY ?: 0
        popupModePill?.text = if (snapshot.observeOnly) "Baseline Observation" else "Focus Guard Active"
        rows.removeAllViews()
        if (snapshot.apps.isEmpty()) {
            val emptyView = TextView(uiContext).apply {
                text = "No apps added"
                setTextColor(COLOR_INK_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(24), dp(16), dp(24))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            rows.addView(emptyView)
        } else {
            snapshot.apps.forEachIndexed { idx, item ->
                rows.addView(buildAppRowView(item, addBottomMargin = idx < snapshot.apps.lastIndex))
            }
        }
        popupScrollView?.post { popupScrollView?.scrollTo(0, savedScrollY) }
        popupCardView?.requestLayout()
        popupScrimView?.requestLayout()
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

        val appDrawable = if (com.scrollix.core.model.AppCatalog.isSupported(item.packageName)) {
            AppBrandDrawable(item.packageName)
        } else {
            runCatching { uiContext.packageManager.getApplicationIcon(item.packageName) }.getOrNull()
                ?: AppBrandDrawable(item.packageName)
        }
        val iconView = ImageView(uiContext).apply {
            setImageDrawable(appDrawable)
            scaleType = ImageView.ScaleType.FIT_CENTER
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

        val hasTimeLimit = item.timeLimitMin > 0
        val hasScrollLimit = item.countingMode != CountingMode.TIME_ONLY && item.scrollLimit > 0
        val timeText = if (hasTimeLimit) "${formatDetailedTime(item.usedMs)} / ${item.timeLimitMin}m" else "${formatDetailedTime(item.usedMs)} today"
        val summaryText = if (hasScrollLimit) {
            "$timeText  •  ${item.scrollCount} / ${item.scrollLimit} scrolls"
        } else {
            timeText
        }
        val metricsView = TextView(uiContext).apply {
            text = summaryText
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

        val timePct = if (hasTimeLimit) {
            ((item.usedMs.toFloat() / (item.timeLimitMin * 60_000L).coerceAtLeast(1L).toFloat()) * 100f).coerceIn(0f, 100f)
        } else {
            0f
        }
        val scrollPct = if (!hasScrollLimit) {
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
        private const val IDLE_HANDLE_ALPHA = 0.78f
        private const val ACTIVE_HANDLE_ALPHA = 1.0f
        private val COLOR_EMERALD = Color.rgb(0, 168, 107)
        private val COLOR_MINT_SOFT = Color.rgb(230, 247, 240)
        private val COLOR_BORDER_MINT = Color.rgb(209, 250, 229)
        private val COLOR_INK_DARK = Color.rgb(17, 24, 39)
        private val COLOR_INK_MUTED = Color.rgb(75, 85, 99)
        private val COLOR_ALERT_RED = Color.rgb(220, 38, 38)
    }
}
