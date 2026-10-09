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
import com.du.mangajisho.ocr.models.ModelCatalogue
import com.du.mangajisho.ocr.models.ModelsMissingException
import com.du.mangajisho.ocr.models.ModelRepository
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
 *
 * Only engines that cannot detect lines themselves use it: PP-OCRv6 Manga is a
 * det+rec pipeline, and Google Lens returns per-line geometry in its response,
 * so neither ever loads a detector — see [usesTextDetection].
 */
class OcrEngineManager(
    context: Context,
    private val prefs: SharedPreferences,
    private val furiganaDictionary: FuriganaDictionary? = null,
    /** Shared with the engines so models are resolved/downloaded exactly once. */
    val modelRepository: ModelRepository = ModelRepository(context)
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

    /**
     * The selected line detector, [DETECTOR_NONE] when detection is off.
     *
     * Exposed as a [StateFlow] so the settings screen follows changes made
     * outside it — notably the repair performed after a model is deleted. A local
     * `var` mirror went stale and left the picker pointing at a deleted model,
     * which is the same class of bug as a button that does nothing.
     */
    private val _detector = MutableStateFlow(detectorId())
    val detector: StateFlow<String> = _detector.asStateFlow()

    fun detectorById(id: String): TextDetector = when (id) {
        DETECTOR_PPOCRV6_MANGA -> ppocrv6MangaDetector
        else -> ppocrv5Detector
    }

    /** The detector selected in Settings → OCR ([DETECTOR_NONE] when off). */
    fun activeDetector(): TextDetector = detectorById(detectorId())

    /**
     * Persists the detector choice. [DETECTOR_NONE] turns detection off; any real
     * detector turns it on. Detection stays a derived concept rather than its own
     * toggle, so the old `KEY_TEXT_DETECTION_ENABLED` pref remains the single
     * source of truth and existing installs need no migration.
     */
    fun setDetector(id: String) {
        if (id == DETECTOR_NONE) {
            prefs.edit().putBoolean(KEY_TEXT_DETECTION_ENABLED, false).apply()
        } else {
            prefs.edit()
                .putBoolean(KEY_TEXT_DETECTION_ENABLED, true)
                .putString(KEY_TEXT_DETECTOR, id)
                .apply()
        }
        _detector.value = detectorId()
    }

    private fun detectorId(): String =
        if (!prefs.getBoolean(KEY_TEXT_DETECTION_ENABLED, false)) {
            DETECTOR_NONE
        } else {
            prefs.getString(KEY_TEXT_DETECTOR, DETECTOR_PPOCRV5) ?: DETECTOR_PPOCRV5
        }

    // ------------------------------------------------------------------
    // Keeping a usable configuration after a model is deleted
    // ------------------------------------------------------------------

    /** True when [id]'s engine can run right now (weights present, or cloud). */
    fun isEngineAvailable(id: String): Boolean {
        val pack = ModelCatalogue.pack(id) ?: return true
        return modelRepository.isPackInstalled(pack)
    }

    /** True when [id]'s detector can run right now. */
    fun isDetectorAvailable(id: String): Boolean {
        val pack = ModelCatalogue.pack(id) ?: return false
        return modelRepository.isPackInstalled(pack)
    }

    /** Engine ids that can run now, in [engines]' order. */
    fun availableEngineIds(): List<String> =
        engines().map { it.id }.filter { isEngineAvailable(it) }

    /** What [reconcileAfterModelChange] changed, so the UI can refresh itself. */
    data class SelectionFix(
        /** The engine now selected, if it changed. */
        val engineId: String? = null,
        /** The detector now selected, if it changed ([DETECTOR_NONE] turns it off). */
        val detectorId: String? = null,
        /** True when recognition fell back to the cloud engine. */
        val fellBackToCloud: Boolean = false
    ) {
        val changed: Boolean get() = engineId != null || detectorId != null
    }

    /**
     * Repairs the OCR configuration after a model pack is deleted, so the app is
     * never left pointing at a model that cannot run.
     *
     * Engine: keep the current one if it survived, else the **recommended** engine
     * (PP-OCRv6 Manga), else any other installed engine, else Google Lens.
     *
     * Detector: keep the current one if it survived, else the **recommended**
     * detector, else **None**. It deliberately does *not* silently substitute a
     * different detector — picking "None" is the honest, predictable result when
     * the model you chose is gone.
     *
     * With nothing downloaded at all this ends up as recognition on Google Lens
     * and detection off, which is the only configuration that can still work.
     */
    fun reconcileAfterModelChange(): SelectionFix {
        val availableEngines = availableEngineIds()

        var engineId: String? = null
        val chosen = chooseEngineAfterRemoval(_selected.value, availableEngines.toSet())
        if (chosen != _selected.value) {
            setSelected(chosen)
            engineId = chosen
        }

        var detectorId: String? = null
        val chosenDetector = chooseDetectorAfterRemoval(detectorId(), ::isDetectorAvailable)
        if (chosenDetector != detectorId()) {
            setDetector(chosenDetector)
            detectorId = chosenDetector
        }

        return SelectionFix(
            engineId = engineId,
            detectorId = detectorId,
            // Google Lens is always selectable, so "available engines" is never
            // empty. This flag means the stronger thing: no *local* weights are
            // installed at all, which is why recognition had to go to the cloud.
            fellBackToCloud = engineId == ENGINE_LENS &&
                    ModelCatalogue.packs.none { modelRepository.isPackInstalled(it) }
        )
    }

    /** True once [id]'s detection model is loaded. */
    fun isDetectorReady(id: String): Boolean = detectorById(id).isReady

    /**
     * Whether the shared [TextDetector] runs before recognition for [engineId].
     *
     * Only for engines that cannot detect lines themselves. PP-OCRv6 manga is a
     * det+rec pipeline, and Google Lens returns per-line geometry in its
     * response (`LensOcrEngine.recognizeLines`) — running the detector for Lens
     * would replace free geometry with N separate HTTPS requests, one per
     * detected line. There used to be a Settings opt-in for that; it was a
     * workaround for Lens having no geometry, so it is gone.
     *
     * This is the **only** gate on detector use: [recognizeLines] returns the
     * engine's own lines as soon as it returns false here, and nothing else on
     * the recognition path initialises a detector. That matters because a
     * detector model must never be downloaded or loaded just to run a cloud
     * lookup — Lens works with no local weights at all.
     */
    fun usesTextDetection(engineId: String = activeEngine().id): Boolean {
        if (engineId == ENGINE_PPOCRV6 || engineId == ENGINE_LENS) return false
        if (detectorId() == DETECTOR_NONE) return false
        return true
    }

    /** Furigana (ruby) detection is enabled (Settings → OCR → Furigana). */
    fun isFuriganaCleanupEnabled(): Boolean = prefs.getBoolean(KEY_FURIGANA_CLEANUP, true)

    /**
     * Whether furigana cleanup can work with the current configuration: it needs
     * line geometry, which comes either from the engine's own detection
     * ([OcrEngine.hasBuiltInDetection] — PP-OCRv6 Manga, Google Lens) or from a
     * shared detector being selected. A single-pass engine with detection off
     * has no line boxes to attach ruby to.
     */
    fun canDetectFurigana(engineId: String = activeEngine().id): Boolean =
        engineById(engineId).hasBuiltInDetection || detectorId() != DETECTOR_NONE

    /** Detected furigana is attached to the shown text (Settings → OCR → Furigana). */
    fun isFuriganaShowEnabled(): Boolean = prefs.getBoolean(KEY_FURIGANA_SHOW, true)

    /** Bracket pair wrapped around readings (Settings → OCR → Furigana). */
    fun furiganaBrackets(): FuriganaBrackets =
        FuriganaBrackets.fromId(prefs.getString(KEY_FURIGANA_BRACKETS, null))

    suspend fun recognizeText(image: Bitmap): OcrResult {
        val engine = activeEngine()
        // Debug/testing aid: persist the exact image handed to the engine when
        // the Debug setting is enabled.
        if (prefs.getBoolean(KEY_OCR_DEBUG_CAPTURE, false)) {
            withContext(Dispatchers.IO) { OcrDebugCapture.saveBitmap(appContext, image, engine.id) }
        }
        // Whether the shared detector runs decides where the lines came from, and the
        // engine may only speak for lines *it* produced this lookup.
        val sharedDetectorRan = usesTextDetection(engine.id)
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
            // Prefer the engine's own statement: Google Lens reports a writing
            // direction per paragraph, which is strictly better than inferring
            // orientation from box shapes. Engines that cannot say (null) keep
            // the heuristic, which is all the DBNet path has ever had.
            //
            // Only consulted when the engine produced these lines. When the
            // shared detector ran, the engine's value describes a *previous*
            // lookup, and believing it would silently mis-orient this one.
            val vertical = if (sharedDetectorRan) {
                null
            } else {
                engine.isVerticalText
            } ?: DbPostProcess.isVerticalOrientation(
                lines.map { it.box.toDbBox() }, pagePortrait
            )
            val cleaned = runCatching {
                FuriganaCleanup.clean(lines, vertical, furiganaDictionary, furiganaBrackets())
            }.getOrElse {
                Log.w(TAG, "Furigana cleanup failed; using raw text", it)
                null
            }
            // Both forms are kept even when only one is displayed, so the popup
            // can show/hide the readings for one lookup without re-running OCR.
            // The cleaned text is preferred whenever the run produced any: its
            // ruby lines were identified and absorbed, so falling back to the
            // raw join would put them back in as stray kana.
            if (cleaned != null) {
                val shown = cleaned.text(isFuriganaShowEnabled())
                if (shown.isNotBlank()) {
                    // No payload when no reading actually resolved onto a word:
                    // there is then nothing for the popup's kana toggle to do.
                    return OcrResult.Success(shown, cleaned.takeIf { it.hasFurigana })
                }
            }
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
                withContext(Dispatchers.IO) {
                    OcrDebugCapture.saveBitmap(
                        appContext,
                        crop,
                        "det_${engine.id}"
                    )
                }
            }
            val text = try {
                engine.recognizeText(crop)
            } catch (e: ModelsMissingException) {
                // Actionable, so re-throw it: swallowing it here failed *every*
                // line and reported "No text detected", which looks exactly like
                // the model merely finding nothing to read.
                crop.recycle()
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Line OCR failed at $rect", e)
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

        /** Post-OCR furigana (ruby) detection: re-associate ruby with its word. */
        const val KEY_FURIGANA_CLEANUP = "ocr_furigana_cleanup"

        /**
         * Whether detected furigana is *attached* to the text. Independent of
         * [KEY_FURIGANA_CLEANUP] on purpose: with detection on but this off the
         * ruby lines are still identified and removed, just not shown, so the
         * user can flip it without re-running OCR.
         */
        const val KEY_FURIGANA_SHOW = "ocr_furigana_show"

        /** Id of the bracket pair wrapped around readings (see [FuriganaBrackets]). */
        const val KEY_FURIGANA_BRACKETS = "ocr_furigana_brackets"
        const val DETECTOR_PPOCRV5 = "ppocrv5"
        const val DETECTOR_PPOCRV6_MANGA = "ppocrv6_manga"

        /** Detection off: no line detector runs. */
        const val DETECTOR_NONE = "none"
        const val ENGINE_MANGA = "manga_ocr"
        const val ENGINE_BABERU = "baberu"
        const val ENGINE_PPOCRV6 = "ppocrv6_manga"
        const val ENGINE_LENS = "lens"
    }
}

