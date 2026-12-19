package com.scrollix.app.overlay

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import com.scrollix.core.model.AppCatalog

/**
 * Vector-drawn Android Canvas Drawable matching Scrollix's Compose AppBrandIcon for overlay Views.
 */
class AppBrandDrawable(
    private val packageName: String,
) : Drawable() {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fgStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
    }
    private val fgFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return

        val corner = w * 0.28f
        val rect = RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        val save = canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        val localRect = RectF(0f, 0f, w, h)

        when (packageName) {
            AppCatalog.INSTAGRAM_PACKAGE -> {
                bgPaint.shader = LinearGradient(
                    0f,
                    h,
                    w,
                    0f,
                    intArrayOf(
                        Color.rgb(253, 218, 119),
                        Color.rgb(245, 133, 41),
                        Color.rgb(221, 42, 123),
                        Color.rgb(129, 52, 175),
                        Color.rgb(81, 91, 212),
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(localRect, corner, corner, bgPaint)
                fgStrokePaint.color = Color.WHITE
                fgStrokePaint.strokeWidth = w * 0.085f
                val inset = w * 0.22f
                canvas.drawRoundRect(
                    RectF(inset, inset, w - inset, h - inset),
                    w * 0.16f,
                    w * 0.16f,
                    fgStrokePaint,
                )
                canvas.drawCircle(w * 0.5f, h * 0.5f, w * 0.145f, fgStrokePaint)
                fgFillPaint.color = Color.WHITE
                canvas.drawCircle(w * 0.69f, h * 0.31f, w * 0.045f, fgFillPaint)
            }

            AppCatalog.YOUTUBE_PACKAGE -> {
                bgPaint.shader = null
                bgPaint.color = Color.rgb(255, 0, 0)
                canvas.drawRoundRect(localRect, corner, corner, bgPaint)
                fgFillPaint.color = Color.WHITE
                val tri = Path().apply {
                    moveTo(w * 0.40f, h * 0.31f)
                    lineTo(w * 0.40f, h * 0.69f)
                    lineTo(w * 0.69f, h * 0.50f)
                    close()
                }
                canvas.drawPath(tri, fgFillPaint)
            }

            AppCatalog.FACEBOOK_PACKAGE -> {
                bgPaint.shader = null
                bgPaint.color = Color.rgb(24, 119, 242)
                canvas.drawRoundRect(localRect, corner, corner, bgPaint)
                textPaint.color = Color.WHITE
                textPaint.textSize = h * 0.72f
                val fm = textPaint.fontMetrics
                val baseline = h * 0.56f - (fm.ascent + fm.descent) * 0.5f
                canvas.drawText("f", w * 0.53f, baseline, textPaint)
            }

            AppCatalog.SNAPCHAT_PACKAGE -> {
                bgPaint.shader = null
                bgPaint.color = Color.rgb(255, 252, 0)
                canvas.drawRoundRect(localRect, corner, corner, bgPaint)
                fgFillPaint.color = Color.WHITE
                fgStrokePaint.color = Color.rgb(17, 24, 39)
                fgStrokePaint.strokeWidth = w * 0.07f
                val ghost = Path().apply {
                    moveTo(w * 0.50f, h * 0.22f)
                    cubicTo(w * 0.34f, h * 0.22f, w * 0.32f, h * 0.42f, w * 0.32f, h * 0.54f)
                    lineTo(w * 0.25f, h * 0.66f)
                    lineTo(w * 0.34f, h * 0.69f)
                    lineTo(w * 0.39f, h * 0.76f)
                    lineTo(w * 0.61f, h * 0.76f)
                    lineTo(w * 0.66f, h * 0.69f)
                    lineTo(w * 0.75f, h * 0.66f)
                    lineTo(w * 0.68f, h * 0.54f)
                    cubicTo(w * 0.68f, h * 0.42f, w * 0.66f, h * 0.22f, w * 0.50f, h * 0.22f)
                    close()
                }
                canvas.drawPath(ghost, fgFillPaint)
                canvas.drawPath(ghost, fgStrokePaint)
            }

            else -> {
                bgPaint.shader = null
                bgPaint.color = Color.rgb(0, 168, 107)
                canvas.drawRoundRect(localRect, corner, corner, bgPaint)
            }
        }
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) {
        bgPaint.alpha = alpha
        fgStrokePaint.alpha = alpha
        fgFillPaint.alpha = alpha
        textPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bgPaint.colorFilter = colorFilter
        fgStrokePaint.colorFilter = colorFilter
        fgFillPaint.colorFilter = colorFilter
        textPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
