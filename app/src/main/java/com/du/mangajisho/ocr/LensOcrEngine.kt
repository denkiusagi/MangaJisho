package com.du.mangajisho.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import kotlin.math.max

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
 */
class LensOcrEngine(
    private val postprocessor: OcrTextPostprocessor = OcrTextPostprocessor()
) : OcrEngine {

    override val id: String get() = OcrEngineManager.ENGINE_LENS
    override val displayName: String get() = "Google Lens"
    override val shortDescription: String get() = "Most accurate, handles stylized text — needs internet"

    override val isReady: Boolean get() = true

    override suspend fun ensureInitialized() {
        // Nothing to load: resolution happens per request over HTTPS.
    }

    override suspend fun recognizeText(image: Bitmap): String = withContext(Dispatchers.IO) {
        require(!image.isRecycled) { "Input bitmap is recycled" }
        val (jpeg, width, height) = encodeForLens(image)
        val uuid = (SecureRandom().nextLong() and Long.MAX_VALUE)
        val payload = LensProto.buildRequest(jpeg, width, height, uuid)
        val response = postLens(payload)
        val errorType = runCatching { LensProto.serverErrorType(response) }.getOrNull()
        if (errorType != null) throw IOException("Google Lens server error (type $errorType)")
        val paragraphs = LensProto.parseResponse(response)
        postprocessor.postprocess(LensProto.fullText(paragraphs))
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
        var lastError: IOException? = null
        repeat(MAX_ATTEMPTS) { attempt ->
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
                connection.outputStream.use { it.write(payload) }
                status = connection.responseCode
                if (status == HttpURLConnection.HTTP_OK) {
                    return connection.inputStream.use { it.readBytes() }
                }
                val detail = runCatching {
                    connection.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }
                }.getOrNull()
                lastError = IOException(
                    "Google Lens request failed (HTTP $status)${detail?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""}"
                )
                // 4xx (other than rate-limit 429) is terminal; anything else retries.
                if (status != 429 && status !in 500..599) throw lastError as IOException
            } catch (e: IOException) {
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
    }
}