/**
 * Picks the engine to use after a model was deleted.
 *
 * Prefers [OcrEngineManager.ENGINE_PPOCRV6] (the "Recommended" tag in Settings)
 * whenever it survived the deletion, then any other still-downloaded engine, and
 * finally Google Lens, which needs no on-device weights. Keeping the current
 * engine when it is still usable means deleting an unrelated model never moves
 * the user's choice.
 *
 * Pure so it can be unit-tested without a Context.
 */
internal fun chooseEngineAfterRemoval(current: String, available: Set<String>): String = when {
    current in available -> current
    OcrEngineManager.ENGINE_PPOCRV6 in available -> OcrEngineManager.ENGINE_PPOCRV6
    OcrEngineManager.ENGINE_LENS in available -> OcrEngineManager.ENGINE_LENS
    else -> available.firstOrNull() ?: OcrEngineManager.ENGINE_LENS
}

/**
 * Picks the line detector after a model was deleted: keep it if it survived, else
 * the recommended detector, else [OcrEngineManager.DETECTOR_NONE].
 *
 * Unlike the engine fallback this never substitutes a *different* real detector.
 * Switching someone onto PP-OCRv5 because PP-OCRv6 was deleted would silently
 * change how their text is read (and PP-OCRv5 is noticeably weaker on vertical
 * manga); "None" is the honest state until they choose again.
 */
internal fun chooseDetectorAfterRemoval(
    current: String,
    isAvailable: (String) -> Boolean
): String = when {
    current == OcrEngineManager.DETECTOR_NONE -> OcrEngineManager.DETECTOR_NONE
    isAvailable(current) -> current
    isAvailable(OcrEngineManager.DETECTOR_PPOCRV6_MANGA) ->
        OcrEngineManager.DETECTOR_PPOCRV6_MANGA

    else -> OcrEngineManager.DETECTOR_NONE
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
