package com.mealbooker.app.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Style #18 Floating Circular Progress Ring badge for Mello's Calibration overlay.
 * Draws a crisp dark disc surrounded by an animated emerald progress arc and step counter (e.g. "2/18").
 */
class CalibrationRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var currentStep: Int = 1
    private var totalSteps: Int = 18
    private var animatedSweep: Float = 20f
    private var animator: ValueAnimator? = null

    private val density = resources.displayMetrics.density

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(52, 16, 185, 129) // subtle emerald halo
    }

    private val bgDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#0F172A")
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.5f * density
        color = Color.parseColor("#1E293B")
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.5f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#10B981")
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34D399")
        textSize = 12f * density
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    private val arcRect = RectF()

    fun setProgress(step: Int, total: Int) {
        currentStep = step.coerceAtLeast(1)
        totalSteps = total.coerceAtLeast(1)
        val targetSweep = (360f * currentStep / totalSteps).coerceIn(12f, 360f)
        animator?.cancel()
        animator = ValueAnimator.ofFloat(animatedSweep, targetSweep).apply {
            duration = 280L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                animatedSweep = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val outerR = (minOf(width, height) / 2f) - 2f * density
        val ringR = outerR - 4.5f * density

        // Subtle outer emerald glow halo
        canvas.drawCircle(cx, cy, outerR, glowPaint)

        // Inner dark disc
        canvas.drawCircle(cx, cy, ringR, bgDiscPaint)

        // Track & animated emerald progress arc
        arcRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
        canvas.drawOval(arcRect, trackPaint)
        canvas.drawArc(arcRect, -90f, animatedSweep, false, progressPaint)

        // Centered "step/total" label scaled adaptively to the ring's live diameter
        val label = "$currentStep/$totalSteps"
        textPaint.textSize = (minOf(width, height) * 0.22f).coerceIn(10f * density, 16f * density)
        val fm = textPaint.fontMetrics
        val textY = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, cx, textY, textPaint)
    }
}
