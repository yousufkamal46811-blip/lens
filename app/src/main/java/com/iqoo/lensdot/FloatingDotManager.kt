package com.iqoo.lensdot

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Strict process-wide singleton managing ONE EdgeDotView on the main thread.
 * Requires ONLY Settings.canDrawOverlays(context) and dot_enabled == true to display.
 */
object FloatingDotManager {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dotView: EdgeDotView? = null
    private var windowManager: WindowManager? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isTemporarilyHidden = false
    private var idleFadeRunnable: Runnable? = null

    fun showOrUpdate(context: Context) {
        val run = Runnable {
            val appCtx = context.applicationContext

            if (!Prefs.isDotEnabled(appCtx) || !Settings.canDrawOverlays(appCtx)) {
                removeInternal()
                return@Runnable
            }

            val wm = windowManager ?: appCtx.getSystemService(WindowManager::class.java)
                ?.also { windowManager = it }
                ?: return@Runnable

            val dm = appCtx.resources.displayMetrics
            val density = dm.density
            val screenW = dm.widthPixels
            val screenH = dm.heightPixels

            val dotSizeDp = Prefs.getDotSizeDp(appCtx)
            val boxPx = dpToPx(density, max(dotSizeDp + 14, 32))
            val dotOpacity = Prefs.getDotOpacity(appCtx)
            val sideRight = Prefs.isDotSideRight(appCtx)

            val minX = 0
            val maxX = max(0, screenW - boxPx)
            val minY = dpToPx(density, 60)
            val maxY = max(minY, screenH - dpToPx(density, 120))
            val defaultY = (screenH / 3).coerceIn(minY, maxY)
            val yFraction = Prefs.getDotYFraction(appCtx)
            val targetX = if (sideRight) maxX else minX
            val targetY = if (yFraction <= 0f) {
                defaultY
            } else {
                (screenH * yFraction).roundToInt().coerceIn(minY, maxY)
            }

            val existing = dotView
            val existingLp = layoutParams
            if (existing != null && existing.isAttachedToWindow && existingLp != null) {
                existing.updateVisualConfig(dotSizeDp, boxPx, dotOpacity, sideRight)
                existingLp.width = boxPx
                existingLp.height = boxPx
                if (!existing.isDragging) {
                    existingLp.x = targetX.coerceIn(minX, maxX)
                    existingLp.y = targetY.coerceIn(minY, maxY)
                }
                try {
                    wm.updateViewLayout(existing, existingLp)
                } catch (_: Throwable) {
                    // Window may be transitioning
                }
                existing.requestLayout()
                existing.invalidate()
                return@Runnable
            }

            // First-time attach (never add a second view)
            removeInternal()

            val lp = WindowManager.LayoutParams(
                boxPx,
                boxPx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = targetX.coerceIn(minX, maxX)
                y = targetY.coerceIn(minY, maxY)
            }

            val view = EdgeDotView(
                context = appCtx,
                initialDotSizeDp = dotSizeDp,
                initialBoxPx = boxPx,
                initialOpacity = dotOpacity,
                initialSideRight = sideRight,
                wm = wm,
                lp = lp,
                onTapAction = { triggerWithHide(appCtx, isLongPress = false) },
                onLongPressAction = { triggerWithHide(appCtx, isLongPress = true) },
                onUserInteraction = { scheduleIdleFade() }
            )

            try {
                wm.addView(view, lp)
                dotView = view
                layoutParams = lp
                scheduleIdleFade()
            } catch (_: Throwable) {
                dotView = null
                layoutParams = null
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            run.run()
        } else {
            mainHandler.post(run)
        }
    }

    fun refreshLiveSettings(context: Context) {
        showOrUpdate(context)
    }

    fun setTemporarilyHidden(hidden: Boolean) {
        val run = Runnable {
            isTemporarilyHidden = hidden
            val view = dotView ?: return@Runnable
            view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
            if (!hidden) {
                view.invalidate()
                scheduleIdleFade()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else mainHandler.post(run)
    }

    fun remove() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            removeInternal()
        } else {
            mainHandler.post { removeInternal() }
        }
    }

    private fun removeInternal() {
        idleFadeRunnable?.let { mainHandler.removeCallbacks(it) }
        idleFadeRunnable = null
        val view = dotView
        val wm = windowManager
        dotView = null
        layoutParams = null
        if (view != null && wm != null) {
            try {
                view.cancelPendingTimers()
                if (view.isAttachedToWindow) {
                    wm.removeViewImmediate(view)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun triggerWithHide(context: Context, isLongPress: Boolean) {
        val svc = QuickAccessibilityService.instance
        if (svc == null) {
            setTemporarilyHidden(false)
            Toast.makeText(
                context,
                "স্ক্রিন ক্যাপচারের জন্য Accessibility সার্ভিসটি চালু করুন",
                Toast.LENGTH_SHORT
            ).show()
            try {
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            } catch (_: Throwable) {
            }
            return
        }

        val primary = Prefs.getPrimaryAction(context)
        val actionToRun = if (isLongPress && Prefs.isLongPressAltModeEnabled(context)) {
            primary.opposite()
        } else {
            primary
        }

        // Hide dot for 90ms so screenshot never captures the floating dot itself
        setTemporarilyHidden(true)
        mainHandler.postDelayed({
            val activeSvc = QuickAccessibilityService.instance
            if (activeSvc != null) {
                activeSvc.executeAction(actionToRun)
            } else {
                setTemporarilyHidden(false)
            }
        }, 90L)
    }

    private fun scheduleIdleFade() {
        idleFadeRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            val view = dotView ?: return@Runnable
            if (!view.isDragging && !isTemporarilyHidden) {
                view.fadeToIdle()
            }
        }
        idleFadeRunnable = r
        mainHandler.postDelayed(r, 2000L)
    }

    private fun dpToPx(density: Float, dp: Int): Int = (dp * density).roundToInt()

    @SuppressLint("ViewConstructor")
    private class EdgeDotView(
        context: Context,
        initialDotSizeDp: Int,
        initialBoxPx: Int,
        initialOpacity: Float,
        initialSideRight: Boolean,
        private val wm: WindowManager,
        private val lp: WindowManager.LayoutParams,
        private val onTapAction: () -> Unit,
        private val onLongPressAction: () -> Unit,
        private val onUserInteraction: () -> Unit
    ) : View(context) {

        private val density = resources.displayMetrics.density
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val handler = Handler(Looper.getMainLooper())

        private var dotSizeDp: Int = initialDotSizeDp
        private var boxPx: Int = initialBoxPx
        private var targetIdleOpacity: Float = initialOpacity
        private var currentOpacity: Float = initialOpacity
        private var sideRight: Boolean = initialSideRight

        var isDragging: Boolean = false
            private set

        private var downRawX = 0f
        private var downRawY = 0f
        private var startLpX = 0
        private var startLpY = 0
        private var movedBeyondSlop = false
        private var longPressTriggered = false

        private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#99000000")
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#00E5FF")
        }
        private val whiteBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            color = Color.WHITE
        }

        private val longPressRunnable = Runnable {
            if (!movedBeyondSlop) {
                longPressTriggered = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLongPressAction()
            }
        }

        private var edgeAnimator: ValueAnimator? = null
        private var fadeAnimator: ValueAnimator? = null

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(boxPx, boxPx)
        }

        fun updateVisualConfig(
            newDotSizeDp: Int,
            newBoxPx: Int,
            newOpacity: Float,
            newSideRight: Boolean
        ) {
            dotSizeDp = newDotSizeDp
            boxPx = newBoxPx
            targetIdleOpacity = newOpacity
            currentOpacity = newOpacity
            sideRight = newSideRight
            requestLayout()
            invalidate()
        }

        fun cancelPendingTimers() {
            handler.removeCallbacks(longPressRunnable)
            edgeAnimator?.cancel()
            fadeAnimator?.cancel()
        }

        fun fadeToIdle() {
            animateAlphaTo(targetIdleOpacity)
        }

        private fun wakeFromIdle() {
            animateAlphaTo(max(targetIdleOpacity, 0.95f))
        }

        private fun animateAlphaTo(target: Float) {
            fadeAnimator?.cancel()
            fadeAnimator = ValueAnimator.ofFloat(currentOpacity, target).apply {
                duration = 200L
                addUpdateListener { anim ->
                    currentOpacity = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        private fun animateX(fromX: Int, toX: Int, minX: Int, maxX: Int) {
            edgeAnimator?.cancel()
            edgeAnimator = ValueAnimator.ofInt(fromX, toX.coerceIn(minX, maxX)).apply {
                duration = 210L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    lp.x = (anim.animatedValue as Int).coerceIn(minX, maxX)
                    try {
                        if (isAttachedToWindow) wm.updateViewLayout(this@EdgeDotView, lp)
                    } catch (_: Throwable) {
                    }
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val coreRadius = (dotSizeDp * density) / 2f
            val whiteRadius = coreRadius + 0.75f * density
            val darkRingRadius = coreRadius + 2.8f * density

            val alphaScale = currentOpacity.coerceIn(0.18f, 1.0f)

            // 1. Dark outer contrast ring (#99000000)
            outerRingPaint.color = Color.argb((0x99 * alphaScale).roundToInt(), 0, 0, 0)
            canvas.drawCircle(cx, cy, darkRingRadius, outerRingPaint)

            // 2. Bright cyan/teal core (#00E5FF)
            corePaint.color = Color.argb((255 * alphaScale).roundToInt(), 0, 229, 255)
            canvas.drawCircle(cx, cy, coreRadius, corePaint)

            // 3. Crisp white border (1.5dp)
            whiteBorderPaint.color = Color.argb((255 * alphaScale).roundToInt(), 255, 255, 255)
            canvas.drawCircle(cx, cy, whiteRadius, whiteBorderPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val dm = resources.displayMetrics
            val screenW = dm.widthPixels
            val screenH = dm.heightPixels
            val minX = 0
            val maxX = max(0, screenW - boxPx)
            val minY = dpToPx(density, 60)
            val maxY = max(minY, screenH - dpToPx(density, 120))

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startLpX = lp.x
                    startLpY = lp.y
                    movedBeyondSlop = false
                    longPressTriggered = false
                    isDragging = false
                    edgeAnimator?.cancel()
                    wakeFromIdle()
                    handler.removeCallbacks(longPressRunnable)
                    handler.postDelayed(longPressRunnable, 480L)
                    onUserInteraction()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!movedBeyondSlop && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        movedBeyondSlop = true
                        isDragging = true
                        handler.removeCallbacks(longPressRunnable)
                    }
                    if (isDragging) {
                        lp.x = (startLpX + dx).roundToInt().coerceIn(minX, maxX)
                        lp.y = (startLpY + dy).roundToInt().coerceIn(minY, maxY)
                        try {
                            wm.updateViewLayout(this, lp)
                        } catch (_: Throwable) {
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPressRunnable)
                    if (isDragging) {
                        val centerX = lp.x + boxPx / 2f
                        sideRight = centerX >= screenW / 2f
                        val snapX = if (sideRight) maxX else minX
                        animateX(lp.x, snapX, minX, maxX)
                        Prefs.setDotSideRight(context, sideRight)
                        Prefs.setDotYFraction(context, lp.y.toFloat() / screenH.coerceAtLeast(1))
                        isDragging = false
                        onUserInteraction()
                    } else if (!longPressTriggered) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onTapAction()
                    }
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    isDragging = false
                    onUserInteraction()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
