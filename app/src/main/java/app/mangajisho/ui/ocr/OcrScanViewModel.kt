package app.mangajisho.ui.ocr

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.mangajisho.MangaJishoApp
import app.mangajisho.ocr.CameraOcrBridge
import app.mangajisho.ocr.OcrBlock
import app.mangajisho.ocr.OcrBox
import app.mangajisho.ocr.OcrResult
import app.mangajisho.ocr.models.ModelRepository
import app.mangajisho.ocr.models.ModelsMissingException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the OCR tab shows. [Recognizing]/[Reading] carry the stage bitmap. */
sealed interface OcrStage {
    data object Idle : OcrStage

    /** Live camera view; the shutter hands its still to [OcrScanViewModel.startReading]. */
    data object Camera : OcrStage

    /** OCR running on [bitmap]. */
    data class Recognizing(val bitmap: Bitmap) : OcrStage

    /** Blocks detected and recognized; waiting for the user to pick one. */
    data class Reading(val bitmap: Bitmap, val blocks: List<OcrBlock>) : OcrStage
}

/**
 * Stage machine for the OCR tab's photo flow, held in a ViewModel so the
 * captured image and its blocks **outlive the tab**: the user taps a balloon,
 * reads it in the Dictionary tab (or the popup), and comes back to the same
 * image to tap the next one. Only an explicit close (the stage's X) or the
 * process leaving memory clears it.
 *
 * The OCR runs on the Main scope on purpose: the engines shift the heavy work
 * to `Dispatchers.Default` internally, while stage updates and toasts must be
 * main-thread.
 */
class OcrScanViewModel(app: Application) : AndroidViewModel(app) {

    private val engineManager = (app as MangaJishoApp).ocrEngineManager

    private val _stage = MutableStateFlow<OcrStage>(OcrStage.Idle)
    val stage: StateFlow<OcrStage> = _stage.asStateFlow()

    /** One-shot feedback (toast text); the screen shows and clears it. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        // Full-screen frames from the OCR overlay (full-screenshot button /
        // double-tap) land here through [CameraOcrBridge], whether the VM is
        // created fresh by the tab switch or already alive from a previous
        // image. Collecting (not reading) keeps later captures working.
        viewModelScope.launch {
            CameraOcrBridge.pendingFrame.collect { frame ->
                if (frame != null) {
                    CameraOcrBridge.consumeFrame()
                    startFromFullScreenshot(frame)
                }
            }
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    /** Switch to the live camera view. */
    fun openCamera() {
        _stage.value = OcrStage.Camera
    }

    /** A picked gallery image: decode it off the main thread, then run OCR. */
    fun startFromUri(uri: Uri) {
        viewModelScope.launch {
            val bitmap = decodeGalleryBitmap(getApplication(), uri)
            if (bitmap == null) {
                toast("Could not read that image")
            } else {
                startReading(bitmap)
            }
        }
    }

    /** Camera still (or picked image) in: run OCR and move to [OcrStage.Reading]. */
    fun startReading(bitmap: Bitmap) {
        // An earlier stage's bitmap is replaced; release its pixels now.
        (_stage.value as? OcrStage.Reading)?.bitmap?.recycle()
        _stage.value = OcrStage.Recognizing(bitmap)
        viewModelScope.launch {
            _stage.value = runOcr(bitmap)
        }
    }

    /**
     * A full-screen frame from the OCR overlay: downscale to the same side
     * cap the gallery decoder applies (the screen is taller than it), then
     * the same pipeline as any picked image.
     */
    private fun startFromFullScreenshot(frame: Bitmap) {
        val maxSide = maxOf(frame.width, frame.height)
        val bitmap = if (maxSide > MAX_DECODE_SIDE) {
            val scale = MAX_DECODE_SIDE.toFloat() / maxSide
            val scaled = Bitmap.createBitmap(
                frame, 0, 0, frame.width, frame.height,
                android.graphics.Matrix().apply { postScale(scale, scale) }, true
            )
            if (scaled !== frame) frame.recycle()
            scaled
        } else {
            frame
        }
        startReading(bitmap)
    }

    /** The user closed the reading stage: drop the image and results. */
    fun close() {
        (_stage.value as? OcrStage.Reading)?.bitmap?.recycle()
        _stage.value = OcrStage.Idle
    }

    private suspend fun runOcr(bitmap: Bitmap): OcrStage = try {
        when (val result = engineManager.recognizeText(bitmap)) {
            is OcrResult.Success ->
                OcrStage.Reading(bitmap, blocksForStage(result, bitmap))
            is OcrResult.DetectionEmpty -> {
                bitmap.recycle()
                toast("No text detected in the image")
                OcrStage.Idle
            }
            is OcrResult.EngineEmpty -> {
                bitmap.recycle()
                toast("${result.engineName} found no text")
                OcrStage.Idle
            }
        }
    } catch (e: ModelsMissingException) {
        toast(
            "Download the ${e.packTitle} model " +
                "(${ModelRepository.formatBytes(e.sizeBytes)}) in Settings → OCR"
        )
        OcrStage.Idle
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "OCR failed", e)
        toast("OCR failed: ${e.message ?: "unknown error"}")
        OcrStage.Idle
    }

    private fun toast(text: String) {
        _message.value = text
    }

    private companion object {
        const val TAG = "OcrScanViewModel"
    }
}

/**
 * Blocks to show for a successful run. With no line geometry (detection off /
 * whole-image engine) the whole image becomes the one unit, so a tap anywhere
 * reads it — same content as the popup would have shown.
 */
internal fun blocksForStage(result: OcrResult.Success, bitmap: Bitmap): List<OcrBlock> =
    result.blocks.ifEmpty {
        listOf(
            OcrBlock(
                box = OcrBox(0, 0, bitmap.width, bitmap.height),
                lines = emptyList(),
                text = result.text,
                furigana = result.furigana
            )
        )
    }
