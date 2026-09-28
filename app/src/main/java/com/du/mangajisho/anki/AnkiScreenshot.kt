package com.du.mangajisho.anki

import android.graphics.Bitmap
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Screen-region screenshots for Anki `{screenshot}` fields — the Yomitan
 * `injectAnkiNoteScreenshot` path adapted to Android: the user picks a region
 * with the OCR selection overlay ([SelectionOverlayView]), the region is
 * cropped from a screen frame, encoded per the Anki screenshot settings, and
 * stored in Anki's media collection so `{screenshot}` renders the filename.
 *
 * Filename scheme mirrors [audioBaseName] (service-stamped and timestamped,
 * never word-named).
 */
data class ScreenshotUpload(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScreenshotUpload) return false
        return bytes.contentEquals(other.bytes) &&
            fileName == other.fileName &&
            mimeType == other.mimeType
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + mimeType.hashCode()
        return result
    }
}

/** Yomitan-style media basename (`mangajisho_screenshot_<yyyyMMdd_HHmmss_SSS>.<ext>`). */
fun screenshotFileName(format: String, nowMs: Long = System.currentTimeMillis()): String {
    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }.format(java.util.Date(nowMs))
    return "mangajisho_screenshot_$stamp.${screenshotExtension(format)}"
}

fun screenshotExtension(format: String): String =
    if (format.equals("jpeg", ignoreCase = true) || format.equals("jpg", ignoreCase = true)) {
        "jpg"
    } else {
        "png"
    }

fun screenshotMimeType(format: String): String =
    if (screenshotExtension(format) == "jpg") "image/jpeg" else "image/png"

/**
 * Crops [frame] to [rect] (clamped to the bitmap bounds). Null when the
 * clamped region is empty. Shared by the popup flow (accessibility-screenshot
 * frame) and the in-app flow (PixelCopy frame) so both crop identically.
 */
fun cropToScreenshot(frame: Bitmap, rect: Rect): Bitmap? {
    val w = frame.width
    val h = frame.height
    if (w <= 0 || h <= 0) return null
    val left = rect.left.coerceIn(0, w - 1)
    val top = rect.top.coerceIn(0, h - 1)
    val right = rect.right.coerceIn(left + 1, w)
    val bottom = rect.bottom.coerceIn(top + 1, h)
    if (right <= left || bottom <= top) return null
    return Bitmap.createBitmap(frame, left, top, right - left, bottom - top)
}

/**
 * Encodes [bitmap] per the Anki screenshot settings. Null when the bitmap
 * has nothing to encode or compression fails.
 */
fun encodeScreenshot(
    bitmap: Bitmap,
    format: String,
    quality: Int,
    nowMs: Long = System.currentTimeMillis()
): ScreenshotUpload? {
    if (bitmap.width <= 0 || bitmap.height <= 0) return null
    val compressFormat = if (screenshotExtension(format) == "jpg") {
        Bitmap.CompressFormat.JPEG
    } else {
        Bitmap.CompressFormat.PNG
    }
    return try {
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(compressFormat, quality.coerceIn(1, 100), out)) return null
        val bytes = out.toByteArray()
        if (bytes.isEmpty()) return null
        ScreenshotUpload(bytes, screenshotFileName(format, nowMs), screenshotMimeType(format))
    } catch (_: Exception) {
        null
    }
}

/** True when any card-format field value uses the `{screenshot}` marker. */
fun usesScreenshotMarker(fieldValues: Collection<String>): Boolean =
    fieldValues.any { SCREENSHOT_MARKER_REGEX.containsMatchIn(it) }

private val SCREENSHOT_MARKER_REGEX = Regex("\\{screenshot\\}")
