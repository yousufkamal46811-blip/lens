package com.iqoo.lensdot

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun readAppNameAndDefaultPrefs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Quick Lens Dot", appName)
        assertEquals(ActionMode.GOOGLE_LENS, Prefs.getPrimaryAction(context))
        assertTrue(Prefs.isLongPressAltModeEnabled(context))
        assertEquals(16, Prefs.getDotSizeDp(context))
        assertEquals(0.80f, Prefs.getDotOpacity(context), 0.001f)
    }
}
