package app.mangajisho.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import app.mangajisho.ocr.models.ModelCatalogue
import app.mangajisho.ocr.models.ModelsMissingException
import app.mangajisho.ocr.models.ModelRepository
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val PPOCRV6_PACK_ID = OcrEngineManager.ENGINE_PPOCRV6

/**
 * On-device OCR via PP-OCRv6_manga (`Kellenok/PP-OCRv6_manga`, Apache-2.0):
 * a manga/anime-tuned PP-OCRv6 pipeline (Japanese + Chinese), small enough to
 * run on a CPU. Unlike the whole-crop engines, it is a full det+rec pipeline:
 *
 * 1. `manga_det_v0.2` (PP-OCRv6 tiny, DBNet) locates text lines — the same
 *    [DbDetectors.PPOCR_V6_MANGA] detector that can be selected standalone.
 * 2. Each line is cropped (rotated 90° when vertical), resized to height 48 and
 *    recognized by `manga_rec_v0.2` (PP-OCRv6 small, CTC).
 * 3. Lines are CTC-greedy decoded with `ppocrv6_dict.txt` and joined.
 *
 * Ported from the model card's `examples/onnx_openvino.py`. Backed by
 * onnxruntime-android on CPU. The recognizer ships FP16 (~10 MB); the detector
 * is FP32 because ONNX Runtime on arm64 runs FP16 natively and the detector's
 * large inputs overflow there (see [DbDetectors.PPOCR_V6_MANGA]).
 *
 * Files come from [ModelRepository]: downloaded on demand from the pinned
 * upstream revision, or copied from bundled assets in a dev build. The same pack
 * also backs the standalone detector in Settings → OCR, since both use the id
 * `ppocrv6_manga`.
 *
 * Because it detects its own lines, [OcrEngineManager.usesTextDetection] is
 * false for this engine (the shared detector must not run first).
 */
