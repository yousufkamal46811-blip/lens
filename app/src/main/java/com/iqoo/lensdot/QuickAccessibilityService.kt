package com.iqoo.lensdot

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

class QuickAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val screenshotExecutor = Executors.newSingleThreadExecutor()
    private var activeOverlay: TranslateOverlayController? = null

    companion object {
        private var instanceRef: WeakReference<QuickAccessibilityService>? = null

        fun isRunning(): Boolean = instanceRef?.get() != null

        fun getInstance(): QuickAccessibilityService? = instanceRef?.get()

        fun refreshDotFromPrefs() {
            val svc = instanceRef?.get() ?: return
            if (Prefs.isDotEnabled(svc)) {
                FloatingDotManager.showOrUpdate(
                    context = svc,
                    useAccessibilityOverlay = true,
                    onAction = { mode -> svc.executeAction(mode) }
                )
            } else {
                FloatingDotManager.remove()
            }
        }

        fun triggerPrimaryActionNow(): Boolean {
            val svc = instanceRef?.get() ?: return false
            val mode = Prefs.getPrimaryAction(svc)
            FloatingDotManager.setTemporarilyHidden(true)
            svc.mainHandler.postDelayed({ svc.executeAction(mode) }, 90L)
            return true
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        if (Prefs.isDotEnabled(this)) {
            FloatingDotManager.showOrUpdate(
                context = this,
                useAccessibilityOverlay = true,
                onAction = { mode -> executeAction(mode) }
            )
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Lightweight passive service; capture runs strictly on user tap/long-press/trigger.
    }

    override fun onInterrupt() {
        activeOverlay?.dismiss()
        activeOverlay = null
        FloatingDotManager.setTemporarilyHidden(false)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        activeOverlay?.dismiss()
        activeOverlay = null
        FloatingDotManager.remove()
        instanceRef = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        activeOverlay?.dismiss()
        activeOverlay = null
        FloatingDotManager.remove()
        screenshotExecutor.shutdownNow()
        instanceRef = null
        super.onDestroy()
    }

    fun executeAction(mode: ActionMode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            FloatingDotManager.setTemporarilyHidden(false)
            Toast.makeText(
                this,
                "স্ক্রিন ক্যাপচার ফিচারের জন্য Android 11 বা তার পরের ভার্সন প্রয়োজন",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        // Capture non-Latin AccessibilityNodeInfo supplements strictly before overlay opens
        val density = resources.displayMetrics.density
        val supplements = if (mode == ActionMode.BUILTIN_OVERLAY) {
            AccessibilityTextSupplement.captureNonLatinNodes(this, density)
        } else {
            emptyList()
        }

        val statusBarCutoffY = getStatusBarHeightPx().toFloat()

        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val hwBuffer = result.hardwareBuffer
                        val colorSpace = result.colorSpace
                        var softwareBitmap: Bitmap? = null
                        try {
                            val wrapped = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                            softwareBitmap = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            if (wrapped != null && wrapped !== softwareBitmap && !wrapped.isRecycled) {
                                wrapped.recycle()
                            }
                        } catch (_: Throwable) {
                            softwareBitmap = null
                        } finally {
                            try {
                                hwBuffer.close()
                            } catch (_: Throwable) {
                            }
                        }

                        val finalBmp = softwareBitmap
                        mainHandler.post {
                            if (finalBmp == null || finalBmp.isRecycled) {
                                FloatingDotManager.setTemporarilyHidden(false)
                                Toast.makeText(
                                    this@QuickAccessibilityService,
                                    "স্ক্রিনশট নেওয়া যায়নি, আবার চেষ্টা করুন",
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@post
                            }

                            when (mode) {
                                ActionMode.GOOGLE_LENS -> {
                                    val launched = GoogleLensBridge.launchGoogleLensWithBitmap(
                                        context = this@QuickAccessibilityService,
                                        bitmap = finalBmp,
                                        onFallbackToBuiltIn = {
                                            openBuiltInOverlay(finalBmp, supplements, statusBarCutoffY)
                                        }
                                    )
                                    if (launched) {
                                        if (!finalBmp.isRecycled) finalBmp.recycle()
                                        FloatingDotManager.setTemporarilyHidden(false)
                                    }
                                }

                                ActionMode.BUILTIN_OVERLAY -> {
                                    openBuiltInOverlay(finalBmp, supplements, statusBarCutoffY)
                                }
                            }
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        mainHandler.post {
                            FloatingDotManager.setTemporarilyHidden(false)
                            Toast.makeText(
                                this@QuickAccessibilityService,
                                "স্ক্রিনশট নেওয়া যায়নি (কোড: $errorCode)",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            )
        } catch (_: Throwable) {
            FloatingDotManager.setTemporarilyHidden(false)
            Toast.makeText(this, "স্ক্রিনশট অনুমোদন পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openBuiltInOverlay(
        bitmap: Bitmap,
        supplements: List<SupplementalTextNode>,
        statusBarCutoffY: Float
    ) {
        activeOverlay?.dismiss()
        val controller = TranslateOverlayController(
            context = this,
            useAccessibilityOverlay = true,
            onClosed = {
                activeOverlay = null
                FloatingDotManager.setTemporarilyHidden(false)
            }
        )
        activeOverlay = controller
        controller.showAndScan(
            bitmap = bitmap,
            supplements = supplements,
            statusBarCutoffY = statusBarCutoffY
        )
    }

    private fun getStatusBarHeightPx(): Int {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId) else (28 * resources.displayMetrics.density).toInt()
    }
}
