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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What the OCR tab shows. [Recognizing]/[Reading] carry the stage bitmap. */
sealed interface OcrStage {
    data object Idle : OcrStage

    /** Live camera view; the shutter hands its still to [OcrScanViewModel.startReading]. */
    data object Camera : OcrStage

    /**
     * OCR running on [bitmap]. [rotationDelta] is the angle the photo was
     * framed at (the preview's apparent rotation when the display is
     * rotation-locked): the stage shows the still settling from that angle
     * into its final upright orientation.
     */
    data class Recognizing(val bitmap: Bitmap, val rotationDelta: Int) : OcrStage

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

    /** Invalidates late gallery/OCR results when the user closes or replaces an image. */
    private var requestGeneration = 0L

    /** Only recognition uses this job; gallery decode results are generation-checked. */
    private var recognitionJob: Job? = null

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
        beginRequest()
        _stage.value = OcrStage.Camera
    }

    /** A picked gallery image: decode it off the main thread, then run OCR. */
    fun startFromUri(uri: Uri) {
        val request = beginRequest()
        viewModelScope.launch {
            var bitmap: Bitmap? = null
            try {
                bitmap = decodeGalleryBitmap(getApplication(), uri)
                if (!isCurrent(request)) return@launch
                val decoded = bitmap
                bitmap = null // ownership moves to recognition or is recycled below
                if (decoded == null) {
                    toast("Could not read that image", request)
                } else {
                    // Picked images were already framed as displayed: no settle angle.
                    startRecognition(request, decoded, 0)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrent(request)) {
                    Log.w(TAG, "Gallery decode failed", e)
                    toast("Could not read that image", request)
                }
            } finally {
                bitmap?.recycle()
            }
        }
    }

    /**
     * Camera still (or picked image) in: run OCR and move to [OcrStage.Reading].
     * [rotationDelta] (camera only) is the framing angle the preview showed,
     * so the recognizing stage can animate the still settling upright.
     */
    fun startReading(bitmap: Bitmap, rotationDelta: Int) {
        startRecognition(beginRequest(bitmap), bitmap, rotationDelta)
    }

    /**
     * A full-screen frame from the OCR overlay: downscale to the same side
     * cap the gallery decoder applies (the screen is taller than it), then
     * the same pipeline as any picked image.
     */
    private fun startFromFullScreenshot(frame: Bitmap) {
        var owned: Bitmap? = frame
        try {
            val maxSide = maxOf(frame.width, frame.height)
            if (maxSide > MAX_DECODE_SIDE) {
                val scale = MAX_DECODE_SIDE.toFloat() / maxSide
                val scaled = Bitmap.createBitmap(
                    frame, 0, 0, frame.width, frame.height,
                    android.graphics.Matrix().apply { postScale(scale, scale) }, true
                )
                if (scaled !== frame) {
                    frame.recycle()
                    owned = scaled
                }
            }
            val bitmap = owned ?: return
            startReading(bitmap, 0)
            owned = null // recognition now owns the pixels
        } finally {
            owned?.recycle()
        }
    }

    /** The user closed the current flow: cancel recognition and discard late results. */
    fun close() {
        beginRequest()
    }

    private fun beginRequest(preserve: Bitmap? = null): Long {
        requestGeneration++
        recognitionJob?.cancel()
        recognitionJob = null
        val old = _stage.value
        if (old is OcrStage.Reading && old.bitmap !== preserve) {
            old.bitmap.recycle()
        }
        _stage.value = OcrStage.Idle
        return requestGeneration
    }

    private fun isCurrent(request: Long): Boolean = request == requestGeneration

    private fun startRecognition(request: Long, bitmap: Bitmap, rotationDelta: Int) {
        if (!isCurrent(request)) {
            bitmap.recycle()
            return
        }
        val lease = BitmapLease(bitmap)
        _stage.value = OcrStage.Recognizing(bitmap, rotationDelta)

        // LAZY makes the job available to cancellation/completion callbacks
        // before any engine work can finish inline.
        lateinit var job: Job
        job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = runOcr(bitmap, request)
                if (isCurrent(request)) {
                    if (result is OcrStage.Reading) lease.transferToStage()
                    _stage.value = result
                }
            } finally {
                if (isCurrent(request) && _stage.value is OcrStage.Recognizing) {
                    _stage.value = OcrStage.Idle
                }
                lease.recycleUnlessTransferred()
                if (recognitionJob === job) recognitionJob = null
            }
        }
        recognitionJob = job
        job.invokeOnCompletion { lease.recycleUnlessTransferred() }
        job.start()
    }

    private suspend fun runOcr(bitmap: Bitmap, request: Long): OcrStage = try {
        when (val result = engineManager.recognizeText(bitmap)) {
            is OcrResult.Success ->
                OcrStage.Reading(bitmap, blocksForStage(result, bitmap))
            is OcrResult.DetectionEmpty -> {
                toast("No text detected in the image", request)
                OcrStage.Idle
            }
            is OcrResult.EngineEmpty -> {
                toast("${result.engineName} found no text", request)
                OcrStage.Idle
            }
        }
    } catch (e: ModelsMissingException) {
        toast(
            "Download the ${e.packTitle} model " +
                "(${ModelRepository.formatBytes(e.sizeBytes)}) in Settings → OCR",
            request
        )
        OcrStage.Idle
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "OCR failed", e)
        toast("OCR failed: ${e.message ?: "unknown error"}", request)
        OcrStage.Idle
    }

    private fun toast(text: String, request: Long) {
        if (isCurrent(request)) _message.value = text
    }

    override fun onCleared() {
        beginRequest()
        super.onCleared()
    }

    /** Owns a bitmap until OCR finishes, then transfers it to the Reading stage. */
    private class BitmapLease(private val bitmap: Bitmap) {
        private var transferred = false
        private var recycled = false

        @Synchronized
        fun transferToStage() {
            if (!recycled) transferred = true
        }

        @Synchronized
        fun recycleUnlessTransferred() {
            if (!transferred && !recycled) {
                recycled = true
                bitmap.recycle()
            }
        }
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
