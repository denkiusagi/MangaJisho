package app.mangajisho.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import org.json.JSONArray
import app.mangajisho.ocr.models.ModelCatalogue
import app.mangajisho.ocr.models.ModelsMissingException
import app.mangajisho.ocr.models.ModelRepository
import java.nio.FloatBuffer
import java.nio.LongBuffer

private const val BABERU_PACK_ID = OcrEngineManager.ENGINE_BABERU

/**
 * On-device OCR via Baberu OCR (genshiai-daichi/baberu-ocr, Apache-2.0):
 * a 115M multilingual (ja/zh/en) manga-bubble reader — frozen DINOv2 vision
 * encoder + small 6-layer char-level decoder.
 *
 * Runs the three ONNX graphs (vision -> decoder prefill -> decoder step with
 * KV cache) through onnxruntime-android on CPU, with the published decode
 * (greedy + repetition penalty 1.2 + content-run cap 12). The download is the
 * smallest tier: `vision_int4` + int8 decoders (~121 MB).
 *
 * Model files are resolved through [ModelRepository]: downloaded on demand from
 * the pinned upstream revision, or copied from bundled assets in a dev build.
 */
class BaberuOcrEngine(
    private val context: Context,
    private val postprocessor: OcrTextPostprocessor = OcrTextPostprocessor(),
    /** Shared with the other engines so weights resolve through one repository. */
    models: ModelRepository = ModelRepository(context)
) : OcrEngine {

    override val id: String get() = OcrEngineManager.ENGINE_BABERU
    override val displayName: String get() = "Baberu OCR"
    override val shortDescription: String get() = "Accurate, multilingual (ja/zh/en)"

    private val models: ModelRepository = models

    private val inferenceMutex = Mutex()
    // Off-main threads poll this between isReady checks and ensureInitialized.
    @Volatile private var initialized = false

    override val isReady: Boolean get() = initialized

    private lateinit var visionSession: OrtSession
    private lateinit var prefillSession: OrtSession
    private lateinit var stepSession: OrtSession

    private lateinit var charset: List<String>
    private lateinit var contentIds: BooleanArray
    private var vocabSize: Int = 0

    private val pixelsBuffer = IntArray(IMAGE_SIZE * IMAGE_SIZE)
    private val nchwBuffer = FloatArray(IMAGE_SIZE * IMAGE_SIZE * 3)

    private companion object {
        const val TAG = "BaberuOcrEngine"
        const val IMAGE_SIZE = 224

        val INPUT_PIXEL_VALUES = "pixel_values"
        const val INPUT_VISION_EMBEDS = "vision_embeds"
        const val INPUT_IDS = "input_ids"
        const val INPUT_POSITION_IDS = "position_ids"
        const val OUTPUT_VISION_EMBEDS = "vision_embeds"
        const val OUTPUT_LOGITS = "logits"

        const val NUM_LAYERS = 6
        val PAST_NAMES: List<String> = buildList {
            for (i in 0 until NUM_LAYERS) add("past_k$i")
            for (i in 0 until NUM_LAYERS) add("past_v$i")
        }
        val PRESENT_NAMES: List<String> = buildList {
            for (i in 0 until NUM_LAYERS) add("present_k$i")
            for (i in 0 until NUM_LAYERS) add("present_v$i")
        }

        // DINOv2 / ImageNet normalization (do_center_crop=false: the whole
        // crop is resized to 224x224, aspect ratio is not preserved).
        val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }

    override suspend fun ensureInitialized() {
        if (initialized) return
        inferenceMutex.withLock {
            if (!initialized) {
                // No-op in download-only builds until the user downloads the pack.
                models.prepare(BABERU_PACK_ID)
                // ModelsMissingException is actionable (the user has to download the model),
                // so it keeps its type instead of being flattened into a generic
                // IllegalStateException the host cannot explain.
                val ok = try {
                    init()
                } catch (e: ModelsMissingException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to initialize Baberu OCR models", e)
                    closeInternal()
                    false
                }
                if (!ok) throw IllegalStateException("Failed to initialize Baberu OCR models")
            }
        }
    }

    private fun init(): Boolean {
        val visionPath = models.requireFile(BABERU_PACK_ID, ModelCatalogue.BABERU_VISION).absolutePath
        val prefillPath = models.requireFile(BABERU_PACK_ID, ModelCatalogue.BABERU_PREFILL).absolutePath
        val stepPath = models.requireFile(BABERU_PACK_ID, ModelCatalogue.BABERU_STEP).absolutePath

        val cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(cpuThreads)
        }
        val env = OrtEnvironment.getEnvironment()
        visionSession = env.createSession(visionPath, options)
        prefillSession = env.createSession(prefillPath, options)
        stepSession = env.createSession(stepPath, options)

        val (chars, size) = loadVocab()
        charset = chars
        vocabSize = size
        contentIds = BooleanArray(size) { id ->
            val index = id - 4
            index in chars.indices && BaberuDecode.isContentChar(chars[index])
        }

        initialized = true
        Log.i(TAG, "Baberu OCR initialized (CPU threads=$cpuThreads, vocab=$vocabSize)")
        return true
    }

    private fun loadVocab(): Pair<List<String>, Int> {
        val array = JSONArray(models.readText(BABERU_PACK_ID, ModelCatalogue.BABERU_VOCAB))
        val chars = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            chars.add(array.optString(i, ""))
        }
        return chars to (chars.size + 4)
    }

    override suspend fun recognizeText(image: Bitmap): String = withContext(Dispatchers.Default) {
        ensureInitialized()
        val context = currentCoroutineContext()
        inferenceMutex.withLock {
            require(!image.isRecycled) { "Input bitmap is recycled" }

            context.ensureActive()
            preprocessImage(image)
            val env = OrtEnvironment.getEnvironment()
            context.ensureActive()
            val (visionEmbeds, visionSeqLen) = runVision(env)
            context.ensureActive()
            val text = runDecoder(env, visionEmbeds, visionSeqLen, context)
            postprocessor.postprocess(text)
        }
    }

    private fun preprocessImage(bitmap: Bitmap) {
        val scaled = Bitmap.createScaledBitmap(bitmap, IMAGE_SIZE, IMAGE_SIZE, true)
        try {
            scaled.getPixels(pixelsBuffer, 0, IMAGE_SIZE, 0, 0, IMAGE_SIZE, IMAGE_SIZE)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        val hw = IMAGE_SIZE * IMAGE_SIZE
        for (i in 0 until hw) {
            val p = pixelsBuffer[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            nchwBuffer[i] = (r - MEAN[0]) / STD[0]
            nchwBuffer[hw + i] = (g - MEAN[1]) / STD[1]
            nchwBuffer[2 * hw + i] = (b - MEAN[2]) / STD[2]
        }
    }

    private fun runVision(env: OrtEnvironment): Pair<FloatArray, Int> {
        val input = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(nchwBuffer), longArrayOf(1, 3, IMAGE_SIZE.toLong(), IMAGE_SIZE.toLong())
        )
        input.use {
            visionSession.run(mapOf(INPUT_PIXEL_VALUES to input)).use { result ->
                val embeds = result.tensor(OUTPUT_VISION_EMBEDS)
                val shape = embeds.info.shape
                val seqLen = shape[1].toInt()
                val buffer = embeds.floatBuffer
                val out = FloatArray(buffer.remaining())
                buffer.get(out)
                return out to seqLen
            }
        }
    }

    private fun runDecoder(
        env: OrtEnvironment,
        visionEmbeds: FloatArray,
        visionSeqLen: Int,
        context: CoroutineContext
    ): String {
        var pastArrays: Array<FloatArray>? = null
        var pastShapes: Array<LongArray>? = null

        val seen = HashSet<Int>()
        val generated = ArrayList<Int>(BaberuDecode.MAX_NEW_TOKENS)
        seen.add(BaberuDecode.BOS_TOKEN_ID)

        var logits: FloatArray
        run {
            val embedsTensor = OnnxTensor.createTensor(
                env, FloatBuffer.wrap(visionEmbeds),
                longArrayOf(1, visionSeqLen.toLong(), (visionEmbeds.size / visionSeqLen).toLong())
            )
            val idsTensor = OnnxTensor.createTensor(
                env, LongBuffer.wrap(longArrayOf(BaberuDecode.BOS_TOKEN_ID.toLong())), longArrayOf(1, 1)
            )
            embedsTensor.use {
                idsTensor.use {
                    prefillSession.run(mapOf(INPUT_VISION_EMBEDS to embedsTensor, INPUT_IDS to idsTensor))
                        .use { result ->
                            logits = lastLogitRow(result.tensor(OUTPUT_LOGITS))
                            val arrays = Array(PAST_NAMES.size) { FloatArray(0) }
                            val shapes = Array(PAST_NAMES.size) { LongArray(0) }
                            for (i in PRESENT_NAMES.indices) {
                                val t = result.tensor(PRESENT_NAMES[i])
                                shapes[i] = t.info.shape
                                val buf = t.floatBuffer
                                val arr = FloatArray(buf.remaining())
                                buf.get(arr)
                                arrays[i] = arr
                            }
                            pastArrays = arrays
                            pastShapes = shapes
                        }
                }
            }
        }

        var pos = visionSeqLen + 1
        var steps = 0
        while (steps < BaberuDecode.MAX_NEW_TOKENS) {
            context.ensureActive()
            BaberuDecode.applyRepetitionPenalty(logits, seen)
            BaberuDecode.capContentRun(logits, generated, contentIds)
            val next = BaberuDecode.argmax(logits).coerceIn(0, vocabSize - 1)
            if (next == BaberuDecode.EOS_TOKEN_ID) break
            generated.add(next)
            seen.add(next)
            if (generated.size >= BaberuDecode.MAX_NEW_TOKENS) break

            val arrays = pastArrays ?: break
            val shapes = pastShapes ?: break
            val inputs = HashMap<String, OnnxTensor>(arrays.size + 2)
            try {
                // The try spans creation, not just run(): if a createTensor below
                // throws, the ones already in [inputs] would leak otherwise.
                val idsTensor = OnnxTensor.createTensor(
                    env, LongBuffer.wrap(longArrayOf(next.toLong())), longArrayOf(1, 1)
                )
                inputs[INPUT_IDS] = idsTensor
                val posTensor = OnnxTensor.createTensor(
                    env, LongBuffer.wrap(longArrayOf(pos.toLong())), longArrayOf(1, 1)
                )
                inputs[INPUT_POSITION_IDS] = posTensor
                for (i in PAST_NAMES.indices) {
                    inputs[PAST_NAMES[i]] =
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(arrays[i]), shapes[i])
                }
                stepSession.run(inputs).use { result ->
                    logits = lastLogitRow(result.tensor(OUTPUT_LOGITS))
                    for (i in PRESENT_NAMES.indices) {
                        val t = result.tensor(PRESENT_NAMES[i])
                        shapes[i] = t.info.shape
                        val buf = t.floatBuffer
                        val arr = FloatArray(buf.remaining())
                        buf.get(arr)
                        arrays[i] = arr
                    }
                }
            } finally {
                for (t in inputs.values) t.close()
            }
            pos++
            steps++
        }

        return BaberuDecode.decodeIds(generated, charset)
    }

    /** ORT Java returns outputs wrapped in Optional; unwrap or fail loudly. */
    private fun OrtSession.Result.tensor(name: String): OnnxTensor =
        get(name).orElseThrow { IllegalStateException("Missing ONNX output $name") } as OnnxTensor

    /** Extracts the last position's logit row from a [1, S, V] logits tensor. */
    private fun lastLogitRow(tensor: OnnxTensor): FloatArray {
        val shape = tensor.info.shape
        val vocab = shape.last().toInt()
        val seq = if (shape.size >= 3) shape[1].toInt() else 1
        val buffer = tensor.floatBuffer
        val all = FloatArray(buffer.remaining())
        buffer.get(all)
        val row = FloatArray(vocab)
        val srcPos = (seq - 1) * vocab
        val count = minOf(vocab, all.size - srcPos).coerceAtLeast(0)
        System.arraycopy(all, srcPos.coerceAtLeast(0), row, 0, count)
        return row
    }

    override fun close() {
        initialized = false
        closeInternal()
    }

    private fun closeInternal() {
        try {
            if (::visionSession.isInitialized) visionSession.close()
            if (::prefillSession.isInitialized) prefillSession.close()
            if (::stepSession.isInitialized) stepSession.close()
        } catch (e: Throwable) {
            Log.e(TAG, "Error closing Baberu OCR sessions", e)
        }
    }
}
