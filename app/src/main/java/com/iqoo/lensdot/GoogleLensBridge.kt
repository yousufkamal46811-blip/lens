package com.iqoo.lensdot

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

object GoogleLensBridge {
    private const val FILE_PROVIDER_AUTHORITY = "com.iqoo.lensdot.fileprovider"
    private const val CACHE_DIR_NAME = "lens_cache"
    private const val CACHE_FILE_NAME = "current_screen.png"

    private const val PKG_GOOGLE_LENS = "com.google.ar.lens"
    private const val PKG_GOOGLE_APP = "com.google.android.googlequicksearchbox"
    private const val PKG_GOOGLE_TRANSLATE = "com.google.android.apps.translate"

    private val mainHandler = Handler(Looper.getMainLooper())

    fun launchGoogleLensWithBitmap(
        context: Context,
        bitmap: Bitmap,
        onFallbackToBuiltIn: (() -> Unit)? = null
    ): Boolean {
        val appContext = context.applicationContext
        val uri = try {
            val cacheDir = File(appContext.cacheDir, CACHE_DIR_NAME).apply {
                if (!exists()) mkdirs()
            }
            val outFile = File(cacheDir, CACHE_FILE_NAME)
            FileOutputStream(outFile).use { stream ->
                val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                stream.flush()
                if (!ok) {
                    throw IllegalStateException("PNG compression failed")
                }
            }
            FileProvider.getUriForFile(appContext, FILE_PROVIDER_AUTHORITY, outFile)
        } catch (t: Throwable) {
            showFallbackToastAndInvoke(appContext, onFallbackToBuiltIn)
            return false
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("screen", uri)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }

        val pm = appContext.packageManager
        val resolvedList = try {
            pm.queryIntentActivities(sendIntent, 0)
        } catch (t: Throwable) {
            emptyList()
        }

        val target = resolveBestTarget(pm, resolvedList)
        if (target == null) {
            showFallbackToastAndInvoke(appContext, onFallbackToBuiltIn)
            return false
        }

        return try {
            val targetPkg = target.packageName
            appContext.grantUriPermission(
                targetPkg,
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            sendIntent.component = target
            appContext.startActivity(sendIntent)
            true
        } catch (t: Throwable) {
            showFallbackToastAndInvoke(appContext, onFallbackToBuiltIn)
            false
        }
    }

    private fun resolveBestTarget(
        pm: PackageManager,
        resolvedList: List<android.content.pm.ResolveInfo>
    ): ComponentName? {
        if (resolvedList.isEmpty()) return null

        // Priority 1: Standalone Google Lens app
        resolvedList.firstOrNull { it.activityInfo?.packageName == PKG_GOOGLE_LENS }?.let { ri ->
            return ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
        }

        // Priority 2: Google App activity whose class name or label contains "lens"
        resolvedList.firstOrNull { ri ->
            val info = ri.activityInfo ?: return@firstOrNull false
            if (info.packageName != PKG_GOOGLE_APP) return@firstOrNull false
            val className = info.name.lowercase()
            val label = try {
                ri.loadLabel(pm).toString().lowercase()
            } catch (_: Throwable) {
                ""
            }
            className.contains("lens") || label.contains("lens")
        }?.let { ri ->
            return ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
        }

        // Priority 3: Google Translate app
        resolvedList.firstOrNull { it.activityInfo?.packageName == PKG_GOOGLE_TRANSLATE }?.let { ri ->
            return ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
        }

        return null
    }

    private fun showFallbackToastAndInvoke(
        context: Context,
        onFallbackToBuiltIn: (() -> Unit)?
    ) {
        mainHandler.post {
            Toast.makeText(
                context,
                "Google Lens পাওয়া যায়নি, ইন-অ্যাপ স্ক্যান চালু হচ্ছে",
                Toast.LENGTH_SHORT
            ).show()
            onFallbackToBuiltIn?.invoke()
        }
    }
}
