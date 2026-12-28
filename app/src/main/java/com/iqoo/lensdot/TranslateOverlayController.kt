package com.iqoo.lensdot

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Pure native Android WindowManager overlay controller for Mode B (In-Place Translate, 5x Zoom,
 * 2x Blurry Super-Scan, Google Lens viewport crop handoff, and Partial Copy Sheet).
 */
@SuppressLint("StaticFieldLeak")
class TranslateOverlayController(
    private val context: Context,
    private val useAccessibilityOverlay: Boolean,
    private val onClosed: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var rootContainer: FrameLayout? = null
    private var overlayLp: WindowManager.LayoutParams? = null

    private var screenshotBitmap: Bitmap? = null
    private var superScanCropBitmap: Bitmap? = null
    private var blocks: List<TextLineBlock> = emptyList()
    private var activeLang: LangMode = Prefs.getDefaultTargetLang(context)
    private var controlsVisible = true
    private var multiSelectMode = false

    private var canvasView: ZoomableTranslateCanvasView? = null
    private var topPillContainer: LinearLayout? = null
    private var bottomPillContainer: LinearLayout? = null
    private var statusPillView: LinearLayout? = null
    private var statusTextView: TextView? = null
    private var zoomLabelView: TextView? = null
    private var multiSelectBtn: TextView? = null
    private var copyAllBtn: TextView? = null
    private var langButtons = mutableMapOf<LangMode, TextView>()
    private var partialSheetContainer: FrameLayout? = null
    private var superScanPopup: LinearLayout? = null

    fun showAndScan(
        bitmap: Bitmap,
        supplements: List<SupplementalTextNode>,
        statusBarCutoffY: Float
    ) {
        val appCtx = context.applicationContext
        windowManager = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        screenshotBitmap = bitmap
        activeLang = Prefs.getDefaultTargetLang(appCtx)

        buildOverlayUi(appCtx)
        canvasView?.setScreenshot(bitmap)
        canvasView?.setLangMode(activeLang)
        showStatus("স্ক্রিন পড়া হচ্ছে…", showSpinner = true)

        scope.launch {
            try {
                val scanned = LowResTextEnhancer.scanFullScreenDualPass(
                    screenshot = bitmap,
                    statusBarCutoffY = statusBarCutoffY,
                    supplements = supplements,
                    density = density
                )
                blocks = scanned
                canvasView?.setBlocks(blocks)

                if (scanned.isEmpty()) {
                    showStatus("কোনো লেখা পাওয়া যায়নি • জুম করে 🔍 ঘোলা স্ক্যান চেষ্টা করুন", showSpinner = false)
                } else {
                    showStatus("${scanned.size}টি লাইন অনুবাদ হচ্ছে…", showSpinner = true)
                    val translated = TranslationClient.translateBlocks(blocks, activeLang)
                    blocks = translated
                    canvasView?.setBlocks(blocks)
                    hideStatus()
                }
            } catch (_: Throwable) {
                showStatus("স্ক্যান সম্পন্ন করতে সমস্যা হয়েছে", showSpinner = false)
            }
        }
    }

    private fun buildOverlayUi(ctx: Context) {
        val root = FrameLayout(ctx).apply {
            setBackgroundColor(Color.parseColor("#080C11"))
        }

        val cView = ZoomableTranslateCanvasView(
            context = ctx,
            onBlockTap = { block -> openPartialSelector(block) },
            onEmptySpaceTap = { toggleControlPills() },
            onZoomChanged = { z ->
                val pct = (z * 100f).roundToInt()
                zoomLabelView?.text = toBanglaDigits("$pct%")
            }
        )
        canvasView = cView
        root.addView(cView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Top Floating Compact Pill: [ বাংলা ] | [ English ] | [ মূল ] + [Lens]
        val topPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = pillBg("#E6101824", "#33475E")
        }
        langButtons.clear()
        listOf(LangMode.BN, LangMode.EN, LangMode.ORIGINAL).forEach { mode ->
            val btn = TextView(ctx).apply {
                text = mode.labelBn
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12), dp(8), dp(12), dp(8))
                gravity = Gravity.CENTER
                minHeight = dp(36)
                setOnClickListener { switchLanguage(mode) }
            }
            langButtons[mode] = btn
            topPill.addView(btn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        val dividerTop = View(ctx).apply { setBackgroundColor(Color.parseColor("#334155")) }
        topPill.addView(dividerTop, LinearLayout.LayoutParams(dp(1), dp(22)).apply {
            leftMargin = dp(4)
            rightMargin = dp(4)
        })

        val lensBtn = TextView(ctx).apply {
            text = "Lens"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#67E8F9"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedRect("#163242", dp(14).toFloat())
            setOnClickListener { sendCurrentViewToGoogleLens() }
        }
        topPill.addView(lensBtn)

        topPillContainer = topPill
        root.addView(topPill, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = getStatusBarOffsetPx(ctx) + dp(10)
        })
        updateLangPillStyle()

        // Status loading pill
        val statusPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = pillBg("#E6101824", "#22D3EE")
            visibility = View.GONE
        }
        val spinner = ProgressBar(ctx).apply {
            isIndeterminate = true
        }
        statusPill.addView(spinner, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })
        val stText = TextView(ctx).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        statusTextView = stText
        statusPill.addView(stText)
        statusPillView = statusPill
        root.addView(statusPill, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = getStatusBarOffsetPx(ctx) + dp(62)
        })

        // Bottom Floating Compact Pill: [ − ] [ ১০০% ] [ + ] | [🔍 ঘোলা স্ক্যান] | [✂️ বহু-লাইন] | [সব কপি] | [✕]
        val bottomPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = pillBg("#E6101824", "#33475E")
        }

        val zoomMinus = makeBottomBtn("−", "#E2E8F0") { canvasView?.zoomBy(0.75f) }
        val zoomLbl = TextView(ctx).apply {
            text = "১০০%"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#67E8F9"))
            gravity = Gravity.CENTER
            minWidth = dp(40)
            setOnClickListener { canvasView?.resetZoom() }
        }
        zoomLabelView = zoomLbl
        val zoomPlus = makeBottomBtn("+", "#E2E8F0") { canvasView?.zoomBy(1.35f) }

        val superScanBtn = makeBottomBtn("🔍 ঘোলা স্ক্যান", "#67E8F9", "#153242") {
            runZoomedSuperScan()
        }

        val multiBtn = makeBottomBtn("✂️ বহু-লাইন", "#E2E8F0") {
            multiSelectMode = !multiSelectMode
            canvasView?.setMultiSelectMode(multiSelectMode)
            refreshMultiSelectButton()
        }
        multiSelectBtn = multiBtn

        val copyBtn = makeBottomBtn("সব কপি", "#E2E8F0") {
            copyAllOrSelected()
        }
        copyAllBtn = copyBtn

        val closeBtn = makeBottomBtn("✕", "#FCA5A5", "#381B24") {
            dismiss()
        }

        bottomPill.addView(zoomMinus)
        bottomPill.addView(zoomLbl)
        bottomPill.addView(zoomPlus)
        bottomPill.addView(makeDivider(ctx))
        bottomPill.addView(superScanBtn)
        bottomPill.addView(makeDivider(ctx))
        bottomPill.addView(multiBtn)
        bottomPill.addView(copyBtn)
        bottomPill.addView(closeBtn)

        val bottomScroll = android.widget.HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(bottomPill)
        }
        val bottomWrapper = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(bottomScroll)
        }
        bottomPillContainer = bottomWrapper
        root.addView(bottomWrapper, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = dp(24)
            leftMargin = dp(10)
            rightMargin = dp(10)
        })

        // Container for Bottom Sheet (PartialTextSelectorView)
        val sheetHost = FrameLayout(ctx).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#8805080D"))
            setOnClickListener { closePartialSelector() }
        }
        partialSheetContainer = sheetHost
        root.addView(sheetHost, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val windowType = if (useAccessibilityOverlay) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        rootContainer = root
        overlayLp = lp
        try {
            windowManager?.addView(root, lp)
        } catch (_: Throwable) {
            dismiss()
        }
    }

    private fun switchLanguage(mode: LangMode) {
        activeLang = mode
        updateLangPillStyle()
        canvasView?.setLangMode(mode)

        if (mode == LangMode.ORIGINAL || blocks.isEmpty()) return

        val needsTranslate = blocks.any {
            if (mode == LangMode.BN) it.bnText.isNullOrBlank() else it.enText.isNullOrBlank()
        }
        if (!needsTranslate) return

        showStatus("${mode.labelBn} অনুবাদ হচ্ছে…", showSpinner = true)
        scope.launch {
            val updated = TranslationClient.translateBlocks(blocks, mode)
            blocks = updated
            canvasView?.setBlocks(blocks)
            hideStatus()
        }
    }

    private fun updateLangPillStyle() {
        langButtons.forEach { (mode, btn) ->
            val selected = mode == activeLang
            btn.setTextColor(if (selected) Color.parseColor("#081017") else Color.parseColor("#CBD5E1"))
            btn.background = if (selected) roundedRect("#22D3EE", dp(14).toFloat()) else null
        }
    }

    private fun refreshMultiSelectButton() {
        multiSelectBtn?.apply {
            if (multiSelectMode) {
                setTextColor(Color.parseColor("#081017"))
                background = roundedRect("#22D3EE", dp(10).toFloat())
                copyAllBtn?.text = "বাছাই কপি"
            } else {
                setTextColor(Color.parseColor("#E2E8F0"))
                background = null
                copyAllBtn?.text = "সব কপি"
            }
        }
    }

    private fun toggleControlPills() {
        controlsVisible = !controlsVisible
        val vis = if (controlsVisible) View.VISIBLE else View.GONE
        topPillContainer?.visibility = vis
        bottomPillContainer?.visibility = vis
    }

    private fun runZoomedSuperScan() {
        val bmp = screenshotBitmap ?: return
        val cView = canvasView ?: return
        val cropRect = cView.getVisibleCropRectOnBitmap()

        dismissSuperScanPopup()
        showStatus("২x শার্প ও কনট্রাস্ট স্ক্যান চলছে…", showSpinner = true)

        scope.launch {
            try {
                val res = LowResTextEnhancer.superScanViewport(
                    screenshot = bmp,
                    visibleCropRect = cropRect,
                    existingBlocks = blocks,
                    statusBarCutoffY = getStatusBarOffsetPx(context).toFloat(),
                    density = density
                )

                // Recycle previous enhanced crop if unused
                superScanCropBitmap?.let { if (!it.isRecycled) it.recycle() }
                superScanCropBitmap = res.enhancedCropBitmap

                val targetLang = if (activeLang == LangMode.ORIGINAL) Prefs.getDefaultTargetLang(context) else activeLang
                val translated = TranslationClient.translateBlocks(res.allRecoveredBlocks, targetLang)
                blocks = translated
                canvasView?.setBlocks(blocks)
                hideStatus()
                showSuperScanPopup(res.newlyAddedCount)
            } catch (_: Throwable) {
                showStatus("ঘোলা স্ক্যান ব্যর্থ হয়েছে", showSpinner = false)
            }
        }
    }

    private fun showSuperScanPopup(newCount: Int) {
        dismissSuperScanPopup()
        val root = rootContainer ?: return

        val popup = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = pillBg("#F5111B27", "#22D3EE")
        }

        val title = TextView(context).apply {
            text = if (newCount > 0) {
                "✨ $newCount টি নতুন/স্পষ্ট লাইন রিকভার হয়েছে!"
            } else {
                "২x শার্প স্ক্যান সম্পন্ন — অতিরিক্ত স্পষ্ট ফলাফলের জন্য Lens ব্যবহার করুন"
            }
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E0F7FF"))
        }
        popup.addView(title, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val sendLensCropBtn = TextView(context).apply {
            text = "এই জুম করা অংশটি Google Lens-এ খুলুন"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#081017"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedRect("#22D3EE", dp(10).toFloat())
            setOnClickListener {
                val crop = superScanCropBitmap ?: screenshotBitmap
                if (crop != null && !crop.isRecycled) {
                    val launched = GoogleLensBridge.launchGoogleLensWithBitmap(context, crop)
                    if (launched) {
                        dismiss()
                    }
                }
            }
        }
        btnRow.addView(sendLensCropBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(8)
        })

        val hideBtn = TextView(context).apply {
            text = "✕"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedRect("#1E293B", dp(10).toFloat())
            setOnClickListener { dismissSuperScanPopup() }
        }
        btnRow.addView(hideBtn)
        popup.addView(btnRow)

        superScanPopup = popup
        root.addView(popup, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            leftMargin = dp(16)
            rightMargin = dp(16)
            bottomMargin = dp(80)
        })
    }

    private fun dismissSuperScanPopup() {
        val p = superScanPopup ?: return
        superScanPopup = null
        rootContainer?.removeView(p)
    }

    private fun sendCurrentViewToGoogleLens() {
        val bmp = screenshotBitmap ?: return
        val cView = canvasView
        val targetBitmap = if (cView != null && cView.getCurrentScale() > 1.15f) {
            val crop = cView.getVisibleCropRectOnBitmap()
            Bitmap.createBitmap(
                bmp,
                crop.left.coerceIn(0, bmp.width - 1),
                crop.top.coerceIn(0, bmp.height - 1),
                crop.width().coerceAtLeast(1).coerceAtMost(bmp.width - crop.left.coerceIn(0, bmp.width - 1)),
                crop.height().coerceAtLeast(1).coerceAtMost(bmp.height - crop.top.coerceIn(0, bmp.height - 1))
            )
        } else {
            bmp
        }
        val launched = GoogleLensBridge.launchGoogleLensWithBitmap(context, targetBitmap)
        if (targetBitmap !== bmp && !targetBitmap.isRecycled) {
            targetBitmap.recycle()
        }
        if (launched) {
            dismiss()
        }
    }

    private fun openPartialSelector(block: TextLineBlock) {
        dismissSuperScanPopup()
        val host = partialSheetContainer ?: return
        host.removeAllViews()
        host.visibility = View.VISIBLE

        val sheet = PartialTextSelectorView(
            context = context,
            block = block,
            initialMode = activeLang,
            onEditorFocusChanged = { wantsKeyboard ->
                setOverlayFocusable(wantsKeyboard)
            },
            onDismiss = { closePartialSelector() }
        ).apply {
            isClickable = true
        }

        host.addView(sheet, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ).apply {
            leftMargin = dp(10)
            rightMargin = dp(10)
            bottomMargin = dp(14)
        })
    }

    private fun closePartialSelector() {
        setOverlayFocusable(false)
        partialSheetContainer?.apply {
            removeAllViews()
            visibility = View.GONE
        }
    }

    private fun setOverlayFocusable(focusable: Boolean) {
        val lp = overlayLp ?: return
        val root = rootContainer ?: return
        val wm = windowManager ?: return
        lp.flags = if (focusable) {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        try {
            if (root.isAttachedToWindow) wm.updateViewLayout(root, lp)
        } catch (_: Throwable) {
        }
    }

    private fun copyAllOrSelected() {
        val text = if (multiSelectMode) {
            canvasView?.getSelectedMultiLineText().orEmpty()
        } else {
            blocks
                .sortedWith(compareBy({ (it.bounds.top / 20f).roundToInt() }, { it.bounds.left }))
                .joinToString("\n") { it.textFor(activeLang) }
        }
        if (text.isBlank()) {
            Toast.makeText(context, "কপি করার মতো লেখা পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
            return
        }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Quick Lens Dot", text))
        val msg = if (multiSelectMode) "বাছাই করা লাইনগুলো কপি হয়েছে" else "সব লেখা কপি হয়েছে"
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    private fun showStatus(message: String, showSpinner: Boolean) {
        mainHandler.post {
            statusTextView?.text = message
            val pill = statusPillView ?: return@post
            if (pill.childCount > 0) {
                pill.getChildAt(0).visibility = if (showSpinner) View.VISIBLE else View.GONE
            }
            pill.visibility = View.VISIBLE
        }
    }

    private fun hideStatus() {
        mainHandler.post {
            statusPillView?.visibility = View.GONE
        }
    }

    fun dismiss() {
        mainHandler.post {
            setOverlayFocusable(false)
            scope.cancel()
            val root = rootContainer
            val wm = windowManager
            rootContainer = null
            canvasView?.setScreenshot(null)
            canvasView = null
            if (root != null && wm != null) {
                try {
                    if (root.isAttachedToWindow) wm.removeViewImmediate(root)
                } catch (_: Throwable) {
                }
            }
            // Recycle bitmaps cleanly
            withContextRecycle(superScanCropBitmap)
            superScanCropBitmap = null
            withContextRecycle(screenshotBitmap)
            screenshotBitmap = null
            onClosed()
        }
    }

    private fun withContextRecycle(bmp: Bitmap?) {
        if (bmp != null && !bmp.isRecycled) {
            try {
                bmp.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    private fun makeBottomBtn(label: String, textColorHex: String, bgHex: String? = null, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(textColorHex))
            setPadding(dp(9), dp(8), dp(9), dp(8))
            gravity = Gravity.CENTER
            minHeight = dp(38)
            if (bgHex != null) {
                background = roundedRect(bgHex, dp(10).toFloat())
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeDivider(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(Color.parseColor("#334155"))
        layoutParams = LinearLayout.LayoutParams(dp(1), dp(22)).apply {
            leftMargin = dp(4)
            rightMargin = dp(4)
        }
    }

    private fun pillBg(fillHex: String, strokeHex: String): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }

    private fun roundedRect(fillHex: String, radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(fillHex))
        }

    private fun getStatusBarOffsetPx(ctx: Context): Int {
        val resId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) ctx.resources.getDimensionPixelSize(resId) else dp(28)
    }

    private fun toBanglaDigits(input: String): String {
        val map = charArrayOf('০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯')
        return buildString {
            input.forEach { ch ->
                if (ch in '0'..'9') append(map[ch - '0']) else append(ch)
            }
        }
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()
}
