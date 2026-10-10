package com.du.mangajisho.anki

import android.graphics.Bitmap
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Screen-region screenshots for Anki `{screenshot}` fields — the Yomitan
 * `injectAnkiNoteScreenshot` path adapted to Android: the user picks a region
 * with the OCR selection overlay, the region is cropped from a screen frame,
 * encoded per the Anki screenshot settings, and stored in Anki's media
 * collection so `{screenshot}` renders the filename.
 *
 * Filename scheme mirrors the audio naming (service-stamped and timestamped,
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
 *
 * **The result may be [frame] itself.** `Bitmap.createBitmap(source, …)`
 * returns its source unchanged when the source is immutable and the subset is
 * the whole bitmap, which is exactly what a full-screen capture asks for. A
 * caller that recycles [frame] before it is done with the returned bitmap will
 * therefore recycle the crop, and `compress()` will throw on it. Encode first,
 * then free, and only recycle the result when `it !== frame`.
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

private val IMG_SRC_REGEX = Regex(
    """<img\b[^>]*\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",
    RegexOption.IGNORE_CASE
)

/**
 * Bare media filenames referenced by `<img src="...">` tags in [fieldValues],
 * in order (quoted or unquoted). Only flat filenames (no scheme, host or path)
 * qualify — those are the only ones that can live directly in the local media
 * cache / Anki's `collection.media`.
 */
fun imageFileNames(fieldValues: Collection<String>): List<String> =
    fieldValues.flatMap { value ->
        IMG_SRC_REGEX.findAll(value).mapNotNull { match ->
            val src = (
                match.groupValues[1] + match.groupValues[2] + match.groupValues[3]
                ).trim()
            if (src.isNotEmpty() && !src.contains("://") && !src.startsWith("/") && !src.contains('/')) {
                src
            } else {
                null
            }
        }.toList()
    }

/** Display state of a card's screenshot in the Anki tab. */
enum class CardImageState {
    /** The card's fields reference no local media image. */
    NONE,

    /** The card references an image and a local copy is available. */
    OK,

    /**
     * The card references an image, but no local copy could be resolved — it
     * wasn't cached and couldn't be read from Anki (e.g. Play-Store AnkiDroid
     * keeps its media in app-private storage other apps can't read).
     */
    UNREADABLE
}

/**
 * Classifies a card's screenshot for the Anki tab: [CardImageState.OK] when a
 * local copy resolved, [CardImageState.UNREADABLE] when the fields reference a
 * bare media image that isn't cached (so it can't be shown or zoomed), and
 * [CardImageState.NONE] when there's no local image reference at all.
 */
fun cardImageState(record: AnkiCardRecord): CardImageState = when {
    record.screenshotPath != null -> CardImageState.OK
    imageFileNames(record.fields.values).isNotEmpty() -> CardImageState.UNREADABLE
    else -> CardImageState.NONE
}

/** Note-type field names that conventionally hold a screenshot/image. */
private val SCREENSHOT_FIELD_NAMES =
    listOf("screenshot", "image", "picture", "picturefront", "photo", "snapshot", "img")

/** A whole `<img ...>` tag (any attributes/order). */
private val IMG_TAG_REGEX = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)

/**
 * Picks the field a screenshot should be written to on [card], given the
 * configured [formats]. Only fields that actually exist on the note are
 * returned, so the caller never writes to a field the note type doesn't have.
 * Priority:
 *  1. a configured format field (same note type) whose template uses `{screenshot}`
 *  2. an existing field named like a screenshot/image
 *  3. any field that already holds an `<img>` tag
 * Returns null when the note has no plausible screenshot field.
 */
fun screenshotFieldFor(card: AnkiCardRecord, formats: List<AnkiCardFormat>): String? {
    val matching = formats.filter {
        it.model.isNotBlank() && it.model.equals(card.model, ignoreCase = true)
    }.ifEmpty { formats }
    matching.forEach { format ->
        format.fields.entries
            .firstOrNull {
                usesScreenshotMarker(listOf(it.value.value)) && card.fields.containsKey(it.key)
            }
            ?.let { return it.key }
    }
    card.fields.keys
        .firstOrNull { name -> SCREENSHOT_FIELD_NAMES.any { it.equals(name, ignoreCase = true) } }
        ?.let { return it }
    card.fields.entries
        .firstOrNull { it.value.contains("<img", ignoreCase = true) }
        ?.let { return it.key }
    return null
}

/**
 * Returns [current] with the screenshot set to `<img src="[fileName]">`:
 * replaces an existing `<img>` tag (or an old filename reference) when there
 * is one, otherwise fills an empty field or appends.
 */
fun setScreenshotValue(current: String, fileName: String, oldFileName: String? = null): String {
    val img = "<img src=\"$fileName\" />"
    return when {
        oldFileName != null && current.contains(oldFileName) -> current.replace(oldFileName, fileName)
        IMG_TAG_REGEX.containsMatchIn(current) -> IMG_TAG_REGEX.replace(current, img)
        current.isBlank() -> img
        else -> "$current\n$img"
    }
}
