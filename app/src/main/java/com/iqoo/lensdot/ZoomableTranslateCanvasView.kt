package com.iqoo.lensdot

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure native View/Canvas implementing:
 * - Smooth 2-finger Pinch-to-Zoom (1.0f..5.0f)
 * - Double-Tap Zoom (1.0f <-> 2.6f)
 * - Clamped 1-finger Pan
 * - Seamless Google-Lens style per-line perimeter-color erase + snug 4dp FILL-only pills
 * - Brand-safe rendering (skips unchanged brand/app names like bKash, YouTube, Pinterest, Chrome)
 * - Multi-line selection highlight mode & exact visible viewport crop rectangle calculation
 */
class ZoomableTranslateCanvasView(
    context: Context,
    private val onBlockTap: (TextLineBlock) -> Unit,
    private val onEmptySpaceTap: () -> Unit,
    private val onZoomChanged: (Float) -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private var screenshotBitmap: Bitmap? = null
    private var blocks: List<TextLineBlock> = emptyList()
    private var langMode: LangMode = LangMode.BN
    private var multiSelectMode: Boolean = false
    private val selectedBlockIds = LinkedHashSet<String>()

    private var scale = 1.0f
    private var transX = 0f
    private var transY = 0f
    private val minScale = 1.0f
    private val maxScale = 5.0f

    private var baseFitScale = 1.0f
    private var baseOffsetX = 0f
    private var baseOffsetY = 0f

    private val drawMatrix = Matrix()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val multiSelectFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#4422D3EE")
    }
    private val lowResHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#3367E8F9")
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val tempRect = RectF()
    private val pillRadius = 4f * density

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                val targetScale = (scale * factor).coerceIn(minScale, maxScale)
                val applied = targetScale / scale
                scale = targetScale
                transX = detector.focusX - (detector.focusX - transX) * applied
                transY = detector.focusY - (detector.focusY - transY) * applied
                clampTranslation()
                onZoomChanged(scale)
                invalidate()
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (!scaleDetector.isInProgress) {
                    transX -= distanceX
                    transY -= distanceY
                    clampTranslation()
                    invalidate()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val newScale = if (scale > 1.4f) 1.0f else 2.6f
                val applied = newScale / scale
                scale = newScale
                if (newScale <= 1.01f) {
                    transX = 0f
                    transY = 0f
                } else {
                    transX = e.x - (e.x - transX) * applied
                    transY = e.y - (e.y - transY) * applied
                }
                clampTranslation()
                onZoomChanged(scale)
                invalidate()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val hit = hitTestBlock(e.x, e.y)
                if (hit != null) {
                    if (multiSelectMode) {
                        if (!selectedBlockIds.add(hit.id)) {
                            selectedBlockIds.remove(hit.id)
                        }
                        invalidate()
                    } else {
                        onBlockTap(hit)
                    }
                } else {
                    onEmptySpaceTap()
                }
                return true
            }
        }
    )

    fun setScreenshot(bitmap: Bitmap?) {
        screenshotBitmap = bitmap
        scale = 1.0f
        transX = 0f
        transY = 0f
        computeBaseFit()
        onZoomChanged(scale)
        invalidate()
    }

    fun setBlocks(newBlocks: List<TextLineBlock>) {
        blocks = newBlocks
        invalidate()
    }

    fun setLangMode(mode: LangMode) {
        langMode = mode
        invalidate()
    }

    fun setMultiSelectMode(enabled: Boolean) {
        multiSelectMode = enabled
        if (!enabled) selectedBlockIds.clear()
        invalidate()
    }

    fun getSelectedMultiLineText(): String {
        val picked = blocks.filter { it.id in selectedBlockIds }
        if (picked.isEmpty()) return ""
        return picked
            .sortedWith(compareBy({ (it.bounds.top / 20f).roundToInt() }, { it.bounds.left }))
            .joinToString("\n") { it.textFor(langMode) }
    }

    fun getSelectedCount(): Int = selectedBlockIds.size

    fun zoomBy(factor: Float) {
        val newScale = (scale * factor).coerceIn(minScale, maxScale)
        val cx = width / 2f
        val cy = height / 2f
        val applied = newScale / scale
        scale = newScale
        transX = cx - (cx - transX) * applied
        transY = cy - (cy - transY) * applied
        clampTranslation()
        onZoomChanged(scale)
        invalidate()
    }

    fun resetZoom() {
        scale = 1.0f
        transX = 0f
        transY = 0f
        onZoomChanged(scale)
        invalidate()
    }

    fun getCurrentScale(): Float = scale

    /**
     * Maps the currently visible viewport back onto the full-resolution screenshot bitmap.
     */
    fun getVisibleCropRectOnBitmap(): Rect {
        val bmp = screenshotBitmap ?: return Rect(0, 0, 1, 1)
        val effScale = baseFitScale * scale
        val originX = baseOffsetX * scale + transX
        val originY = baseOffsetY * scale + transY

        val left = ((0f - originX) / effScale).roundToInt().coerceIn(0, max(0, bmp.width - 2))
        val top = ((0f - originY) / effScale).roundToInt().coerceIn(0, max(0, bmp.height - 2))
        val right = ((width - originX) / effScale).roundToInt().coerceIn(left + 2, bmp.width)
        val bottom = ((height - originY) / effScale).roundToInt().coerceIn(top + 2, bmp.height)
        return Rect(left, top, right, bottom)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeBaseFit()
        clampTranslation()
    }

    private fun computeBaseFit() {
        val bmp = screenshotBitmap ?: return
        if (width <= 0 || height <= 0) return
        val sx = width.toFloat() / bmp.width.toFloat()
        val sy = height.toFloat() / bmp.height.toFloat()
        baseFitScale = min(sx, sy)
        val drawnW = bmp.width * baseFitScale
        val drawnH = bmp.height * baseFitScale
        baseOffsetX = (width - drawnW) / 2f
        baseOffsetY = (height - drawnH) / 2f
    }

    private fun clampTranslation() {
        val bmp = screenshotBitmap ?: return
        if (width <= 0 || height <= 0) return
        val drawnW = bmp.width * baseFitScale * scale
        val drawnH = bmp.height * baseFitScale * scale

        val minX = width - drawnW - baseOffsetX * scale
        val maxX = -baseOffsetX * scale
        val minY = height - drawnH - baseOffsetY * scale
        val maxY = -baseOffsetY * scale

        transX = if (drawnW <= width) {
            (width - drawnW) / 2f - baseOffsetX * scale
        } else {
            transX.coerceIn(minX, maxX)
        }
        transY = if (drawnH <= height) {
            (height - drawnH) / 2f - baseOffsetY * scale
        } else {
            transY.coerceIn(minY, maxY)
        }
    }

    private fun screenToBitmap(viewX: Float, viewY: Float): Pair<Float, Float> {
        val effScale = (baseFitScale * scale).coerceAtLeast(0.01f)
        val originX = baseOffsetX * scale + transX
        val originY = baseOffsetY * scale + transY
        return (viewX - originX) / effScale to (viewY - originY) / effScale
    }

    private fun hitTestBlock(viewX: Float, viewY: Float): TextLineBlock? {
        val (bx, by) = screenToBitmap(viewX, viewY)
        val touchPad = (6f * density) / (baseFitScale * scale).coerceAtLeast(0.5f)
        return blocks.firstOrNull { block ->
            bx >= block.bounds.left - touchPad &&
                bx <= block.bounds.right + touchPad &&
                by >= block.bounds.top - touchPad &&
                by <= block.bounds.bottom + touchPad
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#080C11"))

        val bmp = screenshotBitmap ?: return
        if (bmp.isRecycled) return

        val effScale = baseFitScale * scale
        val originX = baseOffsetX * scale + transX
        val originY = baseOffsetY * scale + transY

        canvas.save()
        canvas.translate(originX, originY)
        canvas.scale(effScale, effScale)

        // Draw crisp full-res screenshot
        drawMatrix.reset()
        canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)

        // Draw per-line translations / subtle highlights
        val padX = 2.5f
        val padY = 1.5f
        val pillRadiusBmp = pillRadius / effScale.coerceAtLeast(0.6f)

        for (block in blocks) {
            val isMultiPicked = multiSelectMode && block.id in selectedBlockIds

            // In Original mode, keep image completely pristine except subtle multi-select / super-scan highlight
            if (langMode == LangMode.ORIGINAL) {
                if (isMultiPicked) {
                    tempRect.set(
                        block.bounds.left - padX,
                        block.bounds.top - padY,
                        block.bounds.right + padX,
                        block.bounds.bottom + padY
                    )
                    canvas.drawRoundRect(tempRect, pillRadiusBmp, pillRadiusBmp, multiSelectFillPaint)
                } else if (block.sourceTag == "super_2x") {
                    tempRect.set(
                        block.bounds.left - padX,
                        block.bounds.top - padY,
                        block.bounds.right + padX,
                        block.bounds.bottom + padY
                    )
                    canvas.drawRoundRect(tempRect, pillRadiusBmp, pillRadiusBmp, lowResHintPaint)
                }
                continue
            }

            // Leave unchanged brand/app names (bKash, YouTube, Pinterest, Chrome) untouched!
            val translated = block.textFor(langMode)
            val unchanged = block.isBrandOrUnchanged || translated.equals(block.originalText.trim(), ignoreCase = true)
            if (unchanged) {
                if (isMultiPicked) {
                    tempRect.set(
                        block.bounds.left - padX,
                        block.bounds.top - padY,
                        block.bounds.right + padX,
                        block.bounds.bottom + padY
                    )
                    canvas.drawRoundRect(tempRect, pillRadiusBmp, pillRadiusBmp, multiSelectFillPaint)
                }
                continue
            }

            // Step 1: Erase ONLY individual original line rects with perimeter-sampled bg color (NO borders!)
            pillPaint.color = block.bgColor
            for (lr in block.lineRects) {
                tempRect.set(lr.left - padX, lr.top - padY, lr.right + padX, lr.bottom + padY)
                canvas.drawRoundRect(tempRect, pillRadiusBmp, pillRadiusBmp, pillPaint)
            }

            // Step 2: Render crisp vector StaticLayout text fitting inside snug bounds
            val boxW = max(block.bounds.width(), 24f).roundToInt()
            val boxH = max(block.bounds.height(), 14f)
            val fitTextSize = computeFittingTextSize(translated, boxW.toFloat(), boxH, block.avgTextSizePx)
            textPaint.color = block.inkColor
            textPaint.textSize = fitTextSize

            val staticLayout = StaticLayout.Builder
                .obtain(translated, 0, translated.length, textPaint, boxW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(0f, 1.02f)
                .build()

            // Draw snug per-rendered-line rounded pills (4dp visual radius, FILL only) behind actual line widths
            for (lineIdx in 0 until staticLayout.lineCount) {
                val lLeft = block.bounds.left + staticLayout.getLineLeft(lineIdx) - padX
                val lRight = block.bounds.left + staticLayout.getLineRight(lineIdx) + padX
                val lTop = block.bounds.top + staticLayout.getLineTop(lineIdx) - padY
                val lBottom = block.bounds.top + staticLayout.getLineBottom(lineIdx) + padY
                tempRect.set(lLeft, lTop, lRight, lBottom)
                canvas.drawRoundRect(tempRect, pillRadiusBmp, pillRadiusBmp, pillPaint)
            }

            val vOffset = ((boxH - staticLayout.height) / 2f).coerceAtLeast(0f)
            canvas.save()
            canvas.translate(block.bounds.left, block.bounds.top + vOffset)
            staticLayout.draw(canvas)
            canvas.restore()

            if (isMultiPicked) {
                tempRect.set(
                    block.bounds.left - padX,
                    block.bounds.top - padY,
                    block.bounds.right + padX,
                    block.bounds.bottom + padY
                )
                canvas.drawRoundRect(tempRect, pillRadiusBmp, pillRadiusBmp, multiSelectFillPaint)
            }
        }

        canvas.restore()
    }

    private fun computeFittingTextSize(text: String, maxW: Float, maxH: Float, baseSize: Float): Float {
        var size = baseSize.coerceIn(10f, maxH * 0.92f)
        val minSize = 9f
        var iter = 0
        while (iter < 10 && size > minSize) {
            textPaint.textSize = size
            val layout = StaticLayout.Builder
                .obtain(text, 0, text.length, textPaint, maxW.roundToInt().coerceAtLeast(16))
                .setIncludePad(false)
                .build()
            if (layout.height <= maxH * 1.18f || layout.lineCount == 1) {
                break
            }
            size *= 0.88f
            iter++
        }
        return size.coerceAtLeast(minSize)
    }
}
