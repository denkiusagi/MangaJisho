package com.du.mangajisho.ui.search

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.du.mangajisho.overlay.SelectionOverlayView
import com.du.mangajisho.overlay.SideTabAccessibilityService
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Time allowed for the accessibility side tab and the selection overlay to
 * leave the display before an in-app capture, so neither appears in the shot.
 */
const val SCREENSHOT_HIDE_SETTLE_MS = 150L

/**
 * Full-screen region picker for Anki `{screenshot}` adds from the in-app
 * dictionary page: the exact [SelectionOverlayView] the OCR flow uses,
 * hosted in-app instead of in the accessibility overlay window.
 */
@Composable
fun AnkiScreenshotOverlay(
    onConfirm: (Rect) -> Unit,
    onCancel: () -> Unit,
    onFullScreenshot: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latestConfirm = rememberUpdatedState(onConfirm)
    val latestCancel = rememberUpdatedState(onCancel)
    val latestFull = rememberUpdatedState(onFullScreenshot)
    Box(modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                SelectionOverlayView(ctx).apply {
                    val prefs = ctx.getSharedPreferences(
                        SideTabAccessibilityService.PREFS_NAME,
                        Context.MODE_PRIVATE
                    )
                    showConfirmButton = prefs.getBoolean(
                        SideTabAccessibilityService.KEY_SELECTION_SHOW_CONFIRM, true
                    )
                    tapOutsideToClose = prefs.getBoolean(
                        SideTabAccessibilityService.KEY_SELECTION_TAP_OUTSIDE_CLOSE, false
                    )
                    showFullScreenshotButton = true
                }
            },
            update = { view ->
                view.onCancel = { latestCancel.value() }
                view.onConfirm = { latestConfirm.value(it) }
                view.onFullScreenshot = { latestFull.value() }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Captures [rect] (overlay-view coordinates, clamped to the window) from the
 * activity window. The caller must hide the overlay first and wait a frame so
 * the selection UI never appears in the shot. Null when the region is empty
 * or the copy fails.
 */
suspend fun captureWindowRegion(activity: Activity, rect: Rect): Bitmap? =
    suspendCancellableCoroutine { cont ->
        try {
            val decor = activity.window.decorView
            val winW = decor.width
            val winH = decor.height
            if (winW <= 0 || winH <= 0) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            val clamped = Rect(
                rect.left.coerceIn(0, winW - 1),
                rect.top.coerceIn(0, winH - 1),
                rect.right.coerceIn(1, winW),
                rect.bottom.coerceIn(1, winH)
            )
            if (clamped.width() <= 0 || clamped.height() <= 0) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            val bitmap = Bitmap.createBitmap(clamped.width(), clamped.height(), Bitmap.Config.ARGB_8888)
            PixelCopy.request(
                activity.window,
                clamped,
                bitmap,
                { result ->
                    if (result == PixelCopy.SUCCESS) {
                        cont.resume(bitmap)
                    } else {
                        runCatching { bitmap.recycle() }
                        cont.resume(null)
                    }
                },
                Handler(Looper.getMainLooper())
            )
        } catch (_: Exception) {
            if (!cont.isCompleted) cont.resume(null)
        }
    }

/** Current activity for [captureWindowRegion], or null outside one. */
@Composable
fun rememberActivity(): Activity? =
    LocalContext.current as? Activity
