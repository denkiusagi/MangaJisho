package app.mangajisho.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import app.mangajisho.net.BoundedStreams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Cloud OCR via Google Lens' unofficial `v1/crupload` protobuf endpoint — the
 * same reverse-engineered backend owocr uses (see `references/owocr`), instead
 * of the paid Cloud Vision API.
 *
 * Stateless network engine: no models to load, so [isReady] is always true
 * and [ensureInitialized] is a no-op. Each lookup uploads one JPEG
 * (Chromium's encoding: quality 40, downscaled only when large) and reads
 * back the text-layout paragraphs. Needs an internet connection; failures
 * throw [IOException] with the HTTP status so the caller can toast it.
 *
 * Lens returns per-line geometry and a per-paragraph writing direction, so
 * [recognizeLines] reports real lines with real boxes — which is what enables
 * furigana cleanup (it needs geometry, and previously got none here). When the
 * response carries no geometry the method returns null and the caller falls
 * back to whole-image [recognizeText] as before.
 */
class LensOcrEngine(
    private val postprocessor: OcrTextPostprocessor = OcrTextPostprocessor()
) : OcrEngine {

    override val id: String get() = OcrEngineManager.ENGINE_LENS
    override val displayName: String get() = "Google Lens"
    override val shortDescription: String get() = "Most accurate, needs internet"

    override val builtInDetectorName: String get() = "Google Lens"

    override val isReady: Boolean get() = true

    /**
     * Whether the last [recognizeLines] response reported vertical text. Lens
     * states this per paragraph, which is more reliable than inferring
     * orientation from box shapes the way the DBNet path must. Null when the
     * server omitted it, so the caller can fall back to its own heuristic.
     */
    @Volatile
    private var verticalWriting: Boolean? = null

    /**
     * The layout parsed by the last [recognizeLines] that could not produce
     * boxes. [OcrEngineManager] calls [recognizeText] immediately afterwards in
     * that case, and without this the lookup would upload the same image twice.
     * Cleared on read so it can never be served for a later, unrelated lookup.
     */
    private val fallbackLayout = AtomicReference<List<LensProto.LensParagraph>?>()

    override val isVerticalText: Boolean? get() = verticalWriting

    override suspend fun ensureInitialized() {
        // Nothing to load: resolution happens per request over HTTPS.
    }

    override suspend fun recognizeText(image: Bitmap): String = withContext(Dispatchers.IO) {
        // Whole-image fallback (the response carried no per-line geometry, so
        // recognizeLines returned null). This does a blocking HttpURLConnection
        // upload, and the OCR host runs lookups on Dispatchers.Main, so it has
        // to switch dispatchers here exactly as recognizeLines does — otherwise
        // it is NetworkOnMainThreadException/ANR on the fallback path.
        val cached = fallbackLayout.getAndSet(null)
        val paragraphs = cached ?: requestLayout(image).first
        currentCoroutineContext().ensureActive()
        postprocessor.postprocess(LensProto.fullText(paragraphs))
    }

    /**
     * Recognizes [image] as individual lines with their boxes, using the
     * per-line geometry Lens already returns — see [lensLines].
     *
     * Returns null when the response carries no geometry at all, so the caller
     * falls back to whole-image [recognizeText] on that one uploaded response
     * (which [fallbackLayout] exists to avoid re-fetching).
     */
    override suspend fun recognizeLines(image: Bitmap): List<OcrLine>? = withContext(Dispatchers.IO) {
        require(!image.isRecycled) { "Input bitmap is recycled" }
        val (paragraphs, sentWidth, sentHeight) = requestLayout(image)
        currentCoroutineContext().ensureActive()
        verticalWriting = lensIsVertical(paragraphs)
        val lines = lensLines(
            paragraphs, image.width, image.height, sentWidth, sentHeight,
            postprocessor::postprocess
        )
        // Only reuse this response for a whole-image retry when we could not
        // build lines from it; otherwise the next lookup must hit the network.
        fallbackLayout.set(if (lines.isEmpty()) paragraphs else null)
        if (lines.isEmpty()) null else lines
    }

    /** Uploads [image] and returns its text layout plus the dimensions sent. */
    private suspend fun requestLayout(
        image: Bitmap
    ): Triple<List<LensProto.LensParagraph>, Int, Int> {
        require(!image.isRecycled) { "Input bitmap is recycled" }
        val (jpeg, width, height) = encodeForLens(image)
        val uuid = (SecureRandom().nextLong() and Long.MAX_VALUE)
        val payload = LensProto.buildRequest(jpeg, width, height, uuid)
        val response = postLens(payload)
        val errorType = runCatching { LensProto.serverErrorType(response) }.getOrNull()
        if (errorType != null) throw IOException("Google Lens server error (type $errorType)")
        return Triple(LensProto.parseResponse(response), width, height)
    }

    override fun close() {
        // Stateless: nothing to release.
    }

    /**
     * Chromium's upload encoding (`lens_bitmap_processing.cc` via
     * chrome-lens-py): JPEG quality 40, downscaled only when the image is
     * both large (area > 1.5 MP) and oversized (either side > 1600 px), to
     * `min(1600/w, 1600/h)`. Alpha is flattened onto white since JPEG has
     * none. Returns the bytes plus the dimensions the server must be told.
     */
    private fun encodeForLens(image: Bitmap): Triple<ByteArray, Int, Int> {
        var bitmap = image
        var scaled: Bitmap? = null
        var flat: Bitmap? = null
        try {
            val w = image.width
            val h = image.height
            if (w.toLong() * h > MAX_AREA && (w > MAX_SIDE || h > MAX_SIDE)) {
                val scale = minOf(MAX_SIDE / w.toFloat(), MAX_SIDE / h.toFloat())
                val nw = max(1, (w * scale).toInt())
                val nh = max(1, (h * scale).toInt())
                scaled = Bitmap.createScaledBitmap(image, nw, nh, true)
                bitmap = scaled
            }
            if (bitmap.hasAlpha()) {
                flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(flat)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(bitmap, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                bitmap = flat
            }
            ByteArrayOutputStream().use { bos ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bos)) {
                    throw IOException("Failed to JPEG-encode image for Google Lens")
                }
                return Triple(bos.toByteArray(), bitmap.width, bitmap.height)
            }
        } finally {
            if (scaled !== null && scaled !== image) scaled.recycle()
            flat?.recycle()
        }
    }

    private suspend fun postLens(payload: ByteArray): ByteArray {
        val context = currentCoroutineContext()
        var lastError: IOException? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            context.ensureActive()
            var connection: HttpURLConnection? = null
            var status = -1
            try {
                connection = (URL(LensProto.ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    doOutput = true
                    setFixedLengthStreamingMode(payload.size)
                    setRequestProperty("Content-Type", "application/x-protobuf")
                    setRequestProperty("X-Goog-Api-Key", LensProto.API_KEY)
                    setRequestProperty("User-Agent", "MangaJisho/1.0 (Android)")
                }
                // A blocking HTTP read is not cancellable by itself. Disconnect
                // the connection as soon as the job is cancelled so a cancelled
                // or timed-out Lens lookup unblocks immediately instead of
                // holding the request slot for the full read timeout.
                val cancelHandle = context[Job]?.invokeOnCompletion { cause ->
                    if (cause != null) runCatching { connection?.disconnect() }
                }
                try {
                    connection.outputStream.use { it.write(payload) }
                    status = connection.responseCode
                    context.ensureActive()
                    if (status == HttpURLConnection.HTTP_OK) {
                        return connection.inputStream.use {
                            BoundedStreams.readBytes(it, MAX_RESPONSE_BYTES, connection.contentLengthLong)
                        }
                    }
                    val detail = runCatching {
                        connection.errorStream?.use {
                            BoundedStreams.readText(it, MAX_ERROR_BYTES, connection.contentLengthLong)
                        }
                    }.getOrNull()
                    lastError = IOException(
                        "Google Lens request failed (HTTP $status)${detail?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""}"
                    )
                    // 4xx (other than rate-limit 429) is terminal; anything else retries.
                    if (status != 429 && status !in 500..599) throw lastError as IOException
                } finally {
                    cancelHandle?.dispose()
                }
            } catch (e: IOException) {
                context.ensureActive()
                lastError = e
                if (status != -1 && status != 429 && status !in 500..599) throw e
            } finally {
                connection?.disconnect()
            }
            if (attempt < MAX_ATTEMPTS - 1) delay(RETRY_DELAY_MS)
        }
        throw lastError ?: IOException("Google Lens request failed")
    }

    private companion object {
        const val MAX_AREA = 1_500_000L
        const val MAX_SIDE = 1600
        const val JPEG_QUALITY = 40

        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_ATTEMPTS = 2
        const val RETRY_DELAY_MS = 1_000L
        const val MAX_RESPONSE_BYTES = 16L * 1024 * 1024
        const val MAX_ERROR_BYTES = 64L * 1024
    }
}

