package app.mangajisho.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import app.mangajisho.ocr.models.ModelCatalogue
import app.mangajisho.ocr.models.ModelRepository
import app.mangajisho.ocr.models.ModelSpec
import java.nio.FloatBuffer
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Common interface for text-line detectors. A detector only produces geometry
 * (boxes in the bitmap's coordinate space); recognition is a separate concern,
 * so the same detector can drive any [OcrEngine].
 */
interface TextDetector {
    /** Stable id persisted in prefs (see [OcrEngineManager]). */
    val id: String

    /** Display name for the Settings → OCR detector picker. */
    val displayName: String

    /** One-line description for the detector picker. */
    val shortDescription: String

    /** True once the model is loaded and ready. */
    val isReady: Boolean

    /** Ensures the model is loaded. Safe to call repeatedly. */
    suspend fun ensureInitialized()

    /** Detects text-line boxes in [bitmap], in reading order. */
    suspend fun detect(bitmap: Bitmap): List<Rect>

    fun close()
}

/** How the detector scales the input before inference. */
enum class ResizeMode { LONG_SIDE, AREA }

/** Channel order fed to the model (matches the reference preprocessing). */
enum class ChannelOrder { RGB, BGR }

/** How detected boxes are ordered. */
enum class ReadingOrder { HORIZONTAL_ROWS, MANGA_BLOCKS }

/**
 * Configuration for a DBNet ([DbPostProcess]) detector backed by an ONNX
 * model. Lets PP-OCRv5 (general scene/document) and PP-OCRv6 manga (manga-tuned)
 * share one implementation while differing in model, resize rule, channel order,
 * DB post-processing thresholds and reading order.
 *
 * [id] doubles as the [app.mangajisho.ocr.models.ModelPack] id, so the
 * weights are resolved through [ModelRepository] and downloaded (or taken from
 * bundled assets) rather than read straight out of the APK.
 */
class DbDetectorConfig(
    val id: String,
    val displayName: String,
    val shortDescription: String,
    val modelSpec: ModelSpec,
    val resizeMode: ResizeMode,
    val channelOrder: ChannelOrder,
    val readingOrder: ReadingOrder,
    val maxSide: Int,
    val sizeMultiple: Int,
    val mean: FloatArray,
    val std: FloatArray,
    val thresh: Float,
    val boxThresh: Float,
    val unclipRatio: Float,
    val minSize: Int,
    val inputFallback: String = "x",
    val outputFallback: String = "fetch_name_0"
)

/** The detector configurations. */
object DbDetectors {
    val PPOCR_V5 = DbDetectorConfig(
        id = OcrEngineManager.DETECTOR_PPOCRV5,
        displayName = "PP-OCRv5",
        shortDescription = "General text detector",
        modelSpec = ModelCatalogue.V5_DETECTOR,
        resizeMode = ResizeMode.LONG_SIDE,
        channelOrder = ChannelOrder.RGB,
        readingOrder = ReadingOrder.HORIZONTAL_ROWS,
        maxSide = 960,
        sizeMultiple = 32,
        mean = floatArrayOf(0.485f, 0.456f, 0.406f),
        std = floatArrayOf(0.229f, 0.224f, 0.225f),
        thresh = 0.3f,
        boxThresh = 0.6f,
        unclipRatio = 1.5f,
        minSize = 3
    )

    val PPOCR_V6_MANGA = DbDetectorConfig(
        id = OcrEngineManager.DETECTOR_PPOCRV6_MANGA,
        displayName = "PP-OCRv6 Manga",
        shortDescription = "Manga-tuned, better on vertical text",
        // FP32, not the published FP16: ONNX Runtime on arm64 runs FP16 natively
        // and the detector's large (~960x960) inputs overflow to an all-zero
        // probability map there (no lines detected), while it is fine on x86_64.
        modelSpec = ModelCatalogue.V6_DETECTOR,
        resizeMode = ResizeMode.AREA,
        channelOrder = ChannelOrder.BGR,
        readingOrder = ReadingOrder.MANGA_BLOCKS,
        maxSide = 960,
        sizeMultiple = 32,
        mean = floatArrayOf(0.485f, 0.456f, 0.406f),
        std = floatArrayOf(0.229f, 0.224f, 0.225f),
        thresh = 0.15f,
        boxThresh = 0.25f,
        unclipRatio = 1.4f,
        minSize = 3
    )

    val all: List<DbDetectorConfig> = listOf(PPOCR_V5, PPOCR_V6_MANGA)
}

/**
 * DBNet text-line detector on ONNX Runtime, configured by [DbDetectorConfig].
 * Splits an OCR crop into individual lines (in reading order) before
 * recognition. Weights come from [ModelRepository] (downloaded on demand, or
 * copied from bundled assets in a dev build). Independent of any [OcrEngine],
 * so it can pair with any recognizer.
 */
class DbTextDetector(
    private val context: Context,
    private val config: DbDetectorConfig,
    /** Shared with the engines so weights resolve through one repository. */
    models: ModelRepository = ModelRepository(context)
) : TextDetector {

    override val id: String get() = config.id
    override val displayName: String get() = config.displayName
    override val shortDescription: String get() = config.shortDescription

    private val models: ModelRepository = models

    private val inferenceMutex = Mutex()
    @Volatile private var initialized = false

    private lateinit var session: OrtSession
    private var inputName = "x"
    private var outputName = "fetch_name_0"

    override val isReady: Boolean get() = initialized

    override suspend fun ensureInitialized() {
        if (initialized) return
        inferenceMutex.withLock {
            if (initialized) return
            // Download-only builds have nothing on disk yet; this is a no-op
            // there and requireFile() below raises ModelsMissingException.
            models.prepare(config.id)
            init()
        }
    }

    private fun init() {
        val modelPath = models.requireFile(config.id, config.modelSpec).absolutePath
        val cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(cpuThreads)
        }
        val env = OrtEnvironment.getEnvironment()
        session = env.createSession(modelPath, options)
        inputName = session.inputNames.firstOrNull() ?: config.inputFallback
        outputName = session.outputNames.firstOrNull() ?: config.outputFallback
        initialized = true
        Log.i(
            TAG,
            "${config.displayName} detector initialized (threads=$cpuThreads, in=$inputName, out=$outputName)"
        )
    }

    override suspend fun detect(bitmap: Bitmap): List<Rect> = withContext(Dispatchers.Default) {
        ensureInitialized()
        inferenceMutex.withLock {
            require(!bitmap.isRecycled) { "Input bitmap is recycled" }
            val (rw, rh) = when (config.resizeMode) {
                ResizeMode.LONG_SIDE -> DbPostProcess.resizeForLimit(
                    bitmap.width, bitmap.height, config.maxSide, config.sizeMultiple
                )
                ResizeMode.AREA -> DbPostProcess.resizeForDetection(
                    bitmap.width, bitmap.height, config.maxSide, config.sizeMultiple
                )
            }
            currentCoroutineContext().ensureActive()
            val boxes = runInference(bitmap, rw, rh)
            currentCoroutineContext().ensureActive()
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
        val bgr = config.channelOrder == ChannelOrder.BGR
        for (i in 0 until hw) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            val c0 = if (bgr) b else r
            val c2 = if (bgr) r else b
            nchw[i] = (c0 - config.mean[0]) / config.std[0]
            nchw[hw + i] = (g - config.mean[1]) / config.std[1]
            nchw[2 * hw + i] = (c2 - config.mean[2]) / config.std[2]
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
        val boxes = DbPostProcess.extractBoxes(
            prob, rw, rh,
            thresh = config.thresh,
            boxThresh = config.boxThresh,
            unclipRatio = config.unclipRatio,
            minSize = config.minSize
        )
        return when (config.readingOrder) {
            ReadingOrder.HORIZONTAL_ROWS -> DbPostProcess.sortReadingOrder(boxes)
            ReadingOrder.MANGA_BLOCKS -> DbPostProcess.sortMangaReadingOrder(
                boxes, pagePortrait = rh >= rw
            )
        }
    }

    override fun close() {
        initialized = false
        if (::session.isInitialized) {
            runCatching { session.close() }
        }
    }

    private companion object {
        const val TAG = "DbTextDetector"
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
     * Resize target for the PP-OCRv6 manga detector (`manga_det_v0.2`): long
     * side at most [limit] and both sides multiples of [multiple], except very
     * long strips (aspect > 2:1) which get the pixel budget of a 3:4 page at
     * [limit] instead (the model card's "area resize for long strips" rule).
     */
    fun resizeForDetection(width: Int, height: Int, limit: Int, multiple: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return multiple to multiple
        val longSide = max(width, height)
        val shortSide = min(width, height)
        val ratio = if (longSide.toFloat() / shortSide > 2f) {
            val area = width.toDouble() * height.toDouble()
            min(1.0, sqrt(0.75 * limit * limit / area)).toFloat()
        } else {
            limit.toFloat() / longSide
        }
        val rw = max((width * ratio / multiple).roundToInt() * multiple, multiple)
        val rh = max((height * ratio / multiple).roundToInt() * multiple, multiple)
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
        require(prob.size >= width * height) {
            "Mask size ${prob.size} < $width x $height: the ONNX output shape is out of sync " +
                "with the input preprocessing; refusing to index unknown bytes"
        }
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

    /** True when [b] is taller than wide (a vertical line). */
    private fun isVerticalBox(b: Box): Boolean = (b.bottom - b.top) > (b.right - b.left)

    /** Line cross-axis size: width for vertical lines, height for horizontal. */
    private fun thickness(b: Box): Float =
        if (isVerticalBox(b)) (b.right - b.left) else (b.bottom - b.top)

    private fun touches(a: Box, b: Box, grow: Float): Boolean {
        val g = grow * min(thickness(a), thickness(b))
        return !(a.right + g < b.left || b.right + g < a.left ||
            a.bottom + g < b.top || b.bottom + g < a.top)
    }

    /**
     * Area-weighted vote for the writing direction of a set of lines, mirroring
     * the reference PP-OCRv6_manga demo. Ambiguous (near-square) boxes fall back
     * to [pagePortrait] (a tall page is assumed vertical).
     */
    fun isVerticalOrientation(boxes: List<Box>, pagePortrait: Boolean): Boolean {
        var vertical = 0f
        var horizontal = 0f
        for (b in boxes) {
            val bw = b.right - b.left
            val bh = b.bottom - b.top
            val area = bw * bh
            when {
                bh > bw * 1.1f -> vertical += area
                bw > bh * 1.1f -> horizontal += area
                pagePortrait -> vertical += area * 0.5f
                else -> horizontal += area * 0.5f
            }
        }
        return vertical >= horizontal
    }

    /**
     * Column/row accumulator for the ordering passes.
     */
    private class BoxGroup<T> {
        val items = ArrayList<T>()
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE

        fun add(item: T, box: Box) {
            items.add(item)
            if (box.left < minX) minX = box.left
            if (box.right > maxX) maxX = box.right
            if (box.top < minY) minY = box.top
            if (box.bottom > maxY) maxY = box.bottom
        }
    }

    /**
     * Orders lines inside one block: vertical -> columns right-to-left, each
     * top-to-bottom; horizontal -> rows top-to-bottom, each left-to-right. A
     * direct port of the demo's `_order_lines`.
     */
    private fun orderLines(lines: List<Box>, vertical: Boolean): List<Box> =
        orderItemsByLines(lines, { it }, vertical)

    /**
     * Generic form of [orderLines]: the same column/row ordering applied to the
     * caller's own objects, so a block's members come out in exactly the order
     * the flat reading order puts its boxes in.
     */
    private fun <T> orderItemsByLines(
        lines: List<T>,
        boxOf: (T) -> Box,
        vertical: Boolean
    ): List<T> {
        if (vertical) {
            val cols = ArrayList<BoxGroup<T>>()
            for (b in lines.sortedByDescending { (boxOf(it).left + boxOf(it).right) / 2f }) {
                val box = boxOf(b)
                var placed = false
                for (c in cols) {
                    val overlap = min(box.right, c.maxX) - max(box.left, c.minX)
                    if (overlap > 0.5f * min(box.right - box.left, c.maxX - c.minX)) {
                        c.add(b, box); placed = true; break
                    }
                }
                if (!placed) cols.add(BoxGroup<T>().also { it.add(b, box) })
            }
            cols.sortByDescending { it.minX + it.maxX }
            return cols.flatMap { c -> c.items.sortedBy { boxOf(it).top } }
        }
        val rows = ArrayList<BoxGroup<T>>()
        for (b in lines.sortedBy { (boxOf(it).top + boxOf(it).bottom) / 2f }) {
            val box = boxOf(b)
            var placed = false
            for (r in rows) {
                val overlap = min(box.bottom, r.maxY) - max(box.top, r.minY)
                if (overlap > 0.5f * min(box.bottom - box.top, r.maxY - r.minY)) {
                    r.add(b, box); placed = true; break
                }
            }
            if (!placed) rows.add(BoxGroup<T>().also { it.add(b, box) })
        }
        rows.sortBy { it.minY + it.maxY }
        return rows.flatMap { r -> r.items.sortedBy { boxOf(it).left } }
    }

    /** One proximity block (a balloon): its lines in reading order + union bounds. */
    class MangaBlock(
        val lines: List<Box>,
        val minX: Float,
        val maxX: Float,
        val minY: Float,
        val maxY: Float
    )

    /** A whole page's blocks in reading order, plus the page's writing direction. */
    class GroupedPage(
        val blocks: List<MangaBlock>,
        val isVertical: Boolean
    )

    /** Block groups over arbitrary items: item lists in reading order + direction. */
    class GroupedItems<T>(val blocks: List<List<T>>, val isVertical: Boolean)

    /**
     * Block-aware manga reading order (port of the demo's `sort_reading_order_v2`):
     * lines are grouped into blocks (balloons) by proximity, blocks are ordered
     * on the page, then lines inside each block. Vertical pages read right-to-left,
     * horizontal pages left-to-right. Unlike [sortReadingOrder], this handles
     * vertical Japanese text correctly.
     *
     * [groupMangaBlocks] exposes the same grouping with the block structure
     * kept; this flat form is its concatenation, unchanged.
     */
    fun sortMangaReadingOrder(
        boxes: List<Box>,
        pagePortrait: Boolean = true,
        grow: Float = 0.6f
    ): List<Box> {
        val page = groupMangaBlocks(boxes, pagePortrait, grow)
        if (page.blocks.isEmpty()) return emptyList()
        val out = ArrayList<Box>(boxes.size)
        for (block in page.blocks) out.addAll(block.lines)
        return out
    }

    /**
     * The block structure behind [sortMangaReadingOrder], kept instead of
     * flattened: lines are grouped into blocks (balloons) by proximity
     * (union-find over same-direction neighbours closer than [grow] line
     * thicknesses), blocks are ordered on the page in reading order, and the
     * lines inside each block are ordered by [orderLines]. Each block carries
     * the union bounds of its lines, which is the text's bounding box — not
     * the balloon outline (that would need a segmentation model; proximity is
     * what the reading order has always used and it is what the block units
     * are built from).
     */
    fun groupMangaBlocks(
        boxes: List<Box>,
        pagePortrait: Boolean = true,
        grow: Float = 0.6f
    ): GroupedPage {
        val page = groupItemsIntoBlocks(boxes, { it }, pagePortrait, grow)
        return GroupedPage(
            page.blocks.map { ls ->
                MangaBlock(
                    ls,
                    ls.minOf { it.left }, ls.maxOf { it.right },
                    ls.minOf { it.top }, ls.maxOf { it.bottom }
                )
            },
            page.isVertical
        )
    }

    /**
     * Generic core of the block grouping: same union-find / band ordering as
     * the box version, but it permutes the *items* the caller gave it, so a
     * host can group its own line objects without re-associating bounds back
     * to them. Item order within a block and block order are identical to
     * [sortMangaReadingOrder]'s flat output.
     *
     * [requireSameDirection] relaxes the union rule for block units: the flat
     * reading order only merges same-direction lines (the demo's rule), but a
     * balloon's furigana is horizontal over vertical kanji columns — the most
     * common layout in manga — and a block that excludes it would hand the
     * per-block furigana cleanup a main text with its readings amputated into
     * a neighbouring block. Block units therefore merge across directions;
     * the bubble wall still separates everything else.
     */
    fun <T> groupItemsIntoBlocks(
        items: List<T>,
        boxOf: (T) -> Box,
        pagePortrait: Boolean = true,
        grow: Float = 0.6f,
        requireSameDirection: Boolean = true
    ): GroupedItems<T> {
        if (items.isEmpty()) return GroupedItems(emptyList(), pagePortrait)
        val boxes = items.map(boxOf)
        val isVertical = isVerticalOrientation(boxes, pagePortrait)
        val n = items.size

        val parent = IntArray(n) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val sameDir = isVerticalBox(boxes[i]) == isVerticalBox(boxes[j])
                val joined = if (sameDir) {
                    touches(boxes[i], boxes[j], grow)
                } else {
                    // Cross-direction (a horizontal furigana beside a vertical
                    // column): double radius. Furigana hugs its own column
                    // (measured pairing gap <= ~0.35 column width, 8-16px)
                    // but sits far from the *next* column over, so the wider
                    // reach still never bridges two columns of one balloon.
                    !requireSameDirection && touches(boxes[i], boxes[j], grow * 2f)
                }
                if (joined) {
                    parent[find(i)] = find(j)
                }
            }
        }

        val grouped = LinkedHashMap<Int, MutableList<T>>()
        for (i in 0 until n) grouped.getOrPut(find(i)) { ArrayList() }.add(items[i])

        data class Block(
            val lines: List<Box>,
            val members: List<T>,
            val minX: Float,
            val maxX: Float,
            val minY: Float,
            val maxY: Float
        )

        val blocks = ArrayList<Block>(grouped.size)
        for (ls in grouped.values) {
            val lsBoxes = ls.map(boxOf)
            val v = if (ls.size > 1) {
                lsBoxes.count { isVerticalBox(it) } * 2 >= ls.size
            } else {
                val b = lsBoxes[0]
                if (abs((b.bottom - b.top) - (b.right - b.left)) > 4f) {
                    isVerticalBox(b)
                } else {
                    isVertical
                }
            }
            // Members ordered exactly like their boxes: the block's line order
            // and the caller's item order are the same permutation.
            val orderedMembers = orderItemsByLines(ls, boxOf, v)
            val orderedBoxes = orderedMembers.map(boxOf)
            blocks.add(
                Block(
                    orderedBoxes,
                    orderedMembers,
                    lsBoxes.minOf { it.left }, lsBoxes.maxOf { it.right },
                    lsBoxes.minOf { it.top }, lsBoxes.maxOf { it.bottom }
                )
            )
        }
        blocks.sortBy { it.minY }

        class Band(val blocks: MutableList<Block>, var minY: Float, var maxY: Float)
        val bands = ArrayList<Band>()
        for (b in blocks) {
            var placed = false
            for (bd in bands) {
                val overlap = min(b.maxY, bd.maxY) - max(b.minY, bd.minY)
                if (overlap > 0.3f * min(b.maxY - b.minY, bd.maxY - bd.minY)) {
                    bd.blocks.add(b)
                    bd.minY = min(bd.minY, b.minY)
                    bd.maxY = max(bd.maxY, b.maxY)
                    placed = true
                    break
                }
            }
            if (!placed) bands.add(Band(mutableListOf(b), b.minY, b.maxY))
        }

        val ordered = ArrayList<List<T>>(blocks.size)
        for (bd in bands.sortedBy { it.minY }) {
            val inBand = if (isVertical) {
                bd.blocks.sortedByDescending { it.minX + it.maxX }
            } else {
                bd.blocks.sortedBy { it.minX + it.maxX }
            }
            for (b in inBand) ordered.add(b.members)
        }
        return GroupedItems(ordered, isVertical)
    }
}