class Ppocrv6MangaOcrEngine(
    private val context: Context,
    private val postprocessor: OcrTextPostprocessor = OcrTextPostprocessor(),
    /** Shared with the other engines so weights resolve through one repository. */
    models: ModelRepository = ModelRepository(context)
) : OcrEngine {

    override val id: String get() = OcrEngineManager.ENGINE_PPOCRV6
    override val displayName: String get() = "PP-OCRv6 Manga"
    override val shortDescription: String
        get() = "Manga-tuned detector + recognizer (ja/zh)"

    override val builtInDetectorName: String get() = DbDetectors.PPOCR_V6_MANGA.displayName

    private val models: ModelRepository = models

    private val inferenceMutex = Mutex()
    @Volatile private var initialized = false

    /**
     * Shared PP-OCRv6 manga line detector. Extracted so it can also be selected
     * standalone in Settings → OCR and paired with any recognizer.
     */
    private val detector = DbTextDetector(context, DbDetectors.PPOCR_V6_MANGA, models)

    private lateinit var recSession: OrtSession
    private var recInputName = REC_INPUT_FALLBACK
    private var recOutputName = OUTPUT_FALLBACK

    private lateinit var vocab: List<String>
    private var vocabSize = 0

    override val isReady: Boolean get() = initialized

    override suspend fun ensureInitialized() {
        if (initialized) return
        inferenceMutex.withLock {
            if (!initialized) {
                // No-op in download-only builds until the user downloads the pack.
                models.prepare(PPOCRV6_PACK_ID)
                // ModelsMissingException is actionable (the user has to download the model),
                // so it keeps its type instead of being flattened into a generic
                // IllegalStateException the host cannot explain. The shared
                // detector can raise it too, since it needs the same pack.
                val ok = try {
                    init()
                } catch (e: ModelsMissingException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to initialize PP-OCRv6 manga models", e)
                    closeInternal()
                    false
                }
                if (!ok) throw IllegalStateException("Failed to initialize PP-OCRv6 manga models")
            }
        }
    }

    private suspend fun init(): Boolean {
        detector.ensureInitialized()
        val recPath = models.requireFile(PPOCRV6_PACK_ID, ModelCatalogue.V6_RECOGNIZER).absolutePath

        val cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(cpuThreads)
        }
        val env = OrtEnvironment.getEnvironment()
        recSession = env.createSession(recPath, options)

        recInputName = recSession.inputNames.firstOrNull() ?: REC_INPUT_FALLBACK
        recOutputName = recSession.outputNames.firstOrNull() ?: OUTPUT_FALLBACK

        vocab = Ppocrv6Decode.buildVocab(loadDict())
        vocabSize = vocab.size

        initialized = true
        Log.i(
            TAG,
            "PP-OCRv6 manga recognizer initialized (CPU threads=$cpuThreads, vocab=$vocabSize, " +
                "rec=$recInputName/$recOutputName)"
        )
        return true
    }

    private fun loadDict(): List<String> =
        models.readText(PPOCRV6_PACK_ID, ModelCatalogue.V6_DICT).lines()

    /**
     * Detects and recognizes every line, returning post-processed text per line.
     * Post-processing is applied here (rather than only in [recognizeText]) so
     * that callers working on individual lines — notably the furigana cleanup —
     * see the same normalized text (half-width converted, `…` collapsed) as the
     * whole-image path.
     */
    override suspend fun recognizeLines(image: Bitmap): List<OcrLine> = withContext(Dispatchers.Default) {
        ensureInitialized()
        inferenceMutex.withLock {
            require(!image.isRecycled) { "Input bitmap is recycled" }
            val boxes = detector.detect(image)
            if (boxes.isEmpty()) return@withLock emptyList()

            val env = OrtEnvironment.getEnvironment()
            val lines = ArrayList<OcrLine>(boxes.size)
            for (box in boxes) {
                currentCoroutineContext().ensureActive()
                val text = try {
                    recognizeLine(env, image, box)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w(TAG, "Line recognition failed at $box", e)
                    null
                }
                if (!text.isNullOrBlank()) {
                    lines.add(
                        OcrLine(
                            OcrBox(box.left, box.top, box.right, box.bottom),
                            postprocessor.postprocess(text)
                        )
                    )
                }
            }
            lines
        }
    }

    override suspend fun recognizeText(image: Bitmap): String {
        val lines = recognizeLines(image)
        if (lines.isEmpty()) return ""
        return lines.joinToString("\n") { it.text }
    }

    /**
     * Crops one detected line, rotates it upright when it is vertical, resizes
     * it to height [REC_HEIGHT] with the model's width rule, and CTC-decodes it.
     */
    private fun recognizeLine(env: OrtEnvironment, source: Bitmap, rect: Rect): String {
        var crop = cropLine(source, rect)
        try {
            if (crop.height > crop.width) {
                val matrix = Matrix().apply { postRotate(-90f) }
                val rotated = Bitmap.createBitmap(
                    crop, 0, 0, crop.width, crop.height, matrix, true
                )
                if (rotated !== crop) crop.recycle()
                crop = rotated
            }
            val naturalWidth = (REC_HEIGHT.toDouble() * crop.width / max(1, crop.height)).roundToInt()
            val cap = if (naturalWidth > WIDE_LINE_THRESHOLD) WIDE_TARGET_WIDTH else TARGET_WIDTH
            val targetWidth = max(MIN_TARGET_WIDTH, min(cap, naturalWidth))

            val pixels = IntArray(targetWidth * REC_HEIGHT)
            val resized = Bitmap.createScaledBitmap(crop, targetWidth, REC_HEIGHT, true)
            try {
                resized.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, REC_HEIGHT)
            } finally {
                if (resized !== crop) resized.recycle()
            }
            val hw = targetWidth * REC_HEIGHT
            val nchw = FloatArray(3 * hw)
            for (i in 0 until hw) {
                val p = pixels[i]
                val r = ((p shr 16) and 0xFF) / 255f
                val g = ((p shr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                // Reference rec normalization `(v/255 - 0.5) / 0.5` on BGR.
                nchw[i] = (b - 0.5f) / 0.5f
                nchw[hw + i] = (g - 0.5f) / 0.5f
                nchw[2 * hw + i] = (r - 0.5f) / 0.5f
            }
            var text = ""
            OnnxTensor.createTensor(
                env, FloatBuffer.wrap(nchw),
                longArrayOf(1, 3, REC_HEIGHT.toLong(), targetWidth.toLong())
            ).use { input ->
                recSession.run(mapOf(recInputName to input)).use { result ->
                    val out = result.tensor(recOutputName)
                    val shape = out.info.shape
                    val seqLen = shape[shape.size - 2].toInt()
                    val classes = shape[shape.size - 1].toInt()
                    val buffer = out.floatBuffer
                    val logits = FloatArray(buffer.remaining())
                    buffer.get(logits)
                    text = Ppocrv6Decode.ctcGreedyDecode(logits, seqLen, classes, vocab)
                }
            }
            return text
        } finally {
            crop.recycle()
        }
    }

    /** Crops [rect] from [source] onto a white canvas (never aliases [source]). */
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

    /** ORT Java returns outputs wrapped in Optional; unwrap or fail loudly. */
    private fun OrtSession.Result.tensor(name: String): OnnxTensor =
        get(name).orElseThrow { IllegalStateException("Missing ONNX output $name") } as OnnxTensor

    override fun close() {
        initialized = false
        closeInternal()
    }

    private fun closeInternal() {
        try {
            detector.close()
            if (::recSession.isInitialized) recSession.close()
        } catch (e: Throwable) {
            Log.e(TAG, "Error closing PP-OCRv6 manga sessions", e)
        }
    }

    private companion object {
        const val TAG = "Ppocrv6MangaOcrEngine"

        const val REC_INPUT_FALLBACK = "x"
        const val OUTPUT_FALLBACK = "fetch_name_0"

        const val REC_HEIGHT = 48
        const val TARGET_WIDTH = 640
        const val WIDE_TARGET_WIDTH = 2400
        const val WIDE_LINE_THRESHOLD = 2000
        const val MIN_TARGET_WIDTH = 16
        const val LINE_PADDING = 2
    }
}