/**
 * Turns a Lens text layout into one [OcrLine] per Lens **line**, with that
 * line's own geometry.
 *
 * **Lines, not paragraphs — the geometry is per line, and a paragraph can hold
 * both a word and its reading.** Verified live on `ocr_example_7.png`: Lens
 * returns one paragraph holding four lines, and the furigana is in there beside its
 * kanji:
 *
 * ```
 * line0 w=0.042 h=0.059   しず                 furigana for 静
 * line1 w=0.043 h=0.055   かえ                 furigana for 返
 * line2 w=0.101 h=0.518   なんだか静まり返って   the main text
 * line3 w=0.053 h=0.249   べっせかい み          furigana for 別世界 / 見
 * ```
 *
 * Collapsing that paragraph into one box (which this function used to do) leaves
 * `しずかえなんだか静まり返ってべっせかい み` — furigana interleaved into the middle
 * of the sentence, with nothing for the furigana cleanup to separate. Keeping
 * one line per box is what makes furigana pairing possible at all.
 *
 * The cost is the soft-wrap case: Lens joins a paragraph's lines with *no*
 * separator ([LensProto.fullText]), so two rows of one wrapped sentence now
 * arrive as two lines. That is already how every other line-based engine behaves
 * (PP-OCRv6 included), and the plain path re-joins them through
 * [stitchOcrLines] — which drops the line breaks and only inserts a space after
 * sentence punctuation, so ordinary wrapped text comes back unchanged.
 * [FuriganaSentence.joinLines] applies the same rule on the cleaned path.
 *
 * [sentWidth]/[sentHeight] are the dimensions the image was uploaded at, which
 * differ from the original bitmap when [LensOcrEngine.encodeForLens] downscaled
 * it. They only matter for pixel-unit boxes; normalized boxes scale by the
 * original size regardless.
 *
 * Lines with no geometry are dropped. An empty result means this response cannot
 * drive line-based OCR, and the caller falls back to whole-image text.
 *
 * [postprocess] is applied per line exactly as `Ppocrv6MangaOcrEngine` does, and
 * it is not optional: Lens emits a word separator *inside* furigana strings —
 * `べっせかい み` for the readings of 別世界 and 見 — and the furigana cleanup's
 * dynamic program cannot divide a string containing a space (no dictionary
 * reading does), so the whole run collapsed onto the last word. The
 * postprocessor drops a space that sits next to Japanese script, turning it into
 * `べっせかいみ`, which then splits correctly.
 */
