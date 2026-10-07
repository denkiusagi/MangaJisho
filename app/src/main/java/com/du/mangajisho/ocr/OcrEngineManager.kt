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
 * Owns all OCR engines and routes recognition to the user-selected one.
 * The selection is persisted in [PREFS_NAME] under [KEY_OCR_ENGINE].
 *
 * Optionally runs line detection first ([TextDetector]): when enabled, the crop
 * is split into individual text lines and each line is sent to the active engine
 * separately. The detector is itself selectable (PP-OCRv5 or PP-OCRv6 Manga).
 * Google Lens has its own opt-in toggle because it already detects lines itself,
 * and PP-OCRv6 Manga is a det+rec pipeline that always detects its own lines.
 */
class OcrEngineManager(
    context: Context,
    private val prefs: SharedPreferences,
    private val furiganaDictionary: FuriganaDictionary? = null
) {
    private val appContext = context.applicationContext

    val mangaEngine: MangaOcrEngine by lazy { MangaOcrEngine(appContext) }
    val baberuEngine: BaberuOcrEngine by lazy { BaberuOcrEngine(appContext) }
    val ppocrv6Engine: Ppocrv6MangaOcrEngine by lazy { Ppocrv6MangaOcrEngine(appContext) }
    val lensEngine: LensOcrEngine by lazy { LensOcrEngine() }

    private val ppocrv5Detector: DbTextDetector by lazy {
        DbTextDetector(appContext, DbDetectors.PPOCR_V5)
    }
    private val ppocrv6MangaDetector: DbTextDetector by lazy {
        DbTextDetector(appContext, DbDetectors.PPOCR_V6_MANGA)
    }

    private val _selected = MutableStateFlow(selectedId())
    val selected: StateFlow<String> = _selected.asStateFlow()

    fun engines(): List<OcrEngine> = listOf(mangaEngine, baberuEngine, ppocrv6Engine, lensEngine)

    fun engineById(id: String): OcrEngine = when (id) {
        ENGINE_BABERU -> baberuEngine
        ENGINE_PPOCRV6 -> ppocrv6Engine
        ENGINE_LENS -> lensEngine
        else -> mangaEngine
    }

    fun activeEngine(): OcrEngine = engineById(_selected.value)

    fun setSelected(id: String) {
        val normalized = when (id) {
            ENGINE_BABERU -> ENGINE_BABERU
            ENGINE_PPOCRV6 -> ENGINE_PPOCRV6
            ENGINE_LENS -> ENGINE_LENS
            else -> ENGINE_MANGA
        }
        prefs.edit().putString(KEY_OCR_ENGINE, normalized).apply()
        _selected.value = normalized
    }

    /** All available line detectors. */
    fun detectors(): List<TextDetector> = listOf(ppocrv5Detector, ppocrv6MangaDetector)

    fun detectorById(id: String): TextDetector = when (id) {
        DETECTOR_PPOCRV6_MANGA -> ppocrv6MangaDetector
        else -> ppocrv5Detector
    }

    /** The detector selected in Settings → OCR. */
    fun activeDetector(): TextDetector = detectorById(detectorId())

    /** Persists the detector choice. */
    fun setDetector(id: String) {
        val normalized = when (id) {
            DETECTOR_PPOCRV6_MANGA -> DETECTOR_PPOCRV6_MANGA
            else -> DETECTOR_PPOCRV5
        }
        prefs.edit().putString(KEY_TEXT_DETECTOR, normalized).apply()
    }

    private fun detectorId(): String =
        prefs.getString(KEY_TEXT_DETECTOR, DETECTOR_PPOCRV5) ?: DETECTOR_PPOCRV5

    /** True once the active detection model is loaded (for Settings status). */
    fun isTextDetectorReady(): Boolean = activeDetector().isReady

    /** True once [id]'s detection model is loaded. */
    fun isDetectorReady(id: String): Boolean = detectorById(id).isReady

    /** Loads the active detection model in the background (Settings warm-up). */
    suspend fun ensureTextDetectorReady() {
        activeDetector().ensureInitialized()
    }

    /** Loads [id]'s detection model in the background (Settings warm-up). */
    suspend fun ensureDetectorReady(id: String) {
        detectorById(id).ensureInitialized()
    }

    /** Text detection is enabled globally, and for Lens only if its opt-in is on. */
    fun usesTextDetection(engineId: String = activeEngine().id): Boolean {
        // PP-OCRv6 manga is itself a det+rec pipeline and detects its own lines.
        if (engineId == ENGINE_PPOCRV6) return false
        if (!prefs.getBoolean(KEY_TEXT_DETECTION_ENABLED, false)) return false
        if (engineId == ENGINE_LENS && !prefs.getBoolean(KEY_TEXT_DETECTION_LENS, false)) return false
        return true
    }

    /** Furigana (ruby) cleanup is enabled (Settings → OCR). */
    fun isFuriganaCleanupEnabled(): Boolean = prefs.getBoolean(KEY_FURIGANA_CLEANUP, true)

    suspend fun recognizeText(image: Bitmap): OcrResult {
        val engine = activeEngine()
        // Debug/testing aid: persist the exact image handed to the engine when
        // the Debug setting is enabled.
        if (prefs.getBoolean(KEY_OCR_DEBUG_CAPTURE, false)) {
            withContext(Dispatchers.IO) { OcrDebugCapture.saveBitmap(appContext, image, engine.id) }
        }
        val lines = recognizeLines(engine, image)
        if (lines == null) {
            // Whole-image engine (or detection disabled): no line geometry, so
            // furigana cannot be re-associated.
            return resultOf(engine, engine.recognizeText(image))
        }
        if (lines.isEmpty()) {
            Log.i(TAG, "Text detection found no lines")
            return OcrResult.DetectionEmpty
        }
        if (isFuriganaCleanupEnabled()) {
            val pagePortrait = image.height >= image.width
            val vertical = DbPostProcess.isVerticalOrientation(
                lines.map { it.box.toDbBox() }, pagePortrait
            )
            val cleaned = runCatching {
                FuriganaCleanup.clean(lines, pagePortrait, vertical, furiganaDictionary)
            }.getOrElse {
                Log.w(TAG, "Furigana cleanup failed; using raw text", it)
                null
            }
            if (!cleaned.isNullOrBlank()) return OcrResult.Success(cleaned)
        }
        return resultOf(engine, lines.joinToString("\n") { it.text })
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
     * Recognizes [image] as individual lines with their boxes, using the shared
     * detector when "Detect text lines first" is on or the engine's own
     * detection otherwise. Returns null when neither applies (whole-image
     * engine), so the caller falls back to [OcrEngine.recognizeText].
     *
     * A detection failure (e.g. the model couldn't load) falls back to
     * whole-image recognition (null); an empty detection result is an empty list.
     */
    private suspend fun recognizeLines(engine: OcrEngine, image: Bitmap): List<OcrLine>? {
        if (!usesTextDetection(engine.id)) return engine.recognizeLines(image)

        val detector = activeDetector()
        val boxes = runCatching { detector.detect(image) }.getOrElse {
            Log.w(TAG, "Text detection failed; falling back to whole-image OCR", it)
            return null
        }
        if (boxes.isEmpty()) return emptyList()
        Log.i(TAG, "Text detection: ${boxes.size} line(s) via ${detector.displayName}")

        val debugCrops = prefs.getBoolean(KEY_DEBUG_DETECTION_CROPS, false)
        val lines = ArrayList<OcrLine>(boxes.size)
        for (rect in boxes) {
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
                lines.add(OcrLine(OcrBox(rect.left, rect.top, rect.right, rect.bottom), text))
            }
        }
        return lines
    }

    private fun OcrBox.toDbBox(): DbPostProcess.Box =
        DbPostProcess.Box(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), 1f)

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
        /** Run line detection before recognition. */
        const val KEY_TEXT_DETECTION_ENABLED = "ocr_detect_lines"
        /** Which line detector to use (see [DbDetectors]). */
        const val KEY_TEXT_DETECTOR = "ocr_text_detector"
        /** Also run detection for Google Lens (off by default; Lens detects lines itself). */
        const val KEY_TEXT_DETECTION_LENS = "ocr_detect_lines_lens"
        /** Post-OCR furigana (ruby) cleanup: re-associate ruby as `(reading)word`. */
        const val KEY_FURIGANA_CLEANUP = "ocr_furigana_cleanup"
        const val DETECTOR_PPOCRV5 = "ppocrv5"
        const val DETECTOR_PPOCRV6_MANGA = "ppocrv6_manga"
        const val ENGINE_MANGA = "manga_ocr"
        const val ENGINE_BABERU = "baberu"
        const val ENGINE_PPOCRV6 = "ppocrv6_manga"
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
