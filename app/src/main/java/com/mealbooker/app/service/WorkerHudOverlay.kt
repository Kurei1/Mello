package com.mealbooker.app.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Full-screen touch-through glowing blue border + top status pill +
 * bottom "Continue Later" button shown while ProgresAccessibilityService is automating PROGRES.
 */
class WorkerHudOverlay(
    private val context: Context,
    private val onContinueLater: (() -> Unit)? = null
) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var edgeRootView: FrameLayout? = null
    private var continueRootView: TextView? = null
    private var continueLayoutParams: WindowManager.LayoutParams? = null
    private var actionRootView: TextView? = null
    private var pendingActionLabel: String? = null
    private var pendingActionClick: (() -> Unit)? = null
    private var statusText: TextView? = null
    private var pulseAnimator: ValueAnimator? = null
    private var isShowing = false
    @Volatile
    private var isSyntheticTapInProgress = false
    @Volatile
    private var continueBtnVisible = true
    private var lastMessage: String = ""
    private var lastContinueLabel: String = "Continue Later"

    fun show(initialMessage: String, continueLaterLabel: String = "Continue Later") {
        lastMessage = initialMessage
        lastContinueLabel = continueLaterLabel
        mainHandler.post {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                return@post
            }
            if (!isShowing || edgeRootView?.isAttachedToWindow == false) {
                if (isShowing) detachViewsQuietly()
                attachOverlay(initialMessage, continueLaterLabel)
            } else {
                statusText?.text = initialMessage
                continueRootView?.text = continueLaterLabel
            }
        }
    }

    fun updateStatus(message: String, continueLaterLabel: String = "Continue Later") {
        lastMessage = message
        lastContinueLabel = continueLaterLabel
        mainHandler.post {
            if (isShowing && edgeRootView?.isAttachedToWindow != false) {
                statusText?.text = message
                continueRootView?.text = continueLaterLabel
            } else {
                show(message, continueLaterLabel)
            }
        }
    }

    /**
     * Watchdog guarantee: ensures the glowing blue border stays visibly attached to WindowManager
     * throughout the entire active booking + verification session until explicitly hidden.
     */
    fun ensureAlive() {
        mainHandler.post {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                return@post
            }
            if (!isShowing || edgeRootView == null || edgeRootView?.isAttachedToWindow == false) {
                detachViewsQuietly()
                if (lastMessage.isNotBlank()) {
                    attachOverlay(lastMessage, lastContinueLabel)
                }
            } else {
                val lbl = pendingActionLabel
                val clk = pendingActionClick
                if (lbl != null && clk != null && (actionRootView == null || actionRootView?.isAttachedToWindow == false)) {
                    attachActionButtonLocked(lbl, clk)
                }
            }
        }
    }

    fun showActionButton(label: String, onClick: () -> Unit) {
        pendingActionLabel = label
        pendingActionClick = onClick
        mainHandler.post {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                return@post
            }
            attachActionButtonLocked(label, onClick)
        }
    }

    fun hideActionButton() {
        pendingActionLabel = null
        pendingActionClick = null
        mainHandler.post {
            detachActionButtonQuietly()
        }
    }

    private fun detachActionButtonQuietly() {
        actionRootView?.let { view ->
            try { windowManager.removeView(view) } catch (_: Exception) {}
        }
        actionRootView = null
    }

    private fun attachActionButtonLocked(label: String, onClick: () -> Unit) {
        val existing = actionRootView
        if (existing != null && existing.isAttachedToWindow) {
            existing.text = label
            existing.setOnClickListener { onClick.invoke() }
            return
        }
        detachActionButtonQuietly()
        val density = context.resources.displayMetrics.density
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val btnView = TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#ECFDF5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            val padH = (20 * density).toInt()
            val padV = (10 * density).toInt()
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24 * density
                setColor(Color.parseColor("#EC052E16"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#10B981"))
            }
            elevation = 12 * density
            isClickable = true
            setOnClickListener { onClick.invoke() }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (102 * density).toInt()
        }
        try {
            windowManager.addView(btnView, params)
            actionRootView = btnView
        } catch (_: Exception) {
        }
    }

    private fun detachViewsQuietly() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        edgeRootView?.let { view ->
            try { windowManager.removeView(view) } catch (_: Exception) {}
        }
        continueRootView?.let { view ->
            try { windowManager.removeView(view) } catch (_: Exception) {}
        }
        detachActionButtonQuietly()
        edgeRootView = null
        continueRootView = null
        continueLayoutParams = null
        statusText = null
        isShowing = false
    }

    /**
     * Shows or hides the "Continue Later" pill cleanly (hidden ONLY on the 2FA screen so it
     * never overlaps "لاحقاً", and visible everywhere else with zero flashing!).
     */
    fun setContinueButtonVisible(visible: Boolean) {
        continueBtnVisible = visible
        isSyntheticTapInProgress = !visible
        val applyBlock = {
            val view = continueRootView
            if (view != null && view.isAttachedToWindow) {
                val targetVis = if (visible) View.VISIBLE else View.GONE
                if (view.visibility != targetVis) {
                    view.visibility = targetVis
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyBlock()
        } else {
            mainHandler.post(applyBlock)
        }
    }

    fun hide() {
        lastMessage = ""
        continueBtnVisible = true
        isSyntheticTapInProgress = false
        pendingActionLabel = null
        pendingActionClick = null
        mainHandler.post {
            detachViewsQuietly()
        }
    }

    private fun attachOverlay(initialMessage: String, continueLaterLabel: String) {
        val density = context.resources.displayMetrics.density
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Touch-through glowing border + top status pill
        val edgeContainer = FrameLayout(context)
        val edgeView = GlowingEdgeView(context)
        edgeContainer.addView(
            edgeView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padH = (14 * density).toInt()
            val padV = (8 * density).toInt()
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24 * density
                setColor(Color.parseColor("#E60B1220"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#3B82F6"))
            }
            elevation = 10 * density
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#60A5FA"))
            }
        }
        val dotSize = (8 * density).toInt()
        pill.addView(dot, LinearLayout.LayoutParams(dotSize, dotSize).apply {
            marginEnd = (8 * density).toInt()
        })

        val tv = TextView(context).apply {
            text = initialMessage
            setTextColor(Color.parseColor("#EFF6FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 2
        }
        pill.addView(tv)

        val pillParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = (46 * density).toInt()
            marginStart = (16 * density).toInt()
            marginEnd = (16 * density).toInt()
        }
        edgeContainer.addView(pill, pillParams)

        val edgeParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )

        // 2. Interactive "Continue Later" button at the bottom center
        var continueBtnView: TextView? = null
        var continueParams: WindowManager.LayoutParams? = null
        if (onContinueLater != null) {
            continueBtnView = TextView(context).apply {
                text = continueLaterLabel
                setTextColor(Color.parseColor("#FEF3C7"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                val bPadH = (22 * density).toInt()
                val bPadV = (11 * density).toInt()
                setPadding(bPadH, bPadV, bPadH, bPadV)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 26 * density
                    setColor(Color.parseColor("#EC1F160A"))
                    setStroke((1.5f * density).toInt(), Color.parseColor("#F59E0B"))
                }
                elevation = 12 * density
                isClickable = true
                visibility = if (continueBtnVisible) View.VISIBLE else View.GONE
                setOnClickListener {
                    if (isSyntheticTapInProgress) return@setOnClickListener
                    onContinueLater.invoke()
                }
            }
            continueParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = (42 * density).toInt()
            }
        }

        try {
            windowManager.addView(edgeContainer, edgeParams)
            if (continueBtnView != null && continueParams != null) {
                windowManager.addView(continueBtnView, continueParams)
            }
            edgeRootView = edgeContainer
            continueRootView = continueBtnView
            continueLayoutParams = continueParams
            statusText = tv
            isShowing = true

            pulseAnimator = ValueAnimator.ofFloat(0.55f, 1.0f).apply {
                duration = 1400L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { anim ->
                    edgeView.glowIntensity = anim.animatedValue as Float
                    edgeView.invalidate()
                }
                start()
            }
        } catch (_: Exception) {
            try { windowManager.removeView(edgeContainer) } catch (_: Exception) {}
            continueBtnView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
            isShowing = false
        }
    }

    private class GlowingEdgeView(context: Context) : View(context) {
        var glowIntensity: Float = 0.85f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#3B82F6")
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val density = resources.displayMetrics.density
            val glowDepth = 26f * density
            val alpha = (145 * glowIntensity).toInt().coerceIn(0, 255)
            val edgeColor = Color.argb(alpha, 59, 130, 246)
            val transparent = Color.argb(0, 59, 130, 246)

            paint.shader = LinearGradient(0f, 0f, 0f, glowDepth, edgeColor, transparent, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, glowDepth, paint)

            paint.shader = LinearGradient(0f, h, 0f, h - glowDepth, edgeColor, transparent, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, h - glowDepth, w, h, paint)

            paint.shader = LinearGradient(0f, 0f, glowDepth, 0f, edgeColor, transparent, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, glowDepth, h, paint)

            paint.shader = LinearGradient(w, 0f, w - glowDepth, 0f, edgeColor, transparent, Shader.TileMode.CLAMP)
            canvas.drawRect(w - glowDepth, 0f, w, h, paint)

            borderPaint.strokeWidth = 3f * density
            borderPaint.alpha = (220 * glowIntensity).toInt().coerceIn(0, 255)
            canvas.drawRect(1.5f * density, 1.5f * density, w - 1.5f * density, h - 1.5f * density, borderPaint)
        }
    }
}
