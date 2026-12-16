package app.mangajisho.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.util.Log
import androidx.core.graphics.createBitmap
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import app.mangajisho.ocr.models.ModelCatalogue
import app.mangajisho.ocr.models.ModelsMissingException
import app.mangajisho.ocr.models.ModelRepository
import kotlin.math.min

private const val MANGA_PACK_ID = OcrEngineManager.ENGINE_MANGA

/**
 * On-device OCR via the manga-ocr-mobile model (bluolightning/manga-ocr-mobile).
 *
 * The model is an encoder/decoder pair (RepViT encoder + autoregressive decoder)
 * exported to TFLite with AI Edge Torch. Inference runs the encoder once over a
 * 224x224 image, then drives the decoder's `init` + `step` signatures with a
 * manually-managed KV cache until the EOS token is produced.
 *
 * Model I/O (see bluolightning.github.io/manga-ocr-mobile):
 *  - encoder:  [1,3,224,224] float32 (NCHW, RGB, normalized [0,1]) -> [1,196,256]
 *  - decoder `init`:  encoder states + start token -> logits [1,9415] + KV slices
 *  - decoder `step`:  encoder states + prev token + position + KV caches -> logits + KV slices
 *
 * Files come from [ModelRepository]: downloaded on demand from the pinned
 * upstream revision, or copied from bundled assets in a dev build. This is a port
 * of yomihon's FastOcrEngine, with the vocab loaded from a model file instead of
 * generated Kotlin arrays.
 */
