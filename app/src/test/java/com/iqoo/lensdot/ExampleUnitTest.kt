package com.iqoo.lensdot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun actionMode_opposite_togglesProperly() {
        assertEquals(ActionMode.BUILTIN_OVERLAY, ActionMode.GOOGLE_LENS.opposite())
        assertEquals(ActionMode.GOOGLE_LENS, ActionMode.BUILTIN_OVERLAY.opposite())
    }

    @Test
    fun knownBrands_matchesExactNames() {
        assertTrue(KnownBrands.isExactBrand("bKash"))
        assertTrue(KnownBrands.isExactBrand("YouTube"))
        assertTrue(KnownBrands.isExactBrand("Pinterest"))
        assertTrue(KnownBrands.isExactBrand("Chrome"))
        assertFalse(KnownBrands.isExactBrand("Hello World"))
    }

    @Test
    fun nonLatinDetector_identifiesTargetScripts() {
        assertTrue(AccessibilityTextSupplement.containsTargetNonLatinScript("বাংলা লেখা"))
        assertTrue(AccessibilityTextSupplement.containsTargetNonLatinScript("Привет"))
        assertTrue(AccessibilityTextSupplement.containsTargetNonLatinScript("مرحبا"))
        assertFalse(AccessibilityTextSupplement.containsTargetNonLatinScript("Hello 01712345678"))
    }
}
