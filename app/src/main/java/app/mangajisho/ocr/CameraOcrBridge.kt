package app.mangajisho.ocr

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hands a full-screen capture from the OCR overlay (the selection picker's
 * full-screenshot button or a double-tap) to the Camera OCR view, and asks
 * the app to foreground itself on the OCR tab.
 *
 * The two ends live on opposite sides of the activity boundary — the overlay
 * is hosted by the accessibility service, the Camera OCR view by
 * [app.mangajisho.MainActivity] — so a plain shared object carrying
 * one-shot [StateFlow]s is the whole transport: the service posts (never
 * null), the collectors consume (reset to null / false on receipt), so a
 * late collector never replays a stale frame.
 */
object CameraOcrBridge {

    private val _openRequest = MutableStateFlow(false)

    /** True once: the OCR tab should come to the front. Consumed by MainScreen. */
    val openRequest: StateFlow<Boolean> = _openRequest.asStateFlow()

    private val _pendingFrame = MutableStateFlow<Bitmap?>(null)

    /** The captured frame, consumed by [app.mangajisho.ui.ocr.OcrScanViewModel]. */
    val pendingFrame: StateFlow<Bitmap?> = _pendingFrame.asStateFlow()

    /** Service side: hand over a full-screen frame and request the OCR tab. */
    fun postFullScreenshot(frame: Bitmap) {
        _openRequest.value = true
        _pendingFrame.value = frame
    }

    fun consumeOpenRequest() {
        _openRequest.value = false
    }

    /** Activity side: take the frame (at most once). */
    fun consumeFrame(): Bitmap? = _pendingFrame.value.also { _pendingFrame.value = null }
}