class MangaOcrEngine(
    private val context: Context,
    private val postprocessor: OcrTextPostprocessor = OcrTextPostprocessor(),
    /** Shared with the other engines so weights resolve through one repository. */
    models: ModelRepository = ModelRepository(context)
) : OcrEngine {

    override val id: String get() = OcrEngineManager.ENGINE_MANGA
    override val displayName: String get() = "Manga OCR Lite"
    override val shortDescription: String get() = "Fast, offline, Japanese"

    private val models: ModelRepository = models

    private val inferenceMutex = Mutex()
    // Off-main threads poll this between isReady checks and ensureInitialized;
    // without the volatile a warm-up's write can be observed late here.
    @Volatile private var initialized = false

    /** True once the TFLite models are loaded and ready to recognize text. */
    override val isReady: Boolean get() = initialized

    // Encoder buffers
    private lateinit var encoderModel: CompiledModel
    private lateinit var decoderModel: CompiledModel

    /**
     * The LiteRT runtime handle the models were compiled from. `CompiledModel`
     * retains it, so it must outlive them: kept here and closed in
     * [closeInternal] after the models, otherwise every load/unload cycle (the
     * idle-unload timer does exactly that) leaks a native environment.
     */
    private var environment: Environment? = null
    private lateinit var encoderImageInput: TensorBuffer
    private lateinit var encoderHiddenStatesOutput: TensorBuffer

    // Decoder init signature buffers
    private lateinit var initEncoderStatesInput: TensorBuffer
    private lateinit var initInputIdsInput: TensorBuffer
    private lateinit var initLogitsOutput: TensorBuffer
    private lateinit var initSelfKSliceOutput: TensorBuffer
    private lateinit var initSelfVSliceOutput: TensorBuffer
    private lateinit var initCrossKOutput: TensorBuffer
    private lateinit var initCrossVOutput: TensorBuffer

    // Decoder step signature buffers
    private lateinit var stepEncoderStatesInput: TensorBuffer
    private lateinit var stepInputIdsInput: TensorBuffer
    private lateinit var stepPositionIdsInput: TensorBuffer
    private lateinit var stepSelfKCacheInput: TensorBuffer
    private lateinit var stepSelfVCacheInput: TensorBuffer
    private lateinit var stepCrossKInput: TensorBuffer
    private lateinit var stepCrossVInput: TensorBuffer
    private lateinit var stepLogitsOutput: TensorBuffer
    private lateinit var stepSelfKSliceOutput: TensorBuffer
    private lateinit var stepSelfVSliceOutput: TensorBuffer

    // Preprocessing scratch
    private lateinit var scratchBitmap: Bitmap
    private lateinit var scratchCanvas: Canvas
    private lateinit var scratchPaint: Paint
    private val dstRect = Rect()

    // Pre-allocated buffers
    private val pixelsBuffer = IntArray(IMAGE_SIZE * IMAGE_SIZE)
    private val nchwBuffer = FloatArray(IMAGE_SIZE * IMAGE_SIZE * 3)
    private val tokenBuffer = IntArray(MAX_SEQUENCE_LENGTH)
    private val selfKCache = FloatArray(NUM_LAYERS * NUM_HEADS * MAX_SEQUENCE_LENGTH * HEAD_DIM)
    private val selfVCache = FloatArray(NUM_LAYERS * NUM_HEADS * MAX_SEQUENCE_LENGTH * HEAD_DIM)
    private val crossKCache = FloatArray(NUM_LAYERS * NUM_HEADS * ENCODER_SEQ_LEN * HEAD_DIM)
    private val crossVCache = FloatArray(NUM_LAYERS * NUM_HEADS * ENCODER_SEQ_LEN * HEAD_DIM)
    private val scalarLong = LongArray(1)
    private val scalarPosLong = LongArray(1)
    private val textBuilder = StringBuilder(MAX_SEQUENCE_LENGTH * 2)

    // Reused maps to avoid per-inference/per-step allocations
    private lateinit var initInputs: Map<String, TensorBuffer>
    private lateinit var initOutputs: Map<String, TensorBuffer>
    private lateinit var stepInputs: Map<String, TensorBuffer>
    private lateinit var stepOutputs: Map<String, TensorBuffer>

    // Token id -> character (index into this array = token id).
    @Volatile
    private var vocab: Array<String> = emptyArray()

    // 0..255 -> 0.0..1.0 conversion table (precomputed to avoid per-pixel division).
    private val byteToUnitFloat = FloatArray(256) { it * (1f / 255f) }

    private companion object {
        const val TAG = "MangaOcrEngine"

        const val IMAGE_SIZE = 224
        const val MAX_SEQUENCE_LENGTH = 256
        const val ENCODER_SEQ_LEN = 196
        const val VOCAB_SIZE = 9415
        const val START_TOKEN_ID = 2
        const val END_TOKEN_ID = 3
        const val SPECIAL_TOKEN_THRESHOLD = 5

        const val NUM_LAYERS = 4
        const val NUM_HEADS = 4
        const val HEAD_DIM = 64

        const val INIT_SIGNATURE = "init"
        const val STEP_SIGNATURE = "step"

        // Init signature I/O names
        const val INIT_INPUT_ENCODER_STATES = "args_0"
        const val INIT_INPUT_IDS = "args_1"
        const val INIT_OUTPUT_LOGITS = "output_0"
        const val INIT_OUTPUT_SELF_K_SLICE = "output_1"
        const val INIT_OUTPUT_SELF_V_SLICE = "output_2"
        const val INIT_OUTPUT_CROSS_K = "output_3"
        const val INIT_OUTPUT_CROSS_V = "output_4"

        // Step signature I/O names
        const val STEP_INPUT_ENCODER_STATES = "args_0"
        const val STEP_INPUT_IDS = "args_1"
        const val STEP_INPUT_POSITION_IDS = "args_2"
        const val STEP_INPUT_SELF_K_CACHE = "args_3"
        const val STEP_INPUT_SELF_V_CACHE = "args_4"
        const val STEP_INPUT_CROSS_K = "args_5"
        const val STEP_INPUT_CROSS_V = "args_6"
        const val STEP_OUTPUT_LOGITS = "output_0"
        const val STEP_OUTPUT_SELF_K_SLICE = "output_1"
        const val STEP_OUTPUT_SELF_V_SLICE = "output_2"
    }

    /** Ensures the models are loaded. Safe to call repeatedly; blocks until ready. */
    override suspend fun ensureInitialized() {
        if (initialized) return
        inferenceMutex.withLock {
            if (!initialized) {
                // No-op in download-only builds until the user downloads the pack.
                models.prepare(MANGA_PACK_ID)
                // ModelsMissingException is actionable (the user has to download the model),
                // so it keeps its type instead of being flattened into a generic
                // IllegalStateException the host cannot explain.
                val ok = try {
                    init()
                } catch (e: ModelsMissingException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to initialize OCR models", e)
                    closeInternal()
                    false
                }
                if (!ok) throw IllegalStateException("Failed to initialize OCR models")
            }
        }
    }

    private fun init(): Boolean {
        val cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val encoderOptions = CompiledModel.Options(Accelerator.CPU).apply {
            cpuOptions = CompiledModel.CpuOptions(cpuThreads, null, null)
        }
        val decoderOptions = CompiledModel.Options(Accelerator.CPU).apply {
            cpuOptions = CompiledModel.CpuOptions(cpuThreads, null, null)
        }

        val env = Environment.create()
        environment = env
        encoderModel = CompiledModel.create(
            models.requireFile(MANGA_PACK_ID, ModelCatalogue.MANGA_ENCODER).absolutePath,
            encoderOptions,
            env
        )
        decoderModel = CompiledModel.create(
            models.requireFile(MANGA_PACK_ID, ModelCatalogue.MANGA_DECODER).absolutePath,
            decoderOptions,
            env
        )

        val encInputs = encoderModel.createInputBuffers()
        val encOutputs = encoderModel.createOutputBuffers()
        encoderImageInput = encInputs[0]
        encoderHiddenStatesOutput = encOutputs[0]

        // Init signature buffers
        initEncoderStatesInput = decoderModel.createInputBuffer(INIT_INPUT_ENCODER_STATES, INIT_SIGNATURE)
        initInputIdsInput = decoderModel.createInputBuffer(INIT_INPUT_IDS, INIT_SIGNATURE)
        initLogitsOutput = decoderModel.createOutputBuffer(INIT_OUTPUT_LOGITS, INIT_SIGNATURE)
        initSelfKSliceOutput = decoderModel.createOutputBuffer(INIT_OUTPUT_SELF_K_SLICE, INIT_SIGNATURE)
        initSelfVSliceOutput = decoderModel.createOutputBuffer(INIT_OUTPUT_SELF_V_SLICE, INIT_SIGNATURE)
        initCrossKOutput = decoderModel.createOutputBuffer(INIT_OUTPUT_CROSS_K, INIT_SIGNATURE)
        initCrossVOutput = decoderModel.createOutputBuffer(INIT_OUTPUT_CROSS_V, INIT_SIGNATURE)

        // Step signature buffers
        stepEncoderStatesInput = decoderModel.createInputBuffer(STEP_INPUT_ENCODER_STATES, STEP_SIGNATURE)
        stepInputIdsInput = decoderModel.createInputBuffer(STEP_INPUT_IDS, STEP_SIGNATURE)
        stepPositionIdsInput = decoderModel.createInputBuffer(STEP_INPUT_POSITION_IDS, STEP_SIGNATURE)
        stepSelfKCacheInput = decoderModel.createInputBuffer(STEP_INPUT_SELF_K_CACHE, STEP_SIGNATURE)
        stepSelfVCacheInput = decoderModel.createInputBuffer(STEP_INPUT_SELF_V_CACHE, STEP_SIGNATURE)
        stepCrossKInput = decoderModel.createInputBuffer(STEP_INPUT_CROSS_K, STEP_SIGNATURE)
        stepCrossVInput = decoderModel.createInputBuffer(STEP_INPUT_CROSS_V, STEP_SIGNATURE)
        stepLogitsOutput = decoderModel.createOutputBuffer(STEP_OUTPUT_LOGITS, STEP_SIGNATURE)
        stepSelfKSliceOutput = decoderModel.createOutputBuffer(STEP_OUTPUT_SELF_K_SLICE, STEP_SIGNATURE)
        stepSelfVSliceOutput = decoderModel.createOutputBuffer(STEP_OUTPUT_SELF_V_SLICE, STEP_SIGNATURE)

        initInputs = mapOf(
            INIT_INPUT_ENCODER_STATES to initEncoderStatesInput,
            INIT_INPUT_IDS to initInputIdsInput
        )
        initOutputs = mapOf(
            INIT_OUTPUT_LOGITS to initLogitsOutput,
            INIT_OUTPUT_SELF_K_SLICE to initSelfKSliceOutput,
            INIT_OUTPUT_SELF_V_SLICE to initSelfVSliceOutput,
            INIT_OUTPUT_CROSS_K to initCrossKOutput,
            INIT_OUTPUT_CROSS_V to initCrossVOutput
        )
        stepInputs = mapOf(
            STEP_INPUT_ENCODER_STATES to stepEncoderStatesInput,
            STEP_INPUT_IDS to stepInputIdsInput,
            STEP_INPUT_POSITION_IDS to stepPositionIdsInput,
            STEP_INPUT_SELF_K_CACHE to stepSelfKCacheInput,
            STEP_INPUT_SELF_V_CACHE to stepSelfVCacheInput,
            STEP_INPUT_CROSS_K to stepCrossKInput,
            STEP_INPUT_CROSS_V to stepCrossVInput
        )
        stepOutputs = mapOf(
            STEP_OUTPUT_LOGITS to stepLogitsOutput,
            STEP_OUTPUT_SELF_K_SLICE to stepSelfKSliceOutput,
            STEP_OUTPUT_SELF_V_SLICE to stepSelfVSliceOutput
        )

        scratchBitmap = createBitmap(IMAGE_SIZE, IMAGE_SIZE)
        scratchCanvas = Canvas(scratchBitmap)
        // Upstream manga-ocr always runs `img.convert("L").convert("RGB")`, so
        // the model expects a grayscale round-trip. This helps colored pages
        // (colored art/overlays/screen tone) and is a no-op for B/W manga.
        scratchPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            isAntiAlias = true
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        }

        vocab = loadVocab()
        initialized = true
        Log.i(TAG, "OCR models initialized (CPU threads=$cpuThreads, vocab=${vocab.size})")
        return true
    }

    private fun loadVocab(): Array<String> {
        val lines = ArrayList<String>(VOCAB_SIZE)
        models.readText(MANGA_PACK_ID, ModelCatalogue.MANGA_VOCAB).lines().forEach { lines.add(it.trim()) }
        return lines.toTypedArray()
    }

    /**
     * Recognizes text in [bitmap]. The bitmap is scaled into a white 224x224
     * canvas (aspect-preserving + centered), encoded by the model, then decoded
     * greedily until EOS or the max sequence length. Runs on a background
     * dispatcher (inference is CPU-heavy).
     */
    override suspend fun recognizeText(image: Bitmap): String = withContext(Dispatchers.Default) {
        ensureInitialized()
        val context = currentCoroutineContext()
        inferenceMutex.withLock {
            require(!image.isRecycled) { "Input bitmap is recycled" }

            context.ensureActive()
            preprocessImage(image)
            val encoderHiddenStates = runEncoder()
            context.ensureActive()
            val tokenCount = runDecoder(encoderHiddenStates, context)
            val text = decodeTokens(tokenBuffer, tokenCount)
            postprocessor.postprocess(text)
        }
    }

    private fun preprocessImage(bitmap: Bitmap) {
        scratchCanvas.drawColor(Color.WHITE, PorterDuff.Mode.SRC)

        val sw = bitmap.width.toFloat()
        val sh = bitmap.height.toFloat()
        val scale = minOf(IMAGE_SIZE / sw, IMAGE_SIZE / sh)
        val dw = (sw * scale).toInt().coerceAtLeast(1)
        val dh = (sh * scale).toInt().coerceAtLeast(1)

        val left = (IMAGE_SIZE - dw) / 2
        val top = (IMAGE_SIZE - dh) / 2
        dstRect.set(left, top, left + dw, top + dh)

        scratchCanvas.drawBitmap(bitmap, null, dstRect, scratchPaint)
        scratchBitmap.getPixels(pixelsBuffer, 0, IMAGE_SIZE, 0, 0, IMAGE_SIZE, IMAGE_SIZE)

        // Convert ARGB pixels to NCHW float values in [0..1] (RGB order).
        val lut = byteToUnitFloat
        val hw = IMAGE_SIZE * IMAGE_SIZE
        for (i in 0 until hw) {
            val p = pixelsBuffer[i]
            nchwBuffer[i] = lut[(p shr 16) and 0xFF]
            nchwBuffer[hw + i] = lut[(p shr 8) and 0xFF]
            nchwBuffer[2 * hw + i] = lut[p and 0xFF]
        }
        encoderImageInput.writeFloat(nchwBuffer)
    }

    private fun runEncoder(): FloatArray {
        encoderModel.run(listOf(encoderImageInput), listOf(encoderHiddenStatesOutput))
        return encoderHiddenStatesOutput.readFloat()
    }

    /** Autoregressive decode with a manually-managed KV cache. Returns token count. */
    private fun runDecoder(encoderHiddenStates: FloatArray, context: CoroutineContext): Int {
        val tokenIds = tokenBuffer
        tokenIds[0] = START_TOKEN_ID
        var tokenCount = 1

        selfKCache.fill(0f)
        selfVCache.fill(0f)

        context.ensureActive()
        // Decoder init signature (first inference)
        initEncoderStatesInput.writeFloat(encoderHiddenStates)
        scalarLong[0] = START_TOKEN_ID.toLong()
        initInputIdsInput.writeLong(scalarLong)

        decoderModel.run(initInputs, initOutputs, INIT_SIGNATURE)
        context.ensureActive()

        val logits0 = initLogitsOutput.readFloat()
        val initSelfKSlice = initSelfKSliceOutput.readFloat()
        val initSelfVSlice = initSelfVSliceOutput.readFloat()
        val crossK = initCrossKOutput.readFloat()
        val crossV = initCrossVOutput.readFloat()

        insertKvSlice(selfKCache, initSelfKSlice, seqIndex = 0)
        insertKvSlice(selfVCache, initSelfVSlice, seqIndex = 0)

        // Cache cross-attention tensors for the step signature.
        if (crossK.size == crossKCache.size) {
            stepCrossKInput.writeFloat(crossK)
        } else {
            System.arraycopy(crossK, 0, crossKCache, 0, minOf(crossK.size, crossKCache.size))
            stepCrossKInput.writeFloat(crossKCache)
        }
        if (crossV.size == crossVCache.size) {
            stepCrossVInput.writeFloat(crossV)
        } else {
            System.arraycopy(crossV, 0, crossVCache, 0, minOf(crossV.size, crossVCache.size))
            stepCrossVInput.writeFloat(crossVCache)
        }

        // Encoder hidden states are constant for all decoder steps.
        stepEncoderStatesInput.writeFloat(encoderHiddenStates)

        var nextToken = findMaxToken(logits0)
        if (nextToken == END_TOKEN_ID) {
            return tokenCount
        }
        tokenIds[tokenCount++] = nextToken

        var cacheLen = 1 // start token already cached at seqIndex 0
        var currentToken = nextToken

        while (tokenCount < MAX_SEQUENCE_LENGTH && cacheLen < MAX_SEQUENCE_LENGTH) {
            context.ensureActive()
            scalarLong[0] = currentToken.toLong()
            stepInputIdsInput.writeLong(scalarLong)

            scalarPosLong[0] = (cacheLen + 1).toLong()
            stepPositionIdsInput.writeLong(scalarPosLong)

            stepSelfKCacheInput.writeFloat(selfKCache)
            stepSelfVCacheInput.writeFloat(selfVCache)

            decoderModel.run(stepInputs, stepOutputs, STEP_SIGNATURE)

            val stepSelfKSlice = stepSelfKSliceOutput.readFloat()
            val stepSelfVSlice = stepSelfVSliceOutput.readFloat()

            insertKvSlice(selfKCache, stepSelfKSlice, seqIndex = cacheLen)
            insertKvSlice(selfVCache, stepSelfVSlice, seqIndex = cacheLen)
            cacheLen++

            val logits = stepLogitsOutput.readFloat()
            nextToken = findMaxToken(logits)
            if (nextToken == END_TOKEN_ID) {
                break
            }
            tokenIds[tokenCount++] = nextToken
            currentToken = nextToken
        }

        return tokenCount
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun findMaxToken(logits: FloatArray): Int {
        var maxLogit = Float.NEGATIVE_INFINITY
        var maxToken = 0
        val limit = minOf(VOCAB_SIZE, logits.size)
        for (i in 0 until limit) {
            val logit = logits[i]
            if (logit > maxLogit) {
                maxLogit = logit
                maxToken = i
            }
        }
        return maxToken
    }

    /**
     * Inserts a KV slice shaped [L,1,H,1,D] into a full cache shaped
     * [L,1,H,S,D] at [seqIndex].
     */
    private fun insertKvSlice(fullCache: FloatArray, slice: FloatArray, seqIndex: Int) {
        if (seqIndex !in 0 until MAX_SEQUENCE_LENGTH) return
        var sliceOffset = 0
        for (layer in 0 until NUM_LAYERS) {
            for (head in 0 until NUM_HEADS) {
                val dstBase = ((layer * NUM_HEADS + head) * MAX_SEQUENCE_LENGTH + seqIndex) * HEAD_DIM
                System.arraycopy(slice, sliceOffset, fullCache, dstBase, HEAD_DIM)
                sliceOffset += HEAD_DIM
            }
        }
    }

    private fun decodeTokens(tokenIds: IntArray, tokenCount: Int): String {
        val text = textBuilder
        text.setLength(0)
        for (index in 0 until tokenCount) {
            val tokenId = tokenIds[index]
            if (tokenId < SPECIAL_TOKEN_THRESHOLD) continue
            if (tokenId in vocab.indices) {
                text.append(vocab[tokenId])
            }
        }
        return text.toString()
    }

    override fun close() {
        initialized = false
        closeInternal()
    }

    private fun closeInternal() {
        try {
            if (::encoderImageInput.isInitialized) encoderImageInput.close()
            if (::encoderHiddenStatesOutput.isInitialized) encoderHiddenStatesOutput.close()

            if (::initEncoderStatesInput.isInitialized) initEncoderStatesInput.close()
            if (::initInputIdsInput.isInitialized) initInputIdsInput.close()
            if (::initLogitsOutput.isInitialized) initLogitsOutput.close()
            if (::initSelfKSliceOutput.isInitialized) initSelfKSliceOutput.close()
            if (::initSelfVSliceOutput.isInitialized) initSelfVSliceOutput.close()
            if (::initCrossKOutput.isInitialized) initCrossKOutput.close()
            if (::initCrossVOutput.isInitialized) initCrossVOutput.close()

            if (::stepEncoderStatesInput.isInitialized) stepEncoderStatesInput.close()
            if (::stepInputIdsInput.isInitialized) stepInputIdsInput.close()
            if (::stepPositionIdsInput.isInitialized) stepPositionIdsInput.close()
            if (::stepSelfKCacheInput.isInitialized) stepSelfKCacheInput.close()
            if (::stepSelfVCacheInput.isInitialized) stepSelfVCacheInput.close()
            if (::stepCrossKInput.isInitialized) stepCrossKInput.close()
            if (::stepCrossVInput.isInitialized) stepCrossVInput.close()
            if (::stepLogitsOutput.isInitialized) stepLogitsOutput.close()
            if (::stepSelfKSliceOutput.isInitialized) stepSelfKSliceOutput.close()
            if (::stepSelfVSliceOutput.isInitialized) stepSelfVSliceOutput.close()

            if (::encoderModel.isInitialized) encoderModel.close()
            if (::decoderModel.isInitialized) decoderModel.close()

            if (::scratchBitmap.isInitialized && !scratchBitmap.isRecycled) {
                scratchBitmap.recycle()
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error closing OCR models", e)
        } finally {
            // After the models: CompiledModel holds a reference to the
            // environment, so it must not be destroyed while they are alive.
            runCatching { environment?.close() }
            environment = null
        }
    }
}