package com.iqoo.lensdot

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Strict process-wide singleton managing ONE EdgeDotView on the main thread.
 * Never instantiates a second floating button anywhere.
 */
object FloatingDotManager {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dotView: EdgeDotView? = null
    private var windowManager: WindowManager? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentOnAction: ((ActionMode) -> Unit)? = null
    private var isTemporarilyHidden = false
    private var idleFadeRunnable: Runnable? = null

    fun showOrUpdate(
        context: Context,
        useAccessibilityOverlay: Boolean,
        onAction: (ActionMode) -> Unit
    ) {
        val run = Runnable {
            val appCtx = context.applicationContext
            currentOnAction = onAction

            if (!Prefs.isDotEnabled(appCtx)) {
                removeInternal()
                return@Runnable
            }

            val wm = windowManager ?: (appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                .also { windowManager = it }

            val density = appCtx.resources.displayMetrics.density
            val screenW = appCtx.resources.displayMetrics.widthPixels
            val screenH = appCtx.resources.displayMetrics.heightPixels

            val dotSizeDp = Prefs.getDotSizeDp(appCtx)
            val touchSizeDp = max(dotSizeDp + 12, 26)
            val touchSizePx = (touchSizeDp * density).roundToInt()
            val dotOpacity = Prefs.getDotOpacity(appCtx)
            val sideRight = Prefs.isDotSideRight(appCtx)
            val yFraction = Prefs.getDotYFraction(appCtx)
            val tuckedOffsetPx = (3f * density).roundToInt()

            val targetX = if (sideRight) {
                screenW - touchSizePx + tuckedOffsetPx
            } else {
                -tuckedOffsetPx
            }
            val targetY = (screenH * yFraction).roundToInt().coerceIn(
                (48f * density).roundToInt(),
                screenH - touchSizePx - (48f * density).roundToInt()
            )

            val existing = dotView
            val existingLp = layoutParams
            if (existing != null && existing.isAttachedToWindow && existingLp != null) {
                existing.updateVisualConfig(dotSizeDp, dotOpacity, sideRight)
                existingLp.width = touchSizePx
                existingLp.height = touchSizePx
                if (!existing.isDragging) {
                    existingLp.x = if (existing.isTucked) targetX else {
                        if (sideRight) screenW - touchSizePx else 0
                    }
                    existingLp.y = targetY
                }
                try {
                    wm.updateViewLayout(existing, existingLp)
                } catch (_: Throwable) {
                    // Window may be transitioning
                }
                existing.invalidate()
                return@Runnable
            }

            // First-time attach (never add a second view)
            removeInternal()

            val windowType = if (useAccessibilityOverlay) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }

            val lp = WindowManager.LayoutParams(
                touchSizePx,
                touchSizePx,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = targetX
                y = targetY
            }

            val view = EdgeDotView(
                context = appCtx,
                initialDotSizeDp = dotSizeDp,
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
        val run = Runnable {
            val view = dotView ?: return@Runnable
            val lp = layoutParams ?: return@Runnable
            val wm = windowManager ?: return@Runnable
            val appCtx = context.applicationContext
            if (!Prefs.isDotEnabled(appCtx)) {
                removeInternal()
                return@Runnable
            }
            val density = appCtx.resources.displayMetrics.density
            val screenW = appCtx.resources.displayMetrics.widthPixels
            val dotSizeDp = Prefs.getDotSizeDp(appCtx)
            val touchSizeDp = max(dotSizeDp + 12, 26)
            val touchSizePx = (touchSizeDp * density).roundToInt()
            val dotOpacity = Prefs.getDotOpacity(appCtx)
            val sideRight = Prefs.isDotSideRight(appCtx)
            val tuckedOffsetPx = if (view.isTucked) (3f * density).roundToInt() else 0

            view.updateVisualConfig(dotSizeDp, dotOpacity, sideRight)
            lp.width = touchSizePx
            lp.height = touchSizePx
            lp.x = if (sideRight) screenW - touchSizePx + tuckedOffsetPx else -tuckedOffsetPx
            try {
                wm.updateViewLayout(view, lp)
            } catch (_: Throwable) {
            }
            view.invalidate()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else mainHandler.post(run)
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
        val primary = Prefs.getPrimaryAction(context)
        val actionToRun = if (isLongPress && Prefs.isLongPressAltModeEnabled(context)) {
            primary.opposite()
        } else {
            primary
        }

        // Hide dot for 90ms so screenshot never captures the floating dot itself
        setTemporarilyHidden(true)
        mainHandler.postDelayed({
            currentOnAction?.invoke(actionToRun)
        }, 90L)
    }

    private fun scheduleIdleFade() {
        idleFadeRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            val view = dotView ?: return@Runnable
            val lp = layoutParams ?: return@Runnable
            val wm = windowManager ?: return@Runnable
            if (!view.isDragging && !isTemporarilyHidden) {
                view.tuckAndFadeToIdle(wm, lp)
            }
        }
        idleFadeRunnable = r
        mainHandler.postDelayed(r, 2000L)
    }

    @SuppressLint("ViewConstructor")
    private class EdgeDotView(
        context: Context,
        initialDotSizeDp: Int,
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
        private var targetIdleOpacity: Float = initialOpacity
        private var currentOpacity: Float = initialOpacity
        private var sideRight: Boolean = initialSideRight

        var isDragging: Boolean = false
            private set
        var isTucked: Boolean = true
            private set

        private var downRawX = 0f
        private var downRawY = 0f
        private var startLpX = 0
        private var startLpY = 0
        private var movedBeyondSlop = false
        private var longPressTriggered = false

        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#22D3EE")
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#38BDF8")
        }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f * density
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

        fun updateVisualConfig(newDotSizeDp: Int, newOpacity: Float, newSideRight: Boolean) {
            dotSizeDp = newDotSizeDp
            targetIdleOpacity = newOpacity
            currentOpacity = newOpacity
            sideRight = newSideRight
            invalidate()
        }

        fun cancelPendingTimers() {
            handler.removeCallbacks(longPressRunnable)
            edgeAnimator?.cancel()
            fadeAnimator?.cancel()
        }

        fun tuckAndFadeToIdle(wmRef: WindowManager, lpRef: WindowManager.LayoutParams) {
            isTucked = true
            val screenW = resources.displayMetrics.widthPixels
            val tuckPx = (3f * density).roundToInt()
            val endX = if (sideRight) screenW - lpRef.width + tuckPx else -tuckPx
            animateX(wmRef, lpRef, lpRef.x, endX)
            animateAlphaTo(targetIdleOpacity)
        }

        private fun wakeFromIdle() {
            isTucked = false
            val screenW = resources.displayMetrics.widthPixels
            val endX = if (sideRight) screenW - lp.width else 0
            animateX(wm, lp, lp.x, endX)
            animateAlphaTo(0.95f)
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

        private fun animateX(wmRef: WindowManager, lpRef: WindowManager.LayoutParams, fromX: Int, toX: Int) {
            edgeAnimator?.cancel()
            edgeAnimator = ValueAnimator.ofInt(fromX, toX).apply {
                duration = 210L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    lpRef.x = anim.animatedValue as Int
                    try {
                        if (isAttachedToWindow) wmRef.updateViewLayout(this@EdgeDotView, lpRef)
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
            val radius = (dotSizeDp * density) / 2f

            // Subtle dark outer halo for contrast on bright/white screens
            val alphaInt = (currentOpacity.coerceIn(0.18f, 1.0f) * 255).roundToInt()
            haloPaint.color = Color.argb((alphaInt * 0.42f).roundToInt(), 9, 13, 18)
            canvas.drawCircle(cx, cy, radius + 2.2f * density, haloPaint)

            // Main luminous cyan optical dot
            corePaint.color = Color.argb(alphaInt, 34, 211, 238)
            canvas.drawCircle(cx, cy, radius, corePaint)

            // Crisp micro rim for legibility against cyan/dark backgrounds
            rimPaint.color = Color.argb((alphaInt * 0.85f).roundToInt(), 224, 247, 255)
            canvas.drawCircle(cx, cy, (radius - 0.8f * density).coerceAtLeast(1.5f), rimPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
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
                        val screenW = resources.displayMetrics.widthPixels
                        val screenH = resources.displayMetrics.heightPixels
                        val minY = (32f * density).roundToInt()
                        val maxY = screenH - lp.height - (32f * density).roundToInt()
                        lp.x = (startLpX + dx).roundToInt().coerceIn(-lp.width / 3, screenW - lp.width * 2 / 3)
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
                    val screenW = resources.displayMetrics.widthPixels
                    val screenH = resources.displayMetrics.heightPixels
                    if (isDragging) {
                        val centerX = lp.x + lp.width / 2f
                        sideRight = centerX >= screenW / 2f
                        val snapX = if (sideRight) screenW - lp.width else 0
                        animateX(wm, lp, lp.x, snapX)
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