internal fun lensLines(
    paragraphs: List<LensProto.LensParagraph>,
    imageWidth: Int,
    imageHeight: Int,
    sentWidth: Int = imageWidth,
    sentHeight: Int = imageHeight,
    postprocess: (String) -> String = { it }
): List<OcrLine> = paragraphs.flatMap { paragraph ->
    // Every line of a response shares one coordinate type; take it from whichever
    // line actually has geometry, since a paragraph may mix boxed/unboxed lines.
    val normalized = paragraph.lines.firstNotNullOfOrNull { it.box }?.normalized
    paragraph.lines.mapNotNull { line ->
        val box = line.box ?: return@mapNotNull null
        val text = postprocess(line.words.joinToString("") { it.text + it.separator })
        if (text.isBlank()) return@mapNotNull null
        val rect = box.toEdges(imageWidth, imageHeight, sentWidth, sentHeight, normalized ?: box.normalized)
        OcrLine(rect.toOcrBox(imageWidth, imageHeight), text)
    }
}

/**
 * Whether Lens reported any paragraph as vertical text, or null when it stated
 * no direction at all (it omits the field on some responses), in which case the
 * caller should infer orientation itself.
 */
internal fun lensIsVertical(paragraphs: List<LensProto.LensParagraph>): Boolean? =
    paragraphs.firstOrNull { it.writingDirection != null }?.isVertical

/**
 * A box's edges in floating point, before the final clamp to integer pixel
 * bounds. Kept separate from [OcrBox] so scaling happens once, in floats, and
 * the clamp is the only rounding step.
 */
private data class LensEdges(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {

    /** Rounds and clamps, keeping right/bottom from inverting below left/top. */
    fun toOcrBox(imageWidth: Int, imageHeight: Int): OcrBox {
        val l = left.roundToInt().coerceIn(0, imageWidth)
        val t = top.roundToInt().coerceIn(0, imageHeight)
        return OcrBox(
            left = l,
            top = t,
            right = right.roundToInt().coerceIn(l, imageWidth),
            bottom = bottom.roundToInt().coerceIn(t, imageHeight)
        )
    }
}

/**
 * Converts a Lens bounding box to image-space edges.
 *
 * Normalized boxes are fractions of the uploaded image, so scaling by the
 * original bitmap's size is correct even though the image may have been
 * downscaled before uploading (the aspect ratio is preserved, so the fractions
 * still address the same region). Pixel boxes are in the *uploaded* image's
 * units, hence the separate [sentWidth]/[sentHeight].
 */
private fun LensProto.LensBox.toEdges(
    imageWidth: Int,
    imageHeight: Int,
    sentWidth: Int,
    sentHeight: Int,
    normalized: Boolean
): LensEdges {
    val sx = if (normalized) imageWidth.toFloat() else imageWidth.toFloat() / sentWidth
    val sy = if (normalized) imageHeight.toFloat() else imageHeight.toFloat() / sentHeight
    val cx = centerX * sx
    val cy = centerY * sy
    val halfW = width * sx / 2f
    val halfH = height * sy / 2f
    return LensEdges(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
}
