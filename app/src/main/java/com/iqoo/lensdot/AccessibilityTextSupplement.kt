package com.iqoo.lensdot

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.graphics.RectF
import android.view.accessibility.AccessibilityNodeInfo

data class SupplementalTextNode(
    val text: String,
    val bounds: RectF
)

object AccessibilityTextSupplement {
    private val trailingMetadataRegex = Regex(
        """(?i)\s*(?:,?\s*(?:sent|received|delivered|read|seen)\s+(?:at\s+)?\d{1,2}:\d{2}(?:\s*[ap]m)?|\s+at\s+\d{1,2}:\d{2}(?:\s*[ap]m)?|\s+\d{1,2}:\d{2}\s*(?:am|pm))\s*$"""
    )

    fun captureNonLatinNodes(service: AccessibilityService, density: Float): List<SupplementalTextNode> {
        val result = mutableListOf<SupplementalTextNode>()
        val seen = HashSet<String>()
        val root = try {
            service.rootInActiveWindow
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        val minBandPx = 8f * density
        val maxBandPx = 24f * density

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 28) return
            try {
                if (!node.isVisibleToUser) return
                val rawText = node.text?.toString()?.trim().orEmpty()
                if (rawText.isNotEmpty() && containsTargetNonLatinScript(rawText)) {
                    val cleaned = stripMetadata(rawText)
                    if (cleaned.isNotEmpty() && containsTargetNonLatinScript(cleaned)) {
                        val rect = Rect()
                        node.getBoundsInScreen(rect)
                        if (rect.width() > minBandPx && rect.height() > minBandPx) {
                            // Never cover tall square logo/icon/avatar tiles: clamp vertical band if unusually tall
                            val tightRectF = if (rect.height() > rect.width() * 0.8f && rect.height() > maxBandPx * 2.2f) {
                                val cy = rect.exactCenterY()
                                val half = maxBandPx / 2f
                                RectF(rect.left.toFloat(), cy - half, rect.right.toFloat(), cy + half)
                            } else {
                                RectF(rect)
                            }
                            val key = "$cleaned|${rect.left / 12}|${rect.top / 12}"
                            if (seen.add(key)) {
                                result.add(SupplementalTextNode(cleaned, tightRectF))
                            }
                        }
                    }
                }

                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = try {
                        node.getChild(i)
                    } catch (_: Throwable) {
                        null
                    }
                    if (child != null) {
                        traverse(child, depth + 1)
                    }
                }
            } catch (_: Throwable) {
                // Node recycled concurrently; skip safely
            }
        }

        traverse(root, 0)
        return result
    }

    /**
     * Only targets scripts ML Kit Chinese/Latin recognizers cannot natively read:
     * Bangla (\u0980-\u09FF), Cyrillic (\u0400-\u04FF), Arabic (\u0600-\u06FF), Devanagari (\u0900-\u097F).
     */
    fun containsTargetNonLatinScript(text: String): Boolean {
        for (ch in text) {
            val code = ch.code
            if (code in 0x0980..0x09FF || // Bangla
                code in 0x0400..0x04FF || // Russian / Cyrillic
                code in 0x0600..0x06FF || // Arabic
                code in 0x0900..0x097F    // Devanagari
            ) {
                return true
            }
        }
        return false
    }

    private fun stripMetadata(raw: String): String {
        return raw.replace(trailingMetadataRegex, "").trim()
    }

    fun mergeWithOcrBlocks(
        ocrBlocks: List<TextLineBlock>,
        supplements: List<SupplementalTextNode>,
        density: Float
    ): List<TextLineBlock> {
        if (supplements.isEmpty()) return ocrBlocks
        val merged = ocrBlocks.toMutableList()
        val bandHeightPx = (20f * density).coerceIn(18f, 64f)

        supplements.forEachIndexed { idx, node ->
            val colliding = merged.firstOrNull { block ->
                computeIoU(block.bounds, node.bounds) > 0.20f ||
                    RectF.intersects(block.bounds, node.bounds) &&
                    overlapRatioOfSmaller(block.bounds, node.bounds) > 0.45f
            }
            if (colliding != null) {
                // Align strictly to colliding OCR line rect without covering icons
                val pos = merged.indexOf(colliding)
                if (pos >= 0 && containsTargetNonLatinScript(node.text)) {
                    merged[pos] = colliding.copy(
                        originalText = node.text,
                        sourceTag = "a11y+ocr",
                        isBrandOrUnchanged = KnownBrands.isExactBrand(node.text)
                    )
                }
            } else {
                // Ensure tight glyph-stroke band height for standalone supplement nodes
                val r = RectF(node.bounds)
                if (r.height() > bandHeightPx * 2.5f && node.text.length < 36) {
                    val cy = r.centerY()
                    r.top = cy - bandHeightPx * 0.55f
                    r.bottom = cy + bandHeightPx * 0.55f
                }
                merged.add(
                    TextLineBlock(
                        id = "a11y_$idx",
                        originalText = node.text,
                        bounds = r,
                        lineRects = listOf(RectF(r)),
                        avgTextSizePx = (r.height() * 0.72f).coerceIn(12f * density * 0.8f, 26f * density),
                        bgColor = 0xFFFFFFFF.toInt(),
                        inkColor = 0xFF111827.toInt(),
                        isBrandOrUnchanged = KnownBrands.isExactBrand(node.text),
                        sourceTag = "a11y",
                        confidence = 0.95f
                    )
                )
            }
        }
        return merged
    }

    private fun computeIoU(a: RectF, b: RectF): Float {
        val left = maxOf(a.left, b.left)
        val top = maxOf(a.top, b.top)
        val right = minOf(a.right, b.right)
        val bottom = minOf(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val inter = (right - left) * (bottom - top)
        val areaA = a.width() * a.height()
        val areaB = b.width() * b.height()
        val union = areaA + areaB - inter
        return if (union <= 0f) 0f else inter / union
    }

    private fun overlapRatioOfSmaller(a: RectF, b: RectF): Float {
        val left = maxOf(a.left, b.left)
        val top = maxOf(a.top, b.top)
        val right = minOf(a.right, b.right)
        val bottom = minOf(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val inter = (right - left) * (bottom - top)
        val smaller = minOf(a.width() * a.height(), b.width() * b.height())
        return if (smaller <= 0f) 0f else inter / smaller
    }
}
