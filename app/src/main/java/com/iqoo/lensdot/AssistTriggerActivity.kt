package com.iqoo.lensdot

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast

/**
 * Translucent digital-assistant trigger (ACTION_ASSIST / ACTION_VOICE_COMMAND).
 * Immediately invokes the user's Primary Action without flashing UI.
 */
class AssistTriggerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val triggered = QuickAccessibilityService.triggerPrimaryActionNow()
        if (!triggered) {
            Toast.makeText(
                this,
                "প্রথমে Quick Lens Dot অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন",
                Toast.LENGTH_SHORT
            ).show()
            try {
                startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            } catch (_: Throwable) {
            }
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
