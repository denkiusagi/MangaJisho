package app.mangajisho.ui.ocr

import kotlin.math.roundToInt

/** A small platform-free result type so decode sizing can be unit-tested on the JVM. */
internal data class DecodeDimensions(val width: Int, val height: Int)

/**
 * Power-of-two sample for BitmapFactory, constrained by the longer side only.
 * The shorter side must never prevent sampling a panorama or vertical strip.
 */
internal fun calculateInSampleSize(width: Int, height: Int, maxSide: Int): Int {
    if (width <= 0 || height <= 0 || maxSide <= 0) return 1
    var sample = 1
    while (sample <= Int.MAX_VALUE / 2) {
        val longSide = maxOf(width.toLong() / sample, height.toLong() / sample)
        if (longSide <= maxSide) break
        sample *= 2
    }
    return sample
}

/** Aspect-preserving final cap after decoding/rotating, including non-power-of-two ratios. */
internal fun fitDecodeDimensions(width: Int, height: Int, maxSide: Int): DecodeDimensions {
    if (width <= 0 || height <= 0) return DecodeDimensions(1, 1)
    if (maxSide <= 0) return DecodeDimensions(width, height)
    val longSide = maxOf(width, height)
    if (longSide <= maxSide) return DecodeDimensions(width, height)
    val scale = maxSide.toDouble() / longSide
    return DecodeDimensions(
        (width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1)
    )
}
