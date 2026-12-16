package app.mangajisho.ocr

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import app.mangajisho.ocr.models.ModelCatalogue
import app.mangajisho.ocr.models.ModelsMissingException
import app.mangajisho.ocr.models.ModelRepository
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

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
 * so neither ever loads a detector — see [usesTextDetection]. Hayai is the other
 * kind of recogniser: no detector of its own, so it always runs behind this one.
 */
class OcrEngineManager(
    context: Context,
    private val prefs: SharedPreferences,
    private val furiganaDictionary: FuriganaDictionary? = null,
    /** Shared with the engines so models are resolved/downloaded exactly once. */
    val modelRepository: ModelRepository = ModelRepository(context)
) {
    private val appContext = context.applicationContext

    val mangaEngine: MangaOcrEngine by lazy { MangaOcrEngine(appContext, models = modelRepository) }
    val baberuEngine: BaberuOcrEngine by lazy { BaberuOcrEngine(appContext, models = modelRepository) }
    val ppocrv6Engine: Ppocrv6MangaOcrEngine by lazy {
        Ppocrv6MangaOcrEngine(appContext, models = modelRepository)
    }
    val hayaiEngine: HayaiOcrEngine by lazy { HayaiOcrEngine(appContext, models = modelRepository) }
    val lensEngine: LensOcrEngine by lazy { LensOcrEngine() }

    private val ppocrv5Detector: DbTextDetector by lazy {
        DbTextDetector(appContext, DbDetectors.PPOCR_V5, modelRepository)
    }
    private val ppocrv6MangaDetector: DbTextDetector by lazy {
        DbTextDetector(appContext, DbDetectors.PPOCR_V6_MANGA, modelRepository)
    }

    private val _selected = MutableStateFlow(selectedId())
    val selected: StateFlow<String> = _selected.asStateFlow()

    /**
     * All engines, in the order the Settings picker shows them.
     *
     * The order comes from [ModelBadges.recognitionOrder] rather than being
     * written out here, so the list and the badges it renders from are one
     * definition. Lens leads because it is the only model usable on a fresh
     * install; the rest ascend by weight.
     */
    fun engines(): List<OcrEngine> = ModelBadges.recognitionOrder.map { engineById(it) }

    fun engineById(id: String): OcrEngine = when (id) {
        ENGINE_BABERU -> baberuEngine
        ENGINE_PPOCRV6 -> ppocrv6Engine
        ENGINE_HAYAI -> hayaiEngine
        ENGINE_LENS -> lensEngine
        else -> mangaEngine
    }

    fun activeEngine(): OcrEngine = engineById(_selected.value)

    fun setSelected(id: String) {
        val normalized = when (id) {
            ENGINE_BABERU -> ENGINE_BABERU
            ENGINE_PPOCRV6 -> ENGINE_PPOCRV6
            ENGINE_HAYAI -> ENGINE_HAYAI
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

    private fun detectorId(): String = resolveDetectorId(
        enabled = prefs.getBoolean(KEY_TEXT_DETECTION_ENABLED, DEFAULT_TEXT_DETECTION_ENABLED),
        selected = prefs.getString(KEY_TEXT_DETECTOR, DETECTOR_PPOCRV5)
    )

    // ------------------------------------------------------------------
    // Idle model unloading
    // ------------------------------------------------------------------

    /**
     * Local OCR models stay loaded until this many milliseconds pass with no
     * recognition activity, then their sessions are closed so the weights are
     * not held in RAM for the rest of the process' life. Configurable from
     * Settings → OCR (10 min – 2 h).
     *
     * Google Lens has no on-device weights, so it is never "unloaded".
     */
    private val _idleTimeoutMs = MutableStateFlow(modelIdleTimeoutMs())
    val idleTimeoutMs: StateFlow<Long> = _idleTimeoutMs.asStateFlow()

    private val _modelRevision = MutableStateFlow(0L)

    /**
     * Bumped whenever a model is loaded or unloaded. `isReady` is not observable,
     * so Settings reads this to refresh its "Ready" line after an idle unload.
     */
    val modelRevision: StateFlow<Long> = _modelRevision.asStateFlow()

    private val modelScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val modelLock = Mutex()
    private var idleUnloadJob: Job? = null

    /** The configured idle-unload timeout, clamped to the supported range. */
    fun modelIdleTimeoutMs(): Long =
        clampIdleTimeoutMs(prefs.getLong(KEY_MODEL_IDLE_TIMEOUT_MS, DEFAULT_IDLE_TIMEOUT_MS))

    fun setIdleTimeoutMs(ms: Long) {
        val clamped = clampIdleTimeoutMs(ms)
        prefs.edit().putLong(KEY_MODEL_IDLE_TIMEOUT_MS, clamped).apply()
        _idleTimeoutMs.value = clamped
        // Re-arm from now so a shorter timeout takes effect immediately.
        scheduleIdleUnload()
    }

    /**
     * Loads [id]'s model and (re)arms the idle-unload timer. Settings warms an
     * engine when the user selects or downloads it; routing that through here
     * means a warmed-up model is still released if it is never used.
     */
    suspend fun warmUpEngine(id: String) = withContext(Dispatchers.Default) {
        // Under [modelLock], like the recognition path: an idle unload must not
        // close the session this is loading (otherwise the load's result is
        // orphaned and no timer re-arms for it), and a warm-up must not start
        // mid-unload.
        modelLock.withLock {
            // ensureInitialized does the native session creation and buffer
            // allocation on the calling dispatcher (only the file resolution inside
            // it switches to IO), and Settings calls this from a Main-scoped
            // coroutine — so without this the UI thread blocks for the whole load.
            engineById(id).ensureInitialized()
        }
        if (anyModelLoaded()) {
            _modelRevision.value++
            scheduleIdleUnload()
        }
    }

    /** (Re)arms the idle-unload timer, disarming it when nothing is loaded. */
    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        if (!anyModelLoaded()) return
        idleUnloadJob = modelScope.launch {
            delay(modelIdleTimeoutMs())
            unloadIdleModels()
        }
    }

    private fun anyModelLoaded(): Boolean =
        engines().any { it.id != ENGINE_LENS && it.isReady } || detectors().any { it.isReady }

    /** Closes every loaded local model. Never runs under an in-flight recognition. */
    private suspend fun unloadIdleModels() {
        // `tryLock` rather than a cancellable lock: if a recognition is somehow
        // in flight, defers the unload instead of waiting on it.
        if (!modelLock.tryLock()) {
            scheduleIdleUnload()
            return
        }
        try {
            var unloaded = 0
            engines().forEach { engine ->
                if (engine.id == ENGINE_LENS || !engine.isReady) return@forEach
                runCatching { engine.close() }
                    .onSuccess { unloaded++ }
                    .onFailure { Log.w(TAG, "Failed to unload ${engine.id}", it) }
            }
            detectors().forEach { detector ->
                if (!detector.isReady) return@forEach
                runCatching { detector.close() }
                    .onSuccess { unloaded++ }
                    .onFailure { Log.w(TAG, "Failed to unload detector ${detector.id}", it) }
            }
            if (unloaded > 0) {
                _modelRevision.value++
                Log.i(
                    TAG,
                    "Unloaded $unloaded idle OCR model(s) after " +
                        "${modelIdleTimeoutMs() / 60_000} min of inactivity"
                )
            }
        } finally {
            modelLock.unlock()
        }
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
     * Engine: keep the current one if it survived, else an installed local engine
     * (a recommended one first, see [chooseEngineAfterRemoval]), else Google Lens.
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

    /** Furigana detection is enabled (Settings → OCR → Furigana). */
    fun isFuriganaCleanupEnabled(): Boolean = prefs.getBoolean(KEY_FURIGANA_CLEANUP, true)

    /**
     * Whether furigana cleanup can work with the current configuration: it needs
     * line geometry, which comes either from the engine's own detection
     * ([OcrEngine.hasBuiltInDetection] — PP-OCRv6 Manga, Google Lens) or from a
     * shared detector being selected. A single-pass engine with detection off
     * has no line boxes to attach furigana to.
     */
    fun canDetectFurigana(engineId: String = activeEngine().id): Boolean =
        engineById(engineId).hasBuiltInDetection || detectorId() != DETECTOR_NONE

    /** Detected furigana is attached to the shown text (Settings → OCR → Furigana). */
    fun isFuriganaShowEnabled(): Boolean = prefs.getBoolean(KEY_FURIGANA_SHOW, true)

    /** Bracket pair wrapped around readings (Settings → OCR → Furigana). */
    fun furiganaBrackets(): FuriganaBrackets =
        FuriganaBrackets.fromId(prefs.getString(KEY_FURIGANA_BRACKETS, null))

    /**
     * Runs recognition requests one at a time on a dedicated scope, with a hard
     * timeout and "latest request wins" semantics.
     *
     * A blocking inference call cannot be interrupted safely from the outside,
     * so the work runs in [recognitionScope] and [recognizeText] only awaits its
     * result with a timeout. That guarantees the caller resumes after
     * [OCR_REQUEST_TIMEOUT_MS] even if the engine is still processing; the worker
     * is cancelled as best it can be (engines check for cancellation between
     * decode steps).
     *
     * A new request supersedes and cancels any previous one before starting, so
     * a slow lookup can never leave a newer lookup queued behind it.
     */
    private val recognitionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val recognitionRequestLock = Any()
    private var activeRecognitionRequest: RecognitionRequest? = null

    private class RecognitionRequest {
        val result = CompletableDeferred<OcrResult>()
        var job: Job? = null
    }

    private fun cancelRecognitionRequest(request: RecognitionRequest) {
        synchronized(recognitionRequestLock) {
            if (activeRecognitionRequest === request) activeRecognitionRequest = null
        }
        request.job?.cancel()
        if (!request.result.isCompleted) {
            request.result.cancel(CancellationException("OCR request cancelled"))
        }
    }

    suspend fun recognizeText(image: Bitmap): OcrResult {
        val request = RecognitionRequest()
        var previous: RecognitionRequest? = null
        synchronized(recognitionRequestLock) {
            previous = activeRecognitionRequest
            activeRecognitionRequest = request
            val job = recognitionScope.launch(start = CoroutineStart.LAZY) {
                try {
                    val result = try {
                        // Hold [modelLock] so an idle unload can never close a
                        // session under an in-flight recognition (and a
                        // recognition can never start mid-unload).
                        modelLock.withLock { recognizeTextLocked(image) }
                    } finally {
                        // Re-arm from completion: a model that just loaded gets
                        // its full idle window, and an already-loaded one rests
                        // its timer.
                        scheduleIdleUnload()
                    }
                    request.result.complete(result)
                } catch (e: CancellationException) {
                    request.result.cancel(e)
                    throw e
                } catch (e: Throwable) {
                    request.result.completeExceptionally(e)
                } finally {
                    synchronized(recognitionRequestLock) {
                        if (activeRecognitionRequest === request) {
                            activeRecognitionRequest = null
                        }
                    }
                }
            }
            request.job = job
        }
        previous?.let(::cancelRecognitionRequest)
        request.job?.start()

        return try {
            val result = withTimeoutOrNull(OCR_REQUEST_TIMEOUT_MS) {
                request.result.await()
            }
            if (result == null) {
                cancelRecognitionRequest(request)
                throw OcrTimeoutException(OCR_REQUEST_TIMEOUT_MS)
            }
            result
        } catch (e: CancellationException) {
            cancelRecognitionRequest(request)
            throw e
        }
    }

    private suspend fun recognizeTextLocked(image: Bitmap): OcrResult {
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
        // Blocks (balloons) are the read unit: each groups its lines, stitches
        // its text and carries its own furigana sentence. `furigana` on every
        // block is non-null by construction (plain fallback), so the whole-
        // passage forms below can join them losslessly.
        val blocks = assembleBlocks(lines, pagePortrait, vertical)
        if (isFuriganaCleanupEnabled()) {
            // Whole-passage forms joined from the per-block sentences: joining
            // with the stitch rule reproduces the flat cleaned text exactly
            // (block texts are already stitched, and no furigana pair ever crosses
            // a balloon boundary).
            val joined = FuriganaSentence.joinLines(
                blocks.map { it.furigana ?: FuriganaSentence.plain(it.text) }
            )
            val shown = joined.text(isFuriganaShowEnabled())
            if (shown.isNotBlank()) {
                // No payload when no reading actually resolved onto a word:
                // there is then nothing for the popup's kana toggle to do.
                return OcrResult.Success(
                    shown,
                    joined.takeIf { it.hasFurigana },
                    blocks
                )
            }
        }
        return resultOf(engine, lines.joinToString("\n") { it.text }, blocks)
    }

    /**
     * Groups recognized lines into blocks (balloons), recognizes nothing again:
     * each block's text is its lines stitched, and — with cleanup enabled — its
     * readings re-associated within the block only ([FuriganaCleanup.clean] on
     * the block's lines; furigana never annotates a line in another balloon). A
     * block whose cleanup produced nothing usable carries a plain sentence.
     */
    private suspend fun assembleBlocks(
        lines: List<OcrLine>,
        pagePortrait: Boolean,
        vertical: Boolean
    ): List<OcrBlock> {
        val cleanupEnabled = isFuriganaCleanupEnabled()
        return groupOcrLinesIntoBlocks(lines, pagePortrait).map { blockLines ->
            val text = stitchOcrLines(blockLines.joinToString("\n") { it.text })
            val sentence = if (cleanupEnabled && blockLines.size > 0) {
                try {
                    FuriganaCleanup.clean(blockLines, vertical, furiganaDictionary, furiganaBrackets())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Furigana cleanup failed for a block; using raw text", e)
                    null
                }
            } else {
                null
            }
            OcrBlock(
                box = blockLines.fold(OcrBox(Int.MAX_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MIN_VALUE)) { acc, l ->
                    OcrBox(
                        min(acc.left, l.box.left),
                        min(acc.top, l.box.top),
                        max(acc.right, l.box.right),
                        max(acc.bottom, l.box.bottom)
                    )
                },
                lines = blockLines,
                text = text,
                furigana = sentence?.takeIf { it.hasFurigana || it.plain.isNotEmpty() }
            )
        }
    }

    /** Wraps a raw engine string, attributing an empty result to [engine]. */
    private fun resultOf(engine: OcrEngine, text: String, blocks: List<OcrBlock> = emptyList()): OcrResult {
        val stitched = stitchOcrLines(text)
        return if (stitched.isBlank()) {
            OcrResult.EngineEmpty(engine.displayName)
        } else {
            OcrResult.Success(stitched, blocks = blocks)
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
        val boxes = try {
            detector.detect(image)
        } catch (e: ModelsMissingException) {
            // Actionable ("download the model"), so surface it rather than
            // falling back to whole-image OCR: for a recogniser-only engine
            // (Hayai, Baberu, manga-ocr) that fallback reads one crop of the
            // whole page and emits plausible but wrong text, which looks like a
            // successful lookup. Mirrors the per-line re-throw below.
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Text detection failed; falling back to whole-image OCR", e)
            return null
        }
        if (boxes.isEmpty()) return emptyList()
        Log.i(TAG, "Text detection: ${boxes.size} line(s) via ${detector.displayName}")

        val debugCrops = prefs.getBoolean(KEY_DEBUG_DETECTION_CROPS, false)
        val lines = ArrayList<OcrLine>(boxes.size)
        for (rect in boxes) {
            currentCoroutineContext().ensureActive()
            // Bitmap decode/crop is CPU work; the OCR host lets this run on a
            // Main-scoped coroutine for the popup path.
            val crop = withContext(Dispatchers.Default) { cropLine(image, rect) }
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
            } catch (e: CancellationException) {
                crop.recycle()
                throw e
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

        /** Hard timeout for any single OCR request, regardless of engine state. */
        const val OCR_REQUEST_TIMEOUT_MS = 30_000L

        const val PREFS_NAME = "mangajisho_prefs"
        const val KEY_OCR_ENGINE = "ocr_engine"

        /** Debug: save every OCR crop to Pictures/MangaJishoDebug. */
        const val KEY_OCR_DEBUG_CAPTURE = "ocr_debug_capture"

        /** Debug: save each text-detection line crop to Pictures/MangaJishoDebug. */
        const val KEY_DEBUG_DETECTION_CROPS = "debug_detection_crops"

        /** Run line detection before recognition. */
        const val KEY_TEXT_DETECTION_ENABLED = "ocr_detect_lines"

        /** Fresh installs use the recommended PP-OCRv5 line detector. */
        const val DEFAULT_TEXT_DETECTION_ENABLED = true

        /** Which line detector to use (see [DbDetectors]). */
        const val KEY_TEXT_DETECTOR = "ocr_text_detector"

        /** Post-OCR furigana detection: re-associate furigana with its word. */
        const val KEY_FURIGANA_CLEANUP = "ocr_furigana_cleanup"

        /**
         * Whether detected furigana is *attached* to the text. Independent of
         * [KEY_FURIGANA_CLEANUP] on purpose: with detection on but this off the
         * furigana lines are still identified and removed, just not shown, so the
         * user can flip it without re-running OCR.
         */
        const val KEY_FURIGANA_SHOW = "ocr_furigana_show"

        /** Id of the bracket pair wrapped around readings (see [FuriganaBrackets]). */
        const val KEY_FURIGANA_BRACKETS = "ocr_furigana_brackets"

        /** Idle timeout (ms) after which loaded local models are unloaded. */
        const val KEY_MODEL_IDLE_TIMEOUT_MS = "ocr_model_idle_timeout_ms"

        /** Lower bound of the idle-unload slider: 10 minutes. */
        const val MIN_IDLE_TIMEOUT_MS = 10 * 60_000L

        /** Upper bound of the idle-unload slider: 2 hours. */
        const val MAX_IDLE_TIMEOUT_MS = 120 * 60_000L

        /** Default idle-unload timeout: 30 minutes. */
        const val DEFAULT_IDLE_TIMEOUT_MS = 30 * 60_000L

        const val DETECTOR_PPOCRV5 = "ppocrv5"
        const val DETECTOR_PPOCRV6_MANGA = "ppocrv6_manga"

        /** Detection off: no line detector runs. */
        const val DETECTOR_NONE = "none"
        const val ENGINE_MANGA = "manga_ocr"
        const val ENGINE_BABERU = "baberu"
        const val ENGINE_PPOCRV6 = "ppocrv6_manga"
const val ENGINE_HAYAI = "hayai"
        const val ENGINE_LENS = "lens"
    }
}

/** Thrown when an OCR request exceeds [OcrEngineManager.OCR_REQUEST_TIMEOUT_MS]. */
class OcrTimeoutException(val timeoutMs: Long) : Exception(
    "OCR timed out after ${timeoutMs / 1000} seconds"
)

/** Resolves the stored detector toggle; a missing toggle keeps detection on. */
internal fun resolveDetectorId(enabled: Boolean?, selected: String?): String {
    if (enabled == false) return OcrEngineManager.DETECTOR_NONE
    return when (selected) {
        OcrEngineManager.DETECTOR_PPOCRV5,
        OcrEngineManager.DETECTOR_PPOCRV6_MANGA -> selected
        else -> OcrEngineManager.DETECTOR_PPOCRV5
    }
}

/**
 * Picks the engine to use after a model was deleted.
 *
 * Keeping the current engine when it is still usable means deleting an unrelated
 * model never moves the user's choice. Otherwise, in order:
 *
 *  1. an installed local engine we recommend,
 *  2. any other installed local engine, in [ModelBadges.recognitionOrder],
 *  3. Google Lens, which needs no weights,
 *  4. whatever is left, then Lens as an absolute floor.
 *
 * Local-before-cloud is not a preference, it is a correctness requirement:
 * [availableEngineIds] filters [engines] and Lens is *always* available, so with
 * Lens at the top of the list a bare `available.first()` returned Lens in almost
 * every case. That would upload the user's screen to Google while a working local
 * model sat right there — after deleting the recommended engine, which is exactly
 * when the user still needs OCR to work.
 *
 * The recommendation list is read from [ModelBadges] rather than hardcoded, so the
 * "Recommended" badge the picker renders and the model this lands on cannot
 * disagree. They used to be separate `if` expressions over different ids.
 *
 * Pure so it can be unit-tested without a Context.
 */
internal fun chooseEngineAfterRemoval(current: String, available: Set<String>): String = when {
    current in available -> current
    else -> {
        // `available` arrives in `engines()` order, so preserving it preserves the
        // picker's light-to-heavy ordering within each tier.
        val local = available.filter { ModelCatalogue.pack(it) != null }
        val recommendedLocal = ModelBadges.recommendedEngines.filter { it in local }
        (recommendedLocal + local).firstOrNull()
            ?: ModelBadges.recommendedEngines.firstOrNull { it in available }
            ?: available.firstOrNull()
            ?: OcrEngineManager.ENGINE_LENS
    }
}

/**
 * Picks the line detector after a model was deleted: keep it if it survived, else
 * [ModelBadges.RECOMMENDED_DETECTOR], else [OcrEngineManager.DETECTOR_NONE].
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
    isAvailable(ModelBadges.RECOMMENDED_DETECTOR) -> ModelBadges.RECOMMENDED_DETECTOR
    else -> OcrEngineManager.DETECTOR_NONE
}

/**
 * Clamps a configured idle-unload timeout to the supported 10 min – 2 h range.
 *
 * Pure so it can be unit-tested without a Context.
 */
internal fun clampIdleTimeoutMs(ms: Long): Long =
    ms.coerceIn(OcrEngineManager.MIN_IDLE_TIMEOUT_MS, OcrEngineManager.MAX_IDLE_TIMEOUT_MS)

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
