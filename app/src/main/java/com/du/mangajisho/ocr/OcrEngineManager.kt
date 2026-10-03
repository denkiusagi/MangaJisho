package com.du.mangajisho.ocr

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Owns both OCR engines and routes recognition to the user-selected one.
 * The selection is persisted in [PREFS_NAME] under [KEY_OCR_ENGINE].
 *
 * Optionally runs PP-OCRv5 line detection first ([TextDetector]): when enabled,
 * the crop is split into individual text lines and each line is sent to the
 * active engine separately. Google Lens has its own opt-in toggle because it
 * already detects lines itself.
 */
class OcrEngineManager(
    context: Context,
    private val prefs: SharedPreferences
) {
    private val appContext = context.applicationContext

    val mangaEngine: MangaOcrEngine by lazy { MangaOcrEngine(appContext) }
    val baberuEngine: BaberuOcrEngine by lazy { BaberuOcrEngine(appContext) }
    val lensEngine: LensOcrEngine by lazy { LensOcrEngine() }
    val textDetector: TextDetector by lazy { TextDetector(appContext) }

    private val _selected = MutableStateFlow(selectedId())
    val selected: StateFlow<String> = _selected.asStateFlow()

    fun engines(): List<OcrEngine> = listOf(mangaEngine, baberuEngine, lensEngine)

    fun engineById(id: String): OcrEngine = when (id) {
        ENGINE_BABERU -> baberuEngine
        ENGINE_LENS -> lensEngine
        else -> mangaEngine
    }

    fun activeEngine(): OcrEngine = engineById(_selected.value)

    fun setSelected(id: String) {
        val normalized = when (id) {
            ENGINE_BABERU -> ENGINE_BABERU
            ENGINE_LENS -> ENGINE_LENS
            else -> ENGINE_MANGA
        }
        prefs.edit().putString(KEY_OCR_ENGINE, normalized).apply()
        _selected.value = normalized
    }

    /** True once the detection model is loaded (for Settings status). */
    fun isTextDetectorReady(): Boolean = textDetector.isReady

    /** Loads the detection model in the background (Settings warm-up). */
    suspend fun ensureTextDetectorReady() {
        textDetector.ensureInitialized()
    }

    /** Text detection is enabled globally, and for Lens only if its opt-in is on. */
    fun usesTextDetection(engineId: String = activeEngine().id): Boolean {
        if (!prefs.getBoolean(KEY_TEXT_DETECTION_ENABLED, false)) return false
        if (engineId == ENGINE_LENS && !prefs.getBoolean(KEY_TEXT_DETECTION_LENS, false)) return false
        return true
    }

    suspend fun recognizeText(image: Bitmap): OcrResult {
        val engine = activeEngine()
        // Debug/testing aid: persist the exact image handed to the engine when
        // the Debug setting is enabled.
        if (prefs.getBoolean(KEY_OCR_DEBUG_CAPTURE, false)) {
            withContext(Dispatchers.IO) { OcrDebugCapture.saveBitmap(appContext, image, engine.id) }
        }
        if (usesTextDetection(engine.id)) {
            return recognizeLineByLine(engine, image)
        }
        return resultOf(engine, engine.recognizeText(image))
    }

    /** Wraps a raw engine string, attributing an empty result to [engine]. */
    private fun resultOf(engine: OcrEngine, text: String): OcrResult {
        val stitched = stitchOcrLines(text)
        return if (stitched.isBlank()) {
            OcrResult.EngineEmpty(engine.displayName)
        } else {
            OcrResult.Success(stitched)
        }
    }

    /**
     * Splits [image] into detected text lines and recognizes each separately,
     * joining the results with newlines. If the detector found no lines at all,
     * reports [OcrResult.DetectionEmpty] instead of guessing at the whole image
     * (which is what produced gibberish on non-text selections). A detection
     * failure (e.g. the model couldn't load) still falls back to whole-image
     * recognition.
     */
    private suspend fun recognizeLineByLine(engine: OcrEngine, image: Bitmap): OcrResult {
        val lines = runCatching { textDetector.detect(image) }.getOrElse {
            Log.w(TAG, "Text detection failed; falling back to whole-image OCR", it)
            return resultOf(engine, engine.recognizeText(image))
        }
        if (lines.isEmpty()) {
            Log.i(TAG, "Text detection found no lines")
            return OcrResult.DetectionEmpty
        }
        Log.i(TAG, "Text detection: ${lines.size} line(s) via PP-OCRv5")

        val debugCrops = prefs.getBoolean(KEY_DEBUG_DETECTION_CROPS, false)
        val sb = StringBuilder()
        for (rect in lines) {
            val crop = cropLine(image, rect)
            if (debugCrops) {
                withContext(Dispatchers.IO) { OcrDebugCapture.saveBitmap(appContext, crop, "det_${engine.id}") }
            }
            val text = runCatching { engine.recognizeText(crop) }.getOrElse {
                Log.w(TAG, "Line OCR failed at $rect", it)
                null
            }
            crop.recycle()
            if (!text.isNullOrBlank()) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(text)
            }
        }
        // Detector found lines but the engine returned nothing for any of them.
        // Otherwise stitch the per-line results (no space unless punctuation).
        return resultOf(engine, sb.toString())
    }

    /**
     * Crops [rect] from [source] with a small white border so glyph edges
     * survive. The crop is handed to the engine as-is: manga-ocr letterboxes
     * internally, and Baberu OCR is trained on stretched crops (its reference
     * `resize((224,224))`), so square-padding here actually made Baberu worse
     * when measured on real line crops.
     */
    private fun cropLine(source: Bitmap, rect: Rect, padding: Int = LINE_PADDING): Bitmap {
        val left = (rect.left - padding).coerceAtLeast(0)
        val top = (rect.top - padding).coerceAtLeast(0)
        val right = (rect.right + padding).coerceAtMost(source.width)
        val bottom = (rect.bottom + padding).coerceAtMost(source.height)
        val w = (right - left).coerceAtLeast(1)
        val h = (bottom - top).coerceAtLeast(1)
        val out = Bitmap.createBitmap(w + padding * 2, h + padding * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(
            source,
            Rect(left, top, right, bottom),
            Rect(padding, padding, padding + w, padding + h),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        return out
    }

    private fun selectedId(): String =
        prefs.getString(KEY_OCR_ENGINE, ENGINE_MANGA) ?: ENGINE_MANGA

    companion object {
        private const val TAG = "OcrEngineManager"
        private const val LINE_PADDING = 4

        const val PREFS_NAME = "mangajisho_prefs"
        const val KEY_OCR_ENGINE = "ocr_engine"
        /** Debug: save every OCR crop to Pictures/MangaJishoDebug. */
        const val KEY_OCR_DEBUG_CAPTURE = "ocr_debug_capture"
        /** Debug: save each text-detection line crop to Pictures/MangaJishoDebug. */
        const val KEY_DEBUG_DETECTION_CROPS = "debug_detection_crops"
        /** Run PP-OCRv5 line detection before recognition. */
        const val KEY_TEXT_DETECTION_ENABLED = "ocr_detect_lines"
        /** Also run detection for Google Lens (off by default; Lens detects lines itself). */
        const val KEY_TEXT_DETECTION_LENS = "ocr_detect_lines_lens"
        const val ENGINE_MANGA = "manga_ocr"
        const val ENGINE_BABERU = "baberu"
        const val ENGINE_LENS = "lens"
    }
}

/**
 * Testing aid: writes every OCR crop to `Pictures/MangaJishoDebug` so the exact
 * image handed to the OCR engine can be inspected against a reference OCR app
 * (e.g. Google Lens). Enabled from Settings → Debug.
 */
internal object OcrDebugCapture {
    private const val TAG = "OcrDebugCapture"
    private const val ALBUM = "MangaJishoDebug"

    fun saveBitmap(context: Context, bitmap: Bitmap, label: String) {
        val name = "mj_ocr_${label}_${bitmap.width}x${bitmap.height}_${stamp()}.png"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/" + ALBUM
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri == null) {
                    Log.w(TAG, "Could not create MediaStore entry for $name")
                    return
                }
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                    ALBUM
                ).apply { mkdirs() }
                FileOutputStream(File(dir, name)).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
            Log.i(TAG, "Saved OCR debug image: $name")
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to save OCR debug image", t)
        }
    }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
}
