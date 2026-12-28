package com.iqoo.lensdot

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.BreakIterator
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure native Android bottom-sheet view for Infinix-style partial word/number selection:
 * - Tabs: [ বাংলা ] | [ English ] | [ মূল লেখা ]
 * - Font size [A−] / [A+]
 * - Custom StaticLayout + BreakIterator grapheme-safe draggable Teardrop Handles (no keyboard auto-popup)
 * - 1-tap clickable Word / Number Chips
 * - [✏️ ঠিক করুন] inline EditText toggle (temporarily frees FLAG_NOT_FOCUSABLE on host WindowManager)
 */
@SuppressLint("ViewConstructor")
class PartialTextSelectorView(
    context: Context,
    private val block: TextLineBlock,
    initialMode: LangMode,
    private val onEditorFocusChanged: (Boolean) -> Unit,
    private val onDismiss: () -> Unit
) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private var activeMode: LangMode = initialMode
    private var fontSizeSp: Float = 17f
    private var isEditing = false

    private val tabButtons = mutableMapOf<LangMode, TextView>()
    private val chipContainer: LinearLayout
    private val selectableView: TeardropSelectableTextView
    private val inlineEditText: EditText
    private val editToggleBtn: TextView
    private val selectionScrollView: ScrollView

    init {
        orientation = VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(16))
        background = roundedRect(Color.parseColor("#F50F1620"), dp(22).toFloat(), Color.parseColor("#2A3B4F"), dp(1))

        // Top drag handle bar
        val handleBar = View(context).apply {
            background = roundedRect(Color.parseColor("#475569"), dp(3).toFloat())
        }
        addView(
            handleBar,
            LayoutParams(dp(40), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        )

        // Header row: Tabs + Font Size controls
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tabsPill = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = roundedRect(Color.parseColor("#182230"), dp(14).toFloat(), Color.parseColor("#2B3C52"), dp(1))
        }

        val tabDefs = listOf(
            LangMode.BN to "বাংলা",
            LangMode.EN to "English",
            LangMode.ORIGINAL to "মূল লেখা"
        )
        tabDefs.forEach { (mode, label) ->
            val btn = TextView(context).apply {
                text = label
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(7), dp(10), dp(7))
                gravity = Gravity.CENTER
                minHeight = dp(36)
                setOnClickListener {
                    if (isEditing) exitEditMode()
                    activeMode = mode
                    refreshContent()
                }
            }
            tabButtons[mode] = btn
            tabsPill.addView(btn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        headerRow.addView(tabsPill, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val fontMinus = makeSmallPillButton("A−") {
            fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(13f)
            selectableView.setTextSizeSp(fontSizeSp)
        }
        val fontPlus = makeSmallPillButton("A+") {
            fontSizeSp = (fontSizeSp + 2f).coerceAtMost(28f)
            selectableView.setTextSizeSp(fontSizeSp)
        }
        headerRow.addView(fontMinus, LayoutParams(dp(42), dp(40)).apply { leftMargin = dp(6) })
        headerRow.addView(fontPlus, LayoutParams(dp(42), dp(40)).apply { leftMargin = dp(4) })
        addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        // Low-res recovery badge if applicable
        if (block.isLowResRecovered) {
            val badge = TextView(context).apply {
                text = "ঘোলা/কম-রেজোলিউশন টেক্সট রিকভার করা হয়েছে"
                textSize = 11f
                setTextColor(Color.parseColor("#67E8F9"))
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = roundedRect(Color.parseColor("#163242"), dp(8).toFloat())
            }
            addView(badge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }

        // Selectable teardrop text container
        selectableView = TeardropSelectableTextView(context).apply {
            setTextSizeSp(fontSizeSp)
        }
        selectionScrollView = ScrollView(context).apply {
            background = roundedRect(Color.parseColor("#121B27"), dp(14).toFloat(), Color.parseColor("#253447"), dp(1))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(
                selectableView,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        }
        addView(
            selectionScrollView,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(142)).apply {
                bottomMargin = dp(10)
            }
        )

        // Inline EditText (hidden until user taps [✏️ ঠিক করুন])
        inlineEditText = EditText(context).apply {
            visibility = GONE
            setTextColor(Color.parseColor("#F1F5F9"))
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 16f
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedRect(Color.parseColor("#121B27"), dp(14).toFloat(), Color.parseColor("#22D3EE"), dp(1.5f).roundToInt())
        }
        addView(
            inlineEditText,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )

        // Tip + Inline Edit toggle row
        val hintRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val hintLabel = TextView(context).apply {
            text = "হ্যান্ডেল টেনে অথবা নিচের চিপে ট্যাপ করে অংশ বাছুন"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        hintRow.addView(hintLabel, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        editToggleBtn = TextView(context).apply {
            text = "✏️ ঠিক করুন"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#22D3EE"))
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = roundedRect(Color.parseColor("#163242"), dp(10).toFloat(), Color.parseColor("#22D3EE"), dp(1))
            setOnClickListener {
                if (isEditing) {
                    exitEditMode(applyChanges = true)
                } else {
                    enterEditMode()
                }
            }
        }
        hintRow.addView(editToggleBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(hintRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        // 1-Tap Word / Number Chips
        chipContainer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipContainer)
        }
        addView(chipScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        // Bottom Action Buttons row
        val actionsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val copySelBtn = makeActionButton(
            label = "✂️ সিলেক্ট কপি",
            bg = Color.parseColor("#0891B2"),
            fg = Color.WHITE
        ) {
            val txt = if (isEditing) {
                inlineEditText.text?.toString()?.trim().orEmpty()
            } else {
                selectableView.getSelectedText().trim()
            }
            copyToClipboard(if (txt.isNotEmpty()) txt else currentDisplayText())
        }

        val copyLineBtn = makeActionButton(
            label = "পুরো লাইন কপি",
            bg = Color.parseColor("#1E293B"),
            fg = Color.parseColor("#E2E8F0")
        ) {
            val txt = if (isEditing) {
                inlineEditText.text?.toString()?.trim().orEmpty()
            } else {
                currentDisplayText()
            }
            copyToClipboard(txt)
        }

        val closeBtn = makeActionButton(
            label = "✕ বন্ধ",
            bg = Color.parseColor("#331E27"),
            fg = Color.parseColor("#FCA5A5")
        ) {
            if (isEditing) exitEditMode(applyChanges = false)
            onDismiss()
        }

        actionsRow.addView(copySelBtn, LayoutParams(0, dp(46), 1.25f).apply { rightMargin = dp(6) })
        actionsRow.addView(copyLineBtn, LayoutParams(0, dp(46), 1.1f).apply { rightMargin = dp(6) })
        actionsRow.addView(closeBtn, LayoutParams(0, dp(46), 0.78f))
        addView(actionsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        refreshContent()
    }

    private fun currentDisplayText(): String = block.textFor(activeMode)

    private fun refreshContent() {
        tabButtons.forEach { (mode, btn) ->
            val selected = mode == activeMode
            btn.setTextColor(if (selected) Color.parseColor("#091017") else Color.parseColor("#CBD5E1"))
            btn.background = if (selected) {
                roundedRect(Color.parseColor("#22D3EE"), dp(10).toFloat())
            } else {
                null
            }
        }

        val text = currentDisplayText()
        selectableView.setContentText(text)
        rebuildWordChips(text)
    }

    private fun rebuildWordChips(text: String) {
        chipContainer.removeAllViews()
        val tokens = text.split(Regex("""\s+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(24)

        tokens.forEach { token ->
            val isNumericLike = token.count { it.isDigit() } >= 4
            val chip = TextView(context).apply {
                this.text = token
                textSize = 12.5f
                setTextColor(
                    if (isNumericLike) Color.parseColor("#67E8F9") else Color.parseColor("#E2E8F0")
                )
                setPadding(dp(11), dp(7), dp(11), dp(7))
                background = roundedRect(
                    if (isNumericLike) Color.parseColor("#13313F") else Color.parseColor("#1B2635"),
                    dp(10).toFloat(),
                    if (isNumericLike) Color.parseColor("#22D3EE") else Color.parseColor("#334155"),
                    dp(1)
                )
                setOnClickListener {
                    if (isEditing) {
                        inlineEditText.setText(token)
                        inlineEditText.setSelection(token.length)
                    } else {
                        selectableView.selectToken(token)
                    }
                    copyToClipboard(token, customToast = "কপি হয়েছে: $token")
                }
            }
            chipContainer.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(6)
            })
        }
    }

    private fun enterEditMode() {
        isEditing = true
        val prefill = selectableView.getSelectedText().ifBlank { currentDisplayText() }
        selectionScrollView.visibility = GONE
        inlineEditText.visibility = VISIBLE
        inlineEditText.setText(prefill)
        inlineEditText.setSelection(prefill.length)
        editToggleBtn.text = "✓ সম্পন্ন"
        editToggleBtn.setTextColor(Color.parseColor("#091017"))
        editToggleBtn.background = roundedRect(Color.parseColor("#22D3EE"), dp(10).toFloat())

        // Tell host overlay window to temporarily clear FLAG_NOT_FOCUSABLE
        onEditorFocusChanged(true)
        inlineEditText.postDelayed({
            inlineEditText.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(inlineEditText, InputMethodManager.SHOW_IMPLICIT)
        }, 120L)
    }

    private fun exitEditMode(applyChanges: Boolean = true) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(inlineEditText.windowToken, 0)
        if (applyChanges) {
            val edited = inlineEditText.text?.toString()?.trim().orEmpty()
            if (edited.isNotEmpty()) {
                selectableView.setContentText(edited)
                rebuildWordChips(edited)
            }
        }
        isEditing = false
        inlineEditText.visibility = GONE
        selectionScrollView.visibility = VISIBLE
        editToggleBtn.text = "✏️ ঠিক করুন"
        editToggleBtn.setTextColor(Color.parseColor("#22D3EE"))
        editToggleBtn.background = roundedRect(Color.parseColor("#163242"), dp(10).toFloat(), Color.parseColor("#22D3EE"), dp(1))
        onEditorFocusChanged(false)
    }

    private fun copyToClipboard(text: String, customToast: String? = null) {
        if (text.isBlank()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Quick Lens Dot", text))
        val preview = if (text.length > 36) "${text.take(36)}…" else text
        Toast.makeText(context, customToast ?: "কপি হয়েছে: $preview", Toast.LENGTH_SHORT).show()
    }

    private fun makeSmallPillButton(label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            background = roundedRect(Color.parseColor("#1E293B"), dp(10).toFloat(), Color.parseColor("#334155"), dp(1))
            setOnClickListener { onClick() }
        }
    }

    private fun makeActionButton(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
            gravity = Gravity.CENTER
            background = roundedRect(bg, dp(12).toFloat())
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()
    private fun dp(value: Float): Float = value * density

    private fun roundedRect(fill: Int, radiusPx: Float, strokeColor: Int = 0, strokeWidth: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fill)
            if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
        }
    }

    /**
     * Custom StaticLayout view with grapheme-safe BreakIterator Teardrop Selection Handles.
     * Supports smooth dragging on Bangla যুক্তাক্ষর/matras without ever opening the keyboard.
     */
    private class TeardropSelectableTextView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 17f, resources.displayMetrics)
        }
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5522D3EE")
            style = Paint.Style.FILL
        }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#22D3EE")
            style = Paint.Style.FILL
        }
        private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B1117")
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }

        private var fullText: String = ""
        private var graphemeBoundaries: IntArray = intArrayOf(0)
        private var selStart = 0
        private var selEnd = 0
        private var layout: StaticLayout? = null
        private var draggingHandle: Int = 0 // 0=none, 1=start, 2=end

        private val padH = 12f * density
        private val padTop = 8f * density
        private val handleRadius = 10f * density
        private val bottomHandleReserve = 28f * density
        private val selectionPath = Path()
        private val dropPath = Path()

        fun setTextSizeSp(sp: Float) {
            textPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
            rebuildLayout(width)
            requestLayout()
            invalidate()
        }

        fun setContentText(text: String) {
            fullText = text
            graphemeBoundaries = computeGraphemeBoundaries(text)
            selStart = 0
            selEnd = text.length
            rebuildLayout(width)
            requestLayout()
            invalidate()
        }

        fun selectToken(token: String) {
            val idx = fullText.indexOf(token)
            if (idx >= 0) {
                selStart = snapToGrapheme(idx)
                selEnd = snapToGrapheme(idx + token.length)
                invalidate()
            }
        }

        fun getSelectedText(): String {
            val s = min(selStart, selEnd).coerceIn(0, fullText.length)
            val e = max(selStart, selEnd).coerceIn(0, fullText.length)
            return if (e > s) fullText.substring(s, e) else fullText
        }

        private fun computeGraphemeBoundaries(text: String): IntArray {
            val iterator = BreakIterator.getCharacterInstance()
            iterator.setText(text)
            val list = ArrayList<Int>(text.length + 2)
            var boundary = iterator.first()
            while (boundary != BreakIterator.DONE) {
                list.add(boundary)
                boundary = iterator.next()
            }
            if (list.isEmpty()) list.add(0)
            return list.toIntArray()
        }

        private fun snapToGrapheme(offset: Int): Int {
            val clamped = offset.coerceIn(0, fullText.length)
            var best = graphemeBoundaries[0]
            var bestDist = kotlin.math.abs(clamped - best)
            for (b in graphemeBoundaries) {
                val d = kotlin.math.abs(clamped - b)
                if (d < bestDist) {
                    bestDist = d
                    best = b
                }
            }
            return best
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast((180 * density).roundToInt())
            rebuildLayout(w)
            val contentH = layout?.height ?: (40 * density).roundToInt()
            val desiredH = (padTop + contentH + bottomHandleReserve).roundToInt().coerceAtLeast((88 * density).roundToInt())
            setMeasuredDimension(w, desiredH)
        }

        private fun rebuildLayout(viewWidth: Int) {
            val availW = (viewWidth - padH * 2).roundToInt().coerceAtLeast((120 * density).roundToInt())
            layout = StaticLayout.Builder
                .obtain(fullText, 0, fullText.length, textPaint, availW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(4f * density, 1.18f)
                .setIncludePad(true)
                .build()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val lay = layout ?: return

            canvas.save()
            canvas.translate(padH, padTop)

            val s = min(selStart, selEnd).coerceIn(0, fullText.length)
            val e = max(selStart, selEnd).coerceIn(0, fullText.length)
            if (e > s) {
                selectionPath.reset()
                lay.getSelectionPath(s, e, selectionPath)
                canvas.drawPath(selectionPath, highlightPaint)
            }

            lay.draw(canvas)

            // Draw teardrop handles at start and end boundaries
            if (fullText.isNotEmpty()) {
                val (sx, sy) = getOffsetBottomPoint(lay, s)
                val (ex, ey) = getOffsetBottomPoint(lay, e)
                drawTeardropHandle(canvas, sx, sy, isLeft = true)
                drawTeardropHandle(canvas, ex, ey, isLeft = false)
            }
            canvas.restore()
        }

        private fun getOffsetBottomPoint(lay: StaticLayout, offset: Int): Pair<Float, Float> {
            val safe = offset.coerceIn(0, fullText.length)
            val line = lay.getLineForOffset(safe)
            val x = lay.getPrimaryHorizontal(safe)
            val y = lay.getLineBottom(line).toFloat()
            return x to y
        }

        private fun drawTeardropHandle(canvas: Canvas, x: Float, y: Float, isLeft: Boolean) {
            val r = handleRadius
            val cx = if (isLeft) x - r * 0.7f else x + r * 0.7f
            val cy = y + r * 1.15f

            dropPath.reset()
            dropPath.moveTo(x, y)
            if (isLeft) {
                dropPath.lineTo(cx, cy - r)
                dropPath.addCircle(cx, cy, r, Path.Direction.CW)
            } else {
                dropPath.lineTo(cx, cy - r)
                dropPath.addCircle(cx, cy, r, Path.Direction.CW)
            }
            canvas.drawCircle(cx, cy, r, handlePaint)
            canvas.drawCircle(cx, cy, r, handleStroke)
            canvas.drawCircle(x, y + 1f, 2.5f * density, handlePaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val lay = layout ?: return false
            val x = event.x - padH
            val y = event.y - padTop

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val s = min(selStart, selEnd).coerceIn(0, fullText.length)
                    val e = max(selStart, selEnd).coerceIn(0, fullText.length)
                    val (sx, sy) = getOffsetBottomPoint(lay, s)
                    val (ex, ey) = getOffsetBottomPoint(lay, e)
                    val hitRadius = 26f * density
                    val distStart = hypot(x - (sx - handleRadius * 0.7f), y - (sy + handleRadius * 1.15f))
                    val distEnd = hypot(x - (ex + handleRadius * 0.7f), y - (ey + handleRadius * 1.15f))

                    draggingHandle = when {
                        distStart <= hitRadius && distStart <= distEnd -> 1
                        distEnd <= hitRadius -> 2
                        else -> 0
                    }
                    if (draggingHandle != 0) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    // Allow tapping directly on text to jump nearest handle
                    val line = lay.getLineForVertical(y.toInt().coerceIn(0, lay.height))
                    val offset = snapToGrapheme(lay.getOffsetForHorizontal(line, x))
                    if (kotlin.math.abs(offset - s) <= kotlin.math.abs(offset - e)) {
                        selStart = offset
                    } else {
                        selEnd = offset
                    }
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (draggingHandle == 0) return false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val line = lay.getLineForVertical((y - handleRadius * 1.8f).toInt().coerceIn(0, lay.height))
                    val offset = snapToGrapheme(lay.getOffsetForHorizontal(line, x))
                    if (draggingHandle == 1) {
                        selStart = offset
                    } else {
                        selEnd = offset
                    }
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (draggingHandle != 0) {
                        val a = min(selStart, selEnd)
                        val b = max(selStart, selEnd)
                        selStart = a
                        selEnd = b
                        draggingHandle = 0
                        parent?.requestDisallowInterceptTouchEvent(false)
                        invalidate()
                        return true
                    }
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
