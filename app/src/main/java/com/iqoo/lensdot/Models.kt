package com.iqoo.lensdot

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF

enum class LangMode(val code: String, val labelBn: String) {
    BN("bn", "বাংলা"),
    EN("en", "English"),
    ORIGINAL("orig", "মূল")
}

enum class ActionMode(val key: String) {
    GOOGLE_LENS("google_lens"),
    BUILTIN_OVERLAY("builtin_overlay");

    fun opposite(): ActionMode = if (this == GOOGLE_LENS) BUILTIN_OVERLAY else GOOGLE_LENS

    companion object {
        fun fromKey(key: String?): ActionMode =
            if (key == BUILTIN_OVERLAY.key) BUILTIN_OVERLAY else GOOGLE_LENS
    }
}

data class TextLineBlock(
    val id: String,
    val originalText: String,
    val bounds: RectF,
    val lineRects: List<RectF>,
    val avgTextSizePx: Float,
    val bgColor: Int,
    val inkColor: Int,
    val isBrandOrUnchanged: Boolean = false,
    val bnText: String? = null,
    val enText: String? = null,
    val sourceTag: String = "ocr",
    val isLowResRecovered: Boolean = false,
    val confidence: Float = 0.8f
) {
    fun textFor(mode: LangMode): String = when (mode) {
        LangMode.BN -> bnText?.takeIf { it.isNotBlank() } ?: originalText
        LangMode.EN -> enText?.takeIf { it.isNotBlank() } ?: originalText
        LangMode.ORIGINAL -> originalText
    }
}

data class SuperScanResult(
    val allRecoveredBlocks: List<TextLineBlock>,
    val newlyAddedCount: Int,
    val enhancedCropBitmap: Bitmap?,
    val cropRectOnScreen: Rect
)
