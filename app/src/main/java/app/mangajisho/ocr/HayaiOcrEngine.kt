package app.mangajisho.ocr

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import app.mangajisho.ocr.hayai.HayaiGeometry
import app.mangajisho.ocr.hayai.HayaiTokenizer
import app.mangajisho.ocr.models.ModelCatalogue
import app.mangajisho.ocr.models.ModelRepository
import app.mangajisho.ocr.models.ModelsMissingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val HAYAI_PACK_ID = OcrEngineManager.ENGINE_HAYAI

/**
 * On-device OCR via Hayai OCR v2.1 (`JustANormalTinkerer/hayai-ocr-v2`).
 *
 * A SigLIP2-base encoder feeding a 12-layer causal transformer decoder (155M
 * params), exported to three LiteRT graphs with a KV cache:
 *
 *  - encoder: `pixel_values` [1,256,768] f32 + `attention_mask` [1,256] i64 +
 *    `pos_embeds` [1,256,768] f32 -> `visual_features` [1,256,768]
 *  - prefill: visual features + BOS -> `logits` [1,16004] + 24 KV caches [1,2,320,64]
 *  - decode: token + position + 24 KV caches -> `logits` [1,16004] + updated caches
 *
 * The graphs take their RoPE tables and position embeddings as *inputs* rather than
 * computing them, so [HayaiGeometry] builds those host-side — including the SigLIP2
 * 16x16 grid resampled to the crop's real patch grid, and the `cos`/`sin` tables
 * whose visual and text blocks sit at fixed offsets.
 *
 * **Recognizer only.** Hayai has no detector: it reads one crop in a single forward
 * pass, so unlike PP-OCRv6 Manga it runs behind the shared [TextDetector] and
 * `OcrEngineManager.usesTextDetection` stays true. It has no per-line geometry of
 * its own — `recognizeLines` returns null — so when the shared detector is off the
 * manager falls back to whole-image recognition and furigana cleanup cannot run
 * for this engine; with detection on the detector's boxes drive it as usual.
 *
 * Its other quirk is that it *always* emits something: a blank crop comes back as a
 * plausible sentence rather than an empty string. "Nothing to read" is therefore
 * decided by the detector, never by an empty result here.
 *
 * Model files come from [ModelRepository]: downloaded on demand from the pinned
 * upstream revision, or copied from bundled assets in a dev build.
 */
