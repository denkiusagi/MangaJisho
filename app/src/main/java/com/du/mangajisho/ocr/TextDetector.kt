package com.du.mangajisho.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import java.util.ArrayDeque
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Text-line detection via PP-OCRv5 mobile det (DBNet) on ONNX Runtime.
 *
 * Used to split an OCR crop into individual text lines before recognition:
 * the model outputs a probability map, [DbPostProcess] turns it into boxes,
 * and each box is cropped (in reading order) and sent to the OCR engine
 * separately. Models are resolved through [ensureModelFiles] from the bundled
 * `assets/ocr_det/` (the same seam as Baberu's downloader).
 */
class TextDetector(private val context: Context) {

    private val inferenceMutex = Mutex()
    @Volatile private var initialized = false

    private lateinit var session: OrtSession
    private var inputName = "x"
    private var outputName = "fetch_name_0"

    val isReady: Boolean get() = initialized

    suspend fun ensureInitialized() {
        if (initialized) return
        inferenceMutex.withLock {
            if (!initialized) init()
        }
    }

    private fun init() {
        val filesDir = File(context.filesDir, ASSET_DIR).apply { mkdirs() }
        val modelPath = ensureModelFiles(filesDir, MODEL_FILE)
        val cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(cpuThreads)
        }
        val env = OrtEnvironment.getEnvironment()
        session = env.createSession(modelPath, options)
        inputName = session.inputNames.firstOrNull() ?: INPUT_FALLBACK
        outputName = session.outputNames.firstOrNull() ?: OUTPUT_FALLBACK
        initialized = true
        Log.i(TAG, "Text detector initialized (threads=$cpuThreads, in=$inputName, out=$outputName)")
    }

    /** Resolves the model in [dir], copying the bundled asset when missing/mismatched. */
    private fun ensureModelFiles(dir: File, name: String): String {
        val target = File(dir, name)
        val assetLength = runCatching {
            context.assets.openFd("$ASSET_DIR/$name").use { it.length }
        }.getOrNull()
        if (!target.exists() || (assetLength != null && target.length() != assetLength)) {
            context.assets.open("$ASSET_DIR/$name").use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return target.absolutePath
    }

    /**
     * Detects text lines in [bitmap] and returns their bounding boxes in the
     * bitmap's coordinate space, sorted in reading order (top-to-bottom,
     * left-to-right within a row).
     */
    suspend fun detect(bitmap: Bitmap): List<Rect> = withContext(Dispatchers.Default) {
        ensureInitialized()
        inferenceMutex.withLock {
            require(!bitmap.isRecycled) { "Input bitmap is recycled" }
            val scaled = DbPostProcess.resizeForLimit(
                bitmap.width, bitmap.height, MAX_SIDE, SIZE_MULTIPLE
            )
            val rw = scaled.first
            val rh = scaled.second
            val boxes = runInference(bitmap, rw, rh)
            val sx = bitmap.width.toFloat() / rw
            val sy = bitmap.height.toFloat() / rh
            boxes.map { b ->
                Rect(
                    floor(b.left * sx).toInt().coerceIn(0, bitmap.width - 1),
                    floor(b.top * sy).toInt().coerceIn(0, bitmap.height - 1),
                    ceil(b.right * sx).toInt().coerceIn(1, bitmap.width),
                    ceil(b.bottom * sy).toInt().coerceIn(1, bitmap.height)
                )
            }.filter { it.width() > 0 && it.height() > 0 }
        }
    }

    private fun runInference(bitmap: Bitmap, rw: Int, rh: Int): List<DbPostProcess.Box> {
        val pixels = IntArray(rw * rh)
        val scaled = Bitmap.createScaledBitmap(bitmap, rw, rh, true)
        try {
            scaled.getPixels(pixels, 0, rw, 0, 0, rw, rh)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        val nchw = FloatArray(3 * rw * rh)
        val hw = rw * rh
        for (i in 0 until hw) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            nchw[i] = (r - MEAN[0]) / STD[0]
            nchw[hw + i] = (g - MEAN[1]) / STD[1]
            nchw[2 * hw + i] = (b - MEAN[2]) / STD[2]
        }
        val env = OrtEnvironment.getEnvironment()
        val prob: FloatArray
        OnnxTensor.createTensor(
            env, FloatBuffer.wrap(nchw), longArrayOf(1, 3, rh.toLong(), rw.toLong())
        ).use { input ->
            session.run(mapOf(inputName to input)).use { result ->
                val out = result.get(outputName)
                    .orElseThrow { IllegalStateException("Missing ONNX output $outputName") } as OnnxTensor
                val buffer = out.floatBuffer
                prob = FloatArray(buffer.remaining())
                buffer.get(prob)
            }
        }
        return DbPostProcess.sortReadingOrder(DbPostProcess.extractBoxes(prob, rw, rh))
    }

    fun close() {
        initialized = false
        if (::session.isInitialized) {
            runCatching { session.close() }
        }
    }

    private companion object {
        const val TAG = "TextDetector"
        const val ASSET_DIR = "ocr_det"
        const val MODEL_FILE = "ch_PP-OCRv5_mobile_det.onnx"
        const val INPUT_FALLBACK = "x"
        const val OUTPUT_FALLBACK = "fetch_name_0"

        const val MAX_SIDE = 960
        const val SIZE_MULTIPLE = 32

        // PP-OCR det normalization (scale 1/255, ImageNet mean/std), RGB, NCHW.
        val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}

/**
 * Pure-JVM PP-OCR (DBNet) post-processing: probability map -> text boxes, plus
 * reading-order sorting. Kept free of Android types so it is unit-testable.
 */
internal object DbPostProcess {

    data class Box(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val score: Float
    )

    /** Resizes so the longest side is at most [limit] and both sides are multiples of [multiple]. */
    fun resizeForLimit(width: Int, height: Int, limit: Int, multiple: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return multiple to multiple
        var rw: Int
        var rh: Int
        if (max(height, width) > limit) {
            if (height > width) {
                val ratio = limit.toFloat() / height
                rh = limit
                rw = (width * ratio / multiple).roundToInt() * multiple
            } else {
                val ratio = limit.toFloat() / width
                rw = limit
                rh = (height * ratio / multiple).roundToInt() * multiple
            }
        } else {
            rw = (width.toFloat() / multiple).roundToInt() * multiple
            rh = (height.toFloat() / multiple).roundToInt() * multiple
        }
        rw = max(rw, multiple)
        rh = max(rh, multiple)
        return rw to rh
    }

    /**
     * DBNet boxes: threshold the probability map, label connected components,
     * keep components whose mean probability and size pass the thresholds, and
     * expand ("unclip") each box so glyph edges are not clipped.
     */
    fun extractBoxes(
        prob: FloatArray,
        width: Int,
        height: Int,
        thresh: Float = 0.3f,
        boxThresh: Float = 0.6f,
        unclipRatio: Float = 1.5f,
        minSize: Int = 3
    ): List<Box> {
        if (width <= 0 || height <= 0) return emptyList()
        val mask = BooleanArray(width * height) { prob[it] > thresh }
        val visited = BooleanArray(width * height)
        val boxes = ArrayList<Box>()
        val queue = ArrayDeque<Int>()
        for (start in 0 until width * height) {
            if (!mask[start] || visited[start]) continue
            queue.clear()
            queue.addLast(start)
            visited[start] = true
            var left = Int.MAX_VALUE
            var top = Int.MAX_VALUE
            var right = Int.MIN_VALUE
            var bottom = Int.MIN_VALUE
            var sum = 0.0
            var count = 0
            while (queue.isNotEmpty()) {
                val idx = queue.removeFirst()
                val x = idx % width
                val y = idx / width
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                sum += prob[idx]
                count++
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val nIdx = ny * width + nx
                        if (mask[nIdx] && !visited[nIdx]) {
                            visited[nIdx] = true
                            queue.addLast(nIdx)
                        }
                    }
                }
            }
            val bw = right - left + 1
            val bh = bottom - top + 1
            if (bw < minSize || bh < minSize) continue
            val score = (sum / count).toFloat()
            if (score < boxThresh) continue
            val spread = (bw * bh) * unclipRatio / (2f * (bw + bh))
            boxes.add(Box(left - spread, top - spread, right + 1 + spread, bottom + 1 + spread, score))
        }
        return boxes
    }

    /**
     * Reading order: top-to-bottom rows (boxes whose vertical extents overlap
     * enough belong to the same row), left-to-right within a row.
     */
    fun sortReadingOrder(boxes: List<Box>): List<Box> {
        val sorted = boxes.sortedBy { it.top }
        val rows = ArrayList<MutableList<Box>>()
        for (box in sorted) {
            var placed = false
            for (row in rows) {
                val rowTop = row.minOf { it.top }
                val rowBottom = row.maxOf { it.bottom }
                val overlap = min(rowBottom, box.bottom) - max(rowTop, box.top)
                val minHeight = min(rowBottom - rowTop, box.bottom - box.top)
                if (overlap > 0.5f * minHeight) {
                    row.add(box)
                    placed = true
                    break
                }
            }
            if (!placed) rows.add(mutableListOf(box))
        }
        val out = ArrayList<Box>(boxes.size)
        for (row in rows) out.addAll(row.sortedBy { it.left })
        return out
    }
}
