package com.scrollix.app.spike

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.scrollix.app.MainActivity

class SpikeOverlayController(
    private val service: AccessibilityService,
) {
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var overlayView: View? = null

    fun show() {
        if (overlayView != null) return
        val params = WindowManager.LayoutParams(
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

        val minTouchPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            48f,
            service.resources.displayMetrics,
        ).toInt()

        val container = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#FF111318"))
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(service).apply {
            text = "Scrollix Focus Overlay (Spike)"
            setTextColor(Color.WHITE)
            textSize = 22f
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(service).apply {
            text = "Tap Unlock to test launching Scrollix from the accessibility overlay."
            setTextColor(Color.parseColor("#FFC4C7D0"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 48)
        }

        val unlockBtn = Button(service).apply {
            text = "Unlock"
            contentDescription = "Unlock app and open Scrollix"
            minimumHeight = minTouchPx
            minimumWidth = minTouchPx
            setOnClickListener {
                hide()
                val launchIntent = Intent(service, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    putExtra(MainActivity.EXTRA_FROM_SPIKE_OVERLAY, true)
                }
                service.startActivity(launchIntent)
            }
        }

        val closeBtn = Button(service).apply {
            text = "Close"
            contentDescription = "Close overlay and return home"
            minimumHeight = minTouchPx
            minimumWidth = minTouchPx
            setOnClickListener {
                hide()
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            }
        }

        container.addView(title)
        container.addView(subtitle)
        container.addView(unlockBtn)
        container.addView(closeBtn)

        runCatching {
            windowManager.addView(container, params)
            overlayView = container
            SpikeDiagnosticsStore.setOverlayVisible(true)
        }.onFailure {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        }
    }

    fun hide() {
        val view = overlayView ?: return
        runCatching { windowManager.removeViewImmediate(view) }
        overlayView = null
        SpikeDiagnosticsStore.setOverlayVisible(false)
    }
}
