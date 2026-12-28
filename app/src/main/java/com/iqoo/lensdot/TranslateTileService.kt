package com.iqoo.lensdot

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

class TranslateTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let { tile ->
            tile.state = if (QuickAccessibilityService.isRunning()) {
                Tile.STATE_ACTIVE
            } else {
                Tile.STATE_INACTIVE
            }
            tile.label = getString(R.string.tile_label)
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val runAction = Runnable {
            val ok = QuickAccessibilityService.triggerPrimaryActionNow()
            if (!ok) {
                Toast.makeText(
                    this,
                    "প্রথমে Quick Lens Dot অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন",
                    Toast.LENGTH_SHORT
                ).show()
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pi = PendingIntent.getActivity(
                        this,
                        0,
                        intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
            }
        }

        if (isLocked) {
            unlockAndRun(runAction)
        } else {
            runAction.run()
        }
    }
}
