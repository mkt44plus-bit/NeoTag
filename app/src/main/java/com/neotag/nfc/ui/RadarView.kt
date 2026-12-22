package com.neotag.nfc.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Radar quét kiểu sci-fi: sweep quay, pulse khi phát hiện thẻ.
 */
class RadarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var detected: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = 0x40FFFFFF.toInt()
    }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private var angle = 0f
    private var pulse = 0f

    private val rotAnim = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2600
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            angle = it.animatedValue as Float
            invalidate()
        }
        start()
    }

    private val pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            pulse = it.animatedValue as Float
            if (detected) invalidate()
        }
        start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(cx, cy) * 0.92f
        val color = if (detected) 0xFF2BFFB0.toInt() else 0xFF14F0FF.toInt()

        // Vòng tròn đồng tâm
        for (i in 1..3) {
            ringPaint.alpha = 55
            canvas.drawCircle(cx, cy, r * i / 3f, ringPaint)
        }
        // Vòng ngoài
        ringPaint.alpha = 90
        canvas.drawCircle(cx, cy, r, ringPaint)

        // Crosshair
        ringPaint.alpha = 35
        canvas.drawLine(cx - r, cy, cx + r, cy, ringPaint)
        canvas.drawLine(cx, cy - r, cx, cy + r, ringPaint)

        // Sweep quay
        val sg = SweepGradient(
            cx, cy,
            intArrayOf(0x00000000, 0x00000000, color),
            floatArrayOf(0f, 0.72f, 1f)
        )
        sweepPaint.shader = sg
        sweepPaint.alpha = 80
        canvas.save()
        canvas.rotate(angle, cx, cy)
        canvas.drawCircle(cx, cy, r, sweepPaint)
        canvas.restore()

        // Pulse khi phát hiện thẻ
        if (detected) {
            glowPaint.style = Paint.Style.STROKE
            glowPaint.strokeWidth = 6f
            glowPaint.color = color
            glowPaint.alpha = ((1f - pulse) * 170).toInt()
            canvas.drawCircle(cx, cy, r * (0.25f + pulse * 0.75f), glowPaint)
        }

        // Điểm trung tâm
        if (detected) {
            dotGlow.color = color
            dotGlow.alpha = 60
            canvas.drawCircle(cx, cy, 40f, dotGlow)
        }
        dotPaint.color = color
        canvas.drawCircle(cx, cy, if (detected) 20f else 11f, dotPaint)
    }

    override fun onDetachedFromWindow() {
        rotAnim.cancel()
        pulseAnim.cancel()
        super.onDetachedFromWindow()
    }
}
