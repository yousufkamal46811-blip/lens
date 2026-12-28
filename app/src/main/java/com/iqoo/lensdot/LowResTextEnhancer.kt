package com.iqoo.lensdot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object LowResTextEnhancer {
    private val latinRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val chineseRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    private val phoneOrImportantDigitRegex = Regex("""(?:\+?\d[\d\s\-()]{4,}\d|\d{5,})""")
    private val emailRegex = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val urlRegex = Regex("""(?:https?://|www\.)\S+""", RegexOption.IGNORE_CASE)
    private val timestampRegex = Regex("""^\d{1,2}:\d{2}(?:\s*[APap][Mm])?$""")

    private data class RawLine(
        val text: String,
        val rect: RectF,
        val isRecovered: Boolean,
        val confidence: Float
    )

    suspend fun scanFullScreenDualPass(
        screenshot: Bitmap,
        statusBarCutoffY: Float,
        supplements: List<SupplementalTextNode>,
        density: Float
    ): List<TextLineBlock> = withContext(Dispatchers.Default) {
        // Ensure ARGB_8888 for accurate sampling
        val working = if (screenshot.config == Bitmap.Config.ARGB_8888) {
            screenshot
        } else {
            screenshot.copy(Bitmap.Config.ARGB_8888, false)
        }
        val shouldRecycleWorking = working !== screenshot

        try {
            // Pass 1: Crisp UI Pass (Chinese + Latin concurrently on raw screenshot)
            val pass1Lines = runDualEngineOcr(working, isRecovered = false)

            // Pass 2: High-Contrast Glare & Faint Text Recovery Pass (<25ms ColorMatrix)
            val enhancedGray = createHighContrastGrayscaleBitmap(working)
            val pass2Lines = try {
                runDualEngineOcr(enhancedGray, isRecovered = true)
            } finally {
                if (!enhancedGray.isRecycled) enhancedGray.recycle()
            }

            // Merge Pass 1 + newly recovered non-overlapping Pass 2 lines (IoU < 0.25f)
            val combinedRaw = mergeRawLines(pass1Lines, pass2Lines)

            // Filter only status-bar metadata and tiny standalone HH:mm timestamps inside larger bubbles
            val filtered = filterNoiseOnly(combinedRaw, statusBarCutoffY, working.height.toFloat())

            // Convert to tightly-sampled TextLineBlocks
            val blocks = filtered.mapIndexed { index, raw ->
                val bgColor = samplePerimeterBackgroundColor(working, raw.rect)
                val inkColor = computeAutoContrastInk(bgColor)
                val isBrand = KnownBrands.isExactBrand(raw.text) || isPreservedTokenOnly(raw.text)
                TextLineBlock(
                    id = "ocr_$index",
                    originalText = raw.text,
                    bounds = RectF(raw.rect),
                    lineRects = listOf(RectF(raw.rect)),
                    avgTextSizePx = (raw.rect.height() * 0.78f).coerceIn(10f * density, 38f * density),
                    bgColor = bgColor,
                    inkColor = inkColor,
                    isBrandOrUnchanged = isBrand,
                    sourceTag = if (raw.isRecovered) "glare_pass" else "ocr",
                    isLowResRecovered = raw.isRecovered,
                    confidence = raw.confidence
                )
            }

            // Merge non-Latin AccessibilityNodeInfo supplements strictly
            val mergedWithA11y = AccessibilityTextSupplement.mergeWithOcrBlocks(blocks, supplements, density)

            // Re-sample accurate perimeter colors for any newly added a11y nodes
            mergedWithA11y.map { block ->
                if (block.sourceTag == "a11y") {
                    val bg = samplePerimeterBackgroundColor(working, block.bounds)
                    block.copy(bgColor = bg, inkColor = computeAutoContrastInk(bg))
                } else {
                    block
                }
            }
        } finally {
            if (shouldRecycleWorking && !working.isRecycled) {
                working.recycle()
            }
        }
    }

    /**
     * Zoomed Viewport 2x Super-Scan:
     * Crops visibleRect from full-res screenshot, upscales 2.0x (safe clamp max 2600px side),
     * applies Local Dynamic-Range Contrast Stretch + 3x3 Unsharp Mask Sharpening Filter
     * on Dispatchers.Default, runs both Latin & Chinese ML Kit recognizers, and maps
     * coordinates back to full-screen space.
     */
    suspend fun superScanViewport(
        screenshot: Bitmap,
        visibleCropRect: Rect,
        existingBlocks: List<TextLineBlock>,
        statusBarCutoffY: Float,
        density: Float
    ): SuperScanResult = withContext(Dispatchers.Default) {
        val safeLeft = visibleCropRect.left.coerceIn(0, max(0, screenshot.width - 2))
        val safeTop = visibleCropRect.top.coerceIn(0, max(0, screenshot.height - 2))
        val safeRight = visibleCropRect.right.coerceIn(safeLeft + 2, screenshot.width)
        val safeBottom = visibleCropRect.bottom.coerceIn(safeTop + 2, screenshot.height)
        val clampedRect = Rect(safeLeft, safeTop, safeRight, safeBottom)

        val cropWidth = clampedRect.width()
        val cropHeight = clampedRect.height()

        val rawCrop = Bitmap.createBitmap(screenshot, safeLeft, safeTop, cropWidth, cropHeight)
        val maxSide = 2600f
        val desiredScale = 2.0f
        val largestSide = max(cropWidth, cropHeight).toFloat()
        val effectiveScale = if (largestSide * desiredScale > maxSide) {
            (maxSide / largestSide).coerceAtLeast(1.0f)
        } else {
            desiredScale
        }

        val targetW = max(2, (cropWidth * effectiveScale).roundToInt())
        val targetH = max(2, (cropHeight * effectiveScale).roundToInt())

        val upscaled = try {
            Bitmap.createScaledBitmap(rawCrop, targetW, targetH, true)
        } finally {
            if (rawCrop !== screenshot && !rawCrop.isRecycled) rawCrop.recycle()
        }

        val sharpened = try {
            applyContrastStretchAndUnsharpMask(upscaled)
        } finally {
            if (upscaled !== rawCrop && !upscaled.isRecycled) upscaled.recycle()
        }

        val rawLines = runDualEngineOcr(sharpened, isRecovered = true)
        val mapped = rawLines.map { raw ->
            val mappedRect = RectF(
                safeLeft + raw.rect.left / effectiveScale,
                safeTop + raw.rect.top / effectiveScale,
                safeLeft + raw.rect.right / effectiveScale,
                safeTop + raw.rect.bottom / effectiveScale
            )
            raw.copy(rect = mappedRect, isRecovered = true)
        }

        val filtered = filterNoiseOnly(mapped, statusBarCutoffY, screenshot.height.toFloat())
        val updated = existingBlocks.toMutableList()
        var newlyAdded = 0

        filtered.forEachIndexed { idx, candidate ->
            val matchingIndex = updated.indexOfFirst { existing ->
                computeIoU(existing.bounds, candidate.rect) >= 0.25f
            }
            val bg = samplePerimeterBackgroundColor(screenshot, candidate.rect)
            val ink = computeAutoContrastInk(bg)
            val newBlock = TextLineBlock(
                id = "super_${System.currentTimeMillis()}_$idx",
                originalText = candidate.text,
                bounds = RectF(candidate.rect),
                lineRects = listOf(RectF(candidate.rect)),
                avgTextSizePx = (candidate.rect.height() * 0.78f).coerceIn(9f * density, 38f * density),
                bgColor = bg,
                inkColor = ink,
                isBrandOrUnchanged = KnownBrands.isExactBrand(candidate.text) || isPreservedTokenOnly(candidate.text),
                sourceTag = "super_2x",
                isLowResRecovered = true,
                confidence = candidate.confidence.coerceAtLeast(0.85f)
            )
            if (matchingIndex < 0) {
                updated.add(newBlock)
                newlyAdded++
            } else {
                val old = updated[matchingIndex]
                // Prefer sharper longer/higher-confidence recovery
                val candidateBetter = candidate.text.length > old.originalText.length ||
                    (candidate.isRecovered && old.sourceTag == "glare_pass" && candidate.text.isNotBlank())
                if (candidateBetter && old.sourceTag != "a11y") {
                    updated[matchingIndex] = newBlock.copy(id = old.id)
                    newlyAdded++
                }
            }
        }

        SuperScanResult(
            allRecoveredBlocks = updated,
            newlyAddedCount = newlyAdded,
            enhancedCropBitmap = sharpened, // Caller sends to Google Lens or recycles when popup closes
            cropRectOnScreen = clampedRect
        )
    }

    private suspend fun runDualEngineOcr(bitmap: Bitmap, isRecovered: Boolean): List<RawLine> = coroutineScope {
        val image = InputImage.fromBitmap(bitmap, 0)
        val zhDeferred = async {
            try {
                chineseRecognizer.process(image).awaitTask()
            } catch (_: Throwable) {
                null
            }
        }
        val latDeferred = async {
            try {
                latinRecognizer.process(image).awaitTask()
            } catch (_: Throwable) {
                null
            }
        }
        val zhLines = extractRawLines(zhDeferred.await(), isRecovered, baseConfidence = if (isRecovered) 0.72f else 0.88f)
        val latLines = extractRawLines(latDeferred.await(), isRecovered, baseConfidence = if (isRecovered) 0.74f else 0.90f)
        mergeRawLines(latLines, zhLines)
    }

    private fun extractRawLines(result: Text?, isRecovered: Boolean, baseConfidence: Float): List<RawLine> {
        if (result == null) return emptyList()
        val lines = mutableListOf<RawLine>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val text = line.text.trim()
                val box = line.boundingBox ?: continue
                if (text.isEmpty() || box.width() < 6 || box.height() < 6) continue
                lines.add(
                    RawLine(
                        text = text,
                        rect = RectF(box),
                        isRecovered = isRecovered,
                        confidence = baseConfidence
                    )
                )
            }
        }
        return lines
    }

    private fun mergeRawLines(primary: List<RawLine>, secondary: List<RawLine>): List<RawLine> {
        val merged = primary.toMutableList()
        for (cand in secondary) {
            val matchIdx = merged.indexOfFirst { existing ->
                computeIoU(existing.rect, cand.rect) >= 0.25f
            }
            if (matchIdx < 0) {
                merged.add(cand)
            } else {
                val existing = merged[matchIdx]
                // Prefer line with CJK characters if secondary captured Chinese cleanly,
                // or keep primary if Latin/digits match better.
                val candHasCjk = cand.text.any { it.code in 0x4E00..0x9FFF }
                val existHasCjk = existing.text.any { it.code in 0x4E00..0x9FFF }
                val candHasPhone = phoneOrImportantDigitRegex.containsMatchIn(cand.text)
                val existHasPhone = phoneOrImportantDigitRegex.containsMatchIn(existing.text)
                when {
                    candHasCjk && !existHasCjk -> merged[matchIdx] = cand
                    candHasPhone && !existHasPhone -> merged[matchIdx] = cand
                    cand.text.length > existing.text.length + 2 && !existHasPhone -> merged[matchIdx] = cand
                }
            }
        }
        return merged
    }

    private fun filterNoiseOnly(
        lines: List<RawLine>,
        statusBarCutoffY: Float,
        screenHeight: Float
    ): List<RawLine> {
        val kept = mutableListOf<RawLine>()
        for (line in lines) {
            val text = line.text.trim()
            if (text.isEmpty()) continue

            // Always preserve phone numbers, emails, URLs, usernames, >=5 digits
            val isCriticalToken = isPreservedTokenOnly(text) ||
                phoneOrImportantDigitRegex.containsMatchIn(text) ||
                emailRegex.containsMatchIn(text) ||
                urlRegex.containsMatchIn(text)

            // Filter top status bar (clock/battery/network speed) unless it's a long critical token
            if (line.rect.bottom <= statusBarCutoffY && !isCriticalToken) {
                continue
            }

            // Filter tiny standalone 4-digit HH:mm chat bubble timestamps sitting inside a larger chat bubble
            val isTinyTime = timestampRegex.matches(text) && line.rect.height() < screenHeight * 0.025f
            if (isTinyTime) {
                val insideLargerLineOrNearby = lines.any { other ->
                    other !== line &&
                        other.text.length > 8 &&
                        other.rect.width() > line.rect.width() * 2.2f &&
                        abs(other.rect.bottom - line.rect.bottom) < line.rect.height() * 2.5f &&
                        other.rect.left <= line.rect.left + line.rect.width()
                }
                if (insideLargerLineOrNearby) continue
            }

            kept.add(line)
        }
        return kept
    }

    private fun isPreservedTokenOnly(text: String): Boolean {
        val clean = text.trim()
        if (clean.none { it.isLetter() } && clean.count { it.isDigit() } >= 5) return true
        if (emailRegex.matches(clean) || urlRegex.matches(clean)) return true
        if (clean.startsWith("@") && !clean.contains(" ")) return true
        return false
    }

    /**
     * Converts to grayscale + high contrast gain (1.65f) with centered midtone offset
     * so faint gray-on-gray and glare-washed strokes become crisp dark ink on clean light ground.
     */
    private fun createHighContrastGrayscaleBitmap(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val contrast = 1.65f
        val offset = 128f * (1f - contrast) + 8f

        val grayMatrix = ColorMatrix().apply { setSaturation(0f) }
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, offset,
                0f, contrast, 0f, 0f, offset,
                0f, 0f, contrast, 0f, offset,
                0f, 0f, 0f, 1f, 0f
            )
        )
        grayMatrix.postConcat(contrastMatrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(grayMatrix)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    /**
     * Fast IntArray Local Dynamic-Range Contrast Stretch + 3x3 Unsharp Mask Sharpening Filter
     * (`center = 5`, cardinal neighbors = `-1`, clamped 0..255).
     */
    private fun applyContrastStretchAndUnsharpMask(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val total = w * h
        val pixels = IntArray(total)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        // Step 1: Compute luminance histogram for robust 2%..98% dynamic-range stretch
        val hist = IntArray(256)
        val lum = IntArray(total)
        for (i in 0 until total) {
            val c = pixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val y = (r * 77 + g * 150 + b * 29) ushr 8
            lum[i] = y
            hist[y]++
        }

        val lowCount = (total * 0.02f).toInt()
        val highCount = (total * 0.98f).toInt()
        var acc = 0
        var minY = 0
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= lowCount) {
                minY = v
                break
            }
        }
        acc = 0
        var maxY = 255
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= highCount) {
                maxY = v
                break
            }
        }

        val range = (maxY - minY).coerceAtLeast(16)
        val stretched = IntArray(total)
        for (i in 0 until total) {
            val norm = ((lum[i] - minY) * 255 / range).coerceIn(0, 255)
            stretched[i] = norm
        }

        // Step 2: 3x3 Sharpen kernel (center = 5, cardinal neighbors = -1, clamped 0..255)
        val outPixels = IntArray(total)
        for (y in 0 until h) {
            val rowOffset = y * w
            val isEdgeY = (y == 0 || y == h - 1)
            for (x in 0 until w) {
                val idx = rowOffset + x
                val v = if (isEdgeY || x == 0 || x == w - 1) {
                    stretched[idx]
                } else {
                    val sharp = (5 * stretched[idx]) -
                        stretched[idx - 1] -
                        stretched[idx + 1] -
                        stretched[idx - w] -
                        stretched[idx + w]
                    sharp.coerceIn(0, 255)
                }
                outPixels[idx] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        return out
    }

    fun samplePerimeterBackgroundColor(bitmap: Bitmap, rect: RectF): Int {
        val w = bitmap.width
        val h = bitmap.height
        val pad = 3
        val left = (rect.left.toInt() - pad).coerceIn(0, w - 1)
        val right = (rect.right.toInt() + pad).coerceIn(0, w - 1)
        val top = (rect.top.toInt() - pad).coerceIn(0, h - 1)
        val bottom = (rect.bottom.toInt() + pad).coerceIn(0, h - 1)

        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0

        val stepX = max(1, (right - left) / 10)
        var x = left
        while (x <= right) {
            val cTop = bitmap.getPixel(x, top)
            sumR += Color.red(cTop)
            sumG += Color.green(cTop)
            sumB += Color.blue(cTop)
            count++

            val cBot = bitmap.getPixel(x, bottom)
            sumR += Color.red(cBot)
            sumG += Color.green(cBot)
            sumB += Color.blue(cBot)
            count++
            x += stepX
        }

        val stepY = max(1, (bottom - top) / 4)
        var y = top + stepY
        while (y < bottom) {
            val cL = bitmap.getPixel(left, y)
            sumR += Color.red(cL)
            sumG += Color.green(cL)
            sumB += Color.blue(cL)
            count++

            val cR = bitmap.getPixel(right, y)
            sumR += Color.red(cR)
            sumG += Color.green(cR)
            sumB += Color.blue(cR)
            count++
            y += stepY
        }

        if (count == 0) return Color.WHITE
        val r = (sumR / count).toInt().coerceIn(0, 255)
        val g = (sumG / count).toInt().coerceIn(0, 255)
        val b = (sumB / count).toInt().coerceIn(0, 255)
        return Color.argb(242, r, g, b)
    }

    fun computeAutoContrastInk(bgColor: Int): Int {
        val r = Color.red(bgColor) / 255.0
        val g = Color.green(bgColor) / 255.0
        val b = Color.blue(bgColor) / 255.0
        val luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return if (luminance > 0.54) Color.rgb(17, 24, 39) else Color.rgb(248, 250, 252)
    }

    private fun computeIoU(a: RectF, b: RectF): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val inter = (right - left) * (bottom - top)
        val areaA = a.width() * a.height()
        val areaB = b.width() * b.height()
        val union = areaA + areaB - inter
        return if (union <= 0f) 0f else inter / union
    }
}