class HayaiOcrEngine(
    private val context: Context,
    private val postprocessor: OcrTextPostprocessor = OcrTextPostprocessor(),
    /** Shared with the other engines so weights resolve through one repository. */
    models: ModelRepository = ModelRepository(context)
) : OcrEngine {

    override val id: String get() = OcrEngineManager.ENGINE_HAYAI
    override val displayName: String get() = "Hayai OCR v2.1"
    override val shortDescription: String get() = "Most accurate, but the slowest"

    private val models: ModelRepository = models

    private val inferenceMutex = Mutex()

    @Volatile
    private var initialized = false

    override val isReady: Boolean get() = initialized

    // --- Models ---
    private lateinit var encoderModel: CompiledModel
    private lateinit var prefillModel: CompiledModel
    private lateinit var decodeModel: CompiledModel

    /**
     * The LiteRT runtime handle the models were compiled from. `CompiledModel`
     * retains it, so it must outlive them: kept here and closed in
     * [closeInternal] after the models, otherwise every load/unload cycle (the
     * idle-unload timer does exactly that) leaks a native environment.
     */
    private var environment: Environment? = null

    // --- Encoder buffers (3 in, 1 out) ---
    private lateinit var encPixelValues: TensorBuffer
    private lateinit var encAttentionMask: TensorBuffer
    private lateinit var encPosEmbeds: TensorBuffer
    private lateinit var encFeatures: TensorBuffer

    // --- Prefill buffers (5 in, 25 out) ---
    private lateinit var preVisual: TensorBuffer
    private lateinit var preTokenIds: TensorBuffer
    private lateinit var preCos: TensorBuffer
    private lateinit var preSin: TensorBuffer
    private lateinit var preMask: TensorBuffer
    private lateinit var preLogits: TensorBuffer
    private lateinit var preCaches: List<TensorBuffer>

    // --- Decode buffers (29 in, 25 out) ---
    private lateinit var decTokenIds: TensorBuffer
    private lateinit var decCos: TensorBuffer
    private lateinit var decSin: TensorBuffer
    private lateinit var decMask: TensorBuffer
    private lateinit var decPosition: TensorBuffer
    private lateinit var decCacheInputs: List<TensorBuffer>
    private lateinit var decLogits: TensorBuffer
    private lateinit var decCaches: List<TensorBuffer>

    private lateinit var tokenizer: HayaiTokenizer
    private lateinit var basePositionGrid: FloatArray

    // --- Host-computed positional inputs ---
    private val pixelValues = FloatArray(HayaiGeometry.PATCH_ELEMS)
    private val attentionMask = LongArray(HayaiGeometry.MAX_PATCHES)
    private val posEmbeds = FloatArray(HayaiGeometry.POS_ELEMS)
    private val ropeCos = FloatArray(HayaiGeometry.ROPE_ELEMS)
    private val ropeSin = FloatArray(HayaiGeometry.ROPE_ELEMS)
    private val prefillMask = FloatArray(HayaiGeometry.PREFILL_MASK_ELEMS)
    private val decodeMask = FloatArray(HayaiGeometry.TOTAL)
    private val singleCos = FloatArray(HayaiGeometry.D_AXIS)
    private val singleSin = FloatArray(HayaiGeometry.D_AXIS)
    private val tokenIds = IntArray(HayaiGeometry.MAX_NEW_TOKENS)
    private val scalarToken = LongArray(1)
    private val scalarPosition = LongArray(1)

    /** Grown on demand: [HayaiGeometry.targetSize] can upscale a thin crop a lot. */
    private var cropPixels = IntArray(0)

    /**
     * Patch grid the cached [posEmbeds] and rope tables were built for. A selection
     * is usually many near-identical crops, and rebuilding these is the bulk of the
     * per-crop host cost.
     */
    private var cachedShape = -1L

    private companion object {
        const val TAG = "HayaiOcrEngine"

        const val HEAD_DIM = 64

        /** Elements of one KV cache tensor: [1, 2, 320, 64]. */
        const val CACHE_ELEMS = 2 * HayaiGeometry.TOTAL * HEAD_DIM

        /** Layers x 2 (k and v), interleaved the way the graphs emit them. */
        const val CACHE_COUNT = 24

        /** Decoder vocabulary width, from the model config. */
        const val VOCAB_SIZE = 16_004
    }

    /** Ensures the models are loaded. Safe to call repeatedly; blocks until ready. */
    override suspend fun ensureInitialized() {
        if (initialized) return
        inferenceMutex.withLock {
            if (!initialized) {
                // No-op in download-only builds until the user downloads the pack.
                models.prepare(HAYAI_PACK_ID)
                // ModelsMissingException is actionable (the user has to download the
                // model), so it keeps its type instead of being flattened into a
                // generic IllegalStateException the host cannot explain.
                val ok = try {
                    init()
                } catch (e: ModelsMissingException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to initialize Hayai OCR models", e)
                    closeInternal()
                    false
                }
                if (!ok) throw IllegalStateException("Failed to initialize Hayai OCR models")
            }
        }
    }

    private fun init(): Boolean {
        val cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val options = CompiledModel.Options(Accelerator.CPU).apply {
            cpuOptions = CompiledModel.CpuOptions(cpuThreads, null, null)
        }
        val env = Environment.create()
        environment = env

        encoderModel = CompiledModel.create(
            models.requireFile(HAYAI_PACK_ID, ModelCatalogue.HAYAI_ENCODER).absolutePath,
            options,
            env
        )
        prefillModel = CompiledModel.create(
            models.requireFile(HAYAI_PACK_ID, ModelCatalogue.HAYAI_PREFILL).absolutePath,
            options,
            env
        )
        decodeModel = CompiledModel.create(
            models.requireFile(HAYAI_PACK_ID, ModelCatalogue.HAYAI_DECODE).absolutePath,
            options,
            env
        )

        // These graphs carry no signature_defs, so I/O is addressed by tensor order.
        // The sizes are asserted rather than assumed: a silent reorder would make the
        // engine emit plausible garbage instead of failing.
        val encIn = encoderModel.createInputBuffers()
        val encOut = encoderModel.createOutputBuffers()
        check(encIn.size == 3 && encOut.size == 1) {
            "Unexpected Hayai encoder I/O: ${encIn.size} in, ${encOut.size} out"
        }
        encPixelValues = encIn[0]
        encAttentionMask = encIn[1]
        encPosEmbeds = encIn[2]
        encFeatures = encOut[0]

        val preIn = prefillModel.createInputBuffers()
        val preOut = prefillModel.createOutputBuffers()
        check(preIn.size == 5 && preOut.size == 1 + CACHE_COUNT) {
            "Unexpected Hayai prefill I/O: ${preIn.size} in, ${preOut.size} out"
        }
        preVisual = preIn[0]
        preTokenIds = preIn[1]
        preCos = preIn[2]
        preSin = preIn[3]
        preMask = preIn[4]
        preLogits = preOut[0]
        preCaches = preOut.subList(1, preOut.size)

        val decIn = decodeModel.createInputBuffers()
        val decOut = decodeModel.createOutputBuffers()
        check(decIn.size == 5 + CACHE_COUNT && decOut.size == 1 + CACHE_COUNT) {
            "Unexpected Hayai decode I/O: ${decIn.size} in, ${decOut.size} out"
        }
        decTokenIds = decIn[0]
        decCos = decIn[1]
        decSin = decIn[2]
        decMask = decIn[3]
        decPosition = decIn[4]
        decCacheInputs = decIn.subList(5, decIn.size)
        decLogits = decOut[0]
        decCaches = decOut.subList(1, decOut.size)

        basePositionGrid = readPositionGrid(
            models.requireFile(HAYAI_PACK_ID, ModelCatalogue.HAYAI_POSITION_BASE)
        )
        tokenizer = HayaiTokenizer.fromJson(
            models.readText(HAYAI_PACK_ID, ModelCatalogue.HAYAI_TOKENIZER)
        )

        HayaiGeometry.prefillMask(prefillMask)
        initialized = true
        Log.i(
            TAG,
            "Hayai OCR initialized (CPU threads=$cpuThreads, vocab=${tokenizer.size}, " +
                "bos=${tokenizer.bosId} eos=${tokenizer.eosId})"
        )
        return true
    }

    /**
     * Recognizes one crop of text. Hayai is crop-based by design and has no notion
     * of a full page, so this expects a single text region — exactly what
     * [OcrEngineManager] hands it when line detection is on.
     *
     * Decoding is greedy with **no** repetition penalty, matching the model card:
     * any penalty above 1.0 measurably damages repeated kanji, which is most of
     * what manga text is.
     */
    override suspend fun recognizeText(image: Bitmap): String = withContext(Dispatchers.Default) {
        ensureInitialized()
        val context = currentCoroutineContext()
        inferenceMutex.withLock {
            require(!image.isRecycled) { "Input bitmap is recycled" }
            val generated = generate(image, context)
            postprocessor.postprocess(tokenizer.decode(generated, generated.size))
        }
    }

    /** Runs the encoder plus the KV-cached decode loop; returns generated ids. */
    private fun generate(image: Bitmap, context: CoroutineContext): IntArray {
        context.ensureActive()
        prepareInputs(image)
        context.ensureActive()

        encPixelValues.writeFloat(pixelValues)
        encAttentionMask.writeLong(attentionMask)
        encPosEmbeds.writeFloat(posEmbeds)
        encoderModel.run(listOf(encPixelValues, encAttentionMask, encPosEmbeds), listOf(encFeatures))
        context.ensureActive()
        val visual = encFeatures.readFloat()

        // Prefill: BOS alone. It seeds the cache and yields the first token.
        preVisual.writeFloat(visual)
        scalarToken[0] = tokenizer.bosId.toLong()
        preTokenIds.writeLong(scalarToken)
        preCos.writeFloat(ropeCos)
        preSin.writeFloat(ropeSin)
        preMask.writeFloat(prefillMask)
        prefillModel.run(
            listOf(preVisual, preTokenIds, preCos, preSin, preMask),
            listOf(preLogits) + preCaches
        )

        var next = argmax(preLogits.readFloat())
        if (isStop(next)) return IntArray(0)
        var count = 1
        tokenIds[0] = next

        // Hand the prefilled cache to the decode graph.
        for (i in 0 until CACHE_COUNT) {
            decCacheInputs[i].writeFloat(preCaches[i].readFloat())
        }

        // BOS sits at absolute position MAX_PATCHES, so the first generated token is
        // fed back at MAX_PATCHES + 1. The RoPE text block holds MAX_TEXT rows, which
        // is what bounds this loop.
        var position = HayaiGeometry.MAX_PATCHES
        while (count < HayaiGeometry.MAX_NEW_TOKENS && position + 1 < HayaiGeometry.TOTAL) {
            context.ensureActive()
            position++
            val rowBase = position * HayaiGeometry.D_AXIS
            System.arraycopy(ropeCos, rowBase, singleCos, 0, HayaiGeometry.D_AXIS)
            System.arraycopy(ropeSin, rowBase, singleSin, 0, HayaiGeometry.D_AXIS)

            scalarToken[0] = next.toLong()
            decTokenIds.writeLong(scalarToken)
            decCos.writeFloat(singleCos)
            decSin.writeFloat(singleSin)
            HayaiGeometry.decodeMask(position, decodeMask)
            decMask.writeFloat(decodeMask)
            scalarPosition[0] = position.toLong()
            decPosition.writeLong(scalarPosition)
            decodeModel.run(
                listOf(decTokenIds, decCos, decSin, decMask, decPosition) + decCacheInputs,
                listOf(decLogits) + decCaches
            )

            // Ping-pong: this step's caches are the next step's inputs. LiteRT 2.2 has
            // no bulk tensor read, so this copies 24 x 160 KB per step; measured on the
            // phone it stays well under the step's own compute, so it is not worth an
            // allocator workaround.
            for (i in 0 until CACHE_COUNT) {
                decCacheInputs[i].writeFloat(decCaches[i].readFloat())
            }

            next = argmax(decLogits.readFloat())
            if (isStop(next)) break
            tokenIds[count++] = next
        }

        return tokenIds.copyOf(count)
    }

    private fun isStop(token: Int): Boolean = token == tokenizer.eosId || token == tokenizer.padId

    /** Fills every host-side tensor for [image]. */
    private fun prepareInputs(image: Bitmap) {
        val target = HayaiGeometry.targetSize(image.height, image.width)
        val height = target[0]
        val width = target[1]

        val needed = width * height
        if (cropPixels.size < needed) cropPixels = IntArray(needed)
        val resized = Bitmap.createScaledBitmap(image, width, height, true)
        try {
            resized.getPixels(cropPixels, 0, width, 0, 0, width, height)
        } finally {
            if (resized !== image) resized.recycle()
        }

        val cols = width / HayaiGeometry.PATCH_SIZE
        val rows = height / HayaiGeometry.PATCH_SIZE
        val patches = rows * cols

        HayaiGeometry.patchify(cropPixels, width, height, pixelValues)
        java.util.Arrays.fill(attentionMask, 0L)
        java.util.Arrays.fill(attentionMask, 0, patches, 1L)

        val shape = (rows.toLong() shl 32) or (cols.toLong() and 0xFFFFFFFFL)
        if (shape != cachedShape) {
            HayaiGeometry.positionEmbeds(basePositionGrid, rows, cols, posEmbeds)
            HayaiGeometry.rope(rows, cols, ropeCos, ropeSin)
            cachedShape = shape
        }
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun argmax(logits: FloatArray): Int {
        var best = Float.NEGATIVE_INFINITY
        var index = 0
        val limit = minOf(VOCAB_SIZE, logits.size)
        for (i in 0 until limit) {
            if (logits[i] > best) {
                best = logits[i]
                index = i
            }
        }
        return index
    }

    override fun close() {
        initialized = false
        cachedShape = -1L
        closeInternal()
    }

    private fun closeInternal() {
        try {
            val buffers = buildList {
                if (::encPixelValues.isInitialized) add(encPixelValues)
                if (::encAttentionMask.isInitialized) add(encAttentionMask)
                if (::encPosEmbeds.isInitialized) add(encPosEmbeds)
                if (::encFeatures.isInitialized) add(encFeatures)
                if (::preVisual.isInitialized) add(preVisual)
                if (::preTokenIds.isInitialized) add(preTokenIds)
                if (::preCos.isInitialized) add(preCos)
                if (::preSin.isInitialized) add(preSin)
                if (::preMask.isInitialized) add(preMask)
                if (::preLogits.isInitialized) add(preLogits)
                if (::preCaches.isInitialized) addAll(preCaches)
                if (::decTokenIds.isInitialized) add(decTokenIds)
                if (::decCos.isInitialized) add(decCos)
                if (::decSin.isInitialized) add(decSin)
                if (::decMask.isInitialized) add(decMask)
                if (::decPosition.isInitialized) add(decPosition)
                if (::decCacheInputs.isInitialized) addAll(decCacheInputs)
                if (::decLogits.isInitialized) add(decLogits)
                if (::decCaches.isInitialized) addAll(decCaches)
            }
            for (buffer in buffers) buffer.close()

            if (::encoderModel.isInitialized) encoderModel.close()
            if (::prefillModel.isInitialized) prefillModel.close()
            if (::decodeModel.isInitialized) decodeModel.close()
        } catch (e: Throwable) {
            Log.e(TAG, "Error closing Hayai OCR models", e)
        } finally {
            // After the models: CompiledModel holds a reference to the
            // environment, so it must not be destroyed while they are alive.
            runCatching { environment?.close() }
            environment = null
        }
    }

    /**
     * Minimal reader for the shipped `position_base.npy`: a NumPy v1/v2 header
     * followed by little-endian float32 data.
     *
     * Only the header length is parsed — the shape is taken from the expected grid,
     * because the file is a fixed upstream artifact whose exact bytes are pinned by
     * [ModelCatalogue], so the failure worth catching is a wrong length, not an
     * unexpected shape.
     */
    private fun readPositionGrid(file: File): FloatArray {
        val raw = file.readBytes()
        require(raw.size > 12 && raw[0] == 0x93.toByte() && raw[1] == 'N'.code.toByte()) {
            "Not a NumPy array: ${file.name}"
        }
        val major = raw[6].toInt() and 0xFF
        val headerLength = when (major) {
            1 -> (raw[8].toInt() and 0xFF) or ((raw[9].toInt() and 0xFF) shl 8)
            2, 3 -> ByteBuffer.wrap(raw, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
            else -> throw IllegalArgumentException("Unsupported .npy version $major")
        }
        val dataOffset = if (major == 1) 10 + headerLength else 12 + headerLength
        val expected = HayaiGeometry.POS_ELEMS
        require(raw.size - dataOffset == expected * 4) {
            "Position grid is ${raw.size - dataOffset} bytes, expected ${expected * 4}"
        }
        val floats = FloatArray(expected)
        ByteBuffer.wrap(raw, dataOffset, expected * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer()
            .get(floats)
        return floats
    }
}