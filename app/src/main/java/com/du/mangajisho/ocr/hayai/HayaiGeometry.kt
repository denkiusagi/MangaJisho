package com.du.mangajisho.ocr.hayai

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Host-side tensor construction for Hayai OCR v2.1 (SigLIP2 encoder + causal
 * transformer decoder).
 *
 * The three exported graphs deliberately take their positional inputs as *graph
 * inputs* rather than computing them, so that the export stays shape-dynamic.
 * Everything in this file therefore has to be produced here, in exactly the layout
 * the reference implementation (`hayai_ocr/litert.py` 2.1.0 and the exporter's
 * `inference_kv.py`) feeds them.
 *
 * Four separate things are positional and each is easy to get subtly wrong:
 *
 * 1. [targetSize] — the image is **not** squashed to a square. A binary search
 *    picks the largest scale whose patch grid still fits [MAX_PATCHES], each side
 *    rounded *up* to a multiple of [PATCH_SIZE]. This is what keeps a wide bubble
 *    from being distorted.
 * 2. [patchify] — the encoder's input is not an image tensor but a list of
 *    flattened RGB patches, zero-padded to a fixed [MAX_PATCHES].
 * 3. [positionEmbeds] — the SigLIP2 16x16x768 grid is bilinearly resampled to the
 *    actual patch grid, and the unused tail is filled with a **copy of row 0**,
 *    not with zeros. Filling it with zeros silently changes the encoder output
 *    for every crop that is not exactly 256 patches.
 * 4. [rope] — visual rows carry 2D mRoPE (`gy‖gx`) and text rows 1D RoPE, and the
 *    two blocks sit at fixed offsets [MAX_PATCHES] and below, not adjacent to the
 *    real visual rows.
 *
 * Pure JVM (no android.* imports) so it can be unit-tested against vectors
 * captured from the reference implementation.
 */
object HayaiGeometry {

    /** Side of one patch; the encoder's ViT stride. */
    const val PATCH_SIZE = 16

    /** Fixed visual token count fed to the graphs, padding included. */
    const val MAX_PATCHES = 256

    /** Fixed text token slots (BOS at [MAX_PATCHES], then up to 63 generated). */
    const val MAX_TEXT = 64

    /** Total sequence length: [MAX_PATCHES] visual + [MAX_TEXT] text. */
    const val TOTAL = MAX_PATCHES + MAX_TEXT

    /** Half of the head dimension: 64 / 2. RoPE pairs live in this width. */
    const val D_AXIS = 32

    /** One patch flattened: [PATCH_SIZE] * [PATCH_SIZE] * 3 (RGB interleaved). */
    const val PATCH_DIM = PATCH_SIZE * PATCH_SIZE * 3

    /** Side of the base position-embedding grid that ships in `position_base.npy`. */
    const val BASE_GRID = PATCH_SIZE

    /** Elements of one `cos` or `sin` table. */
    const val ROPE_ELEMS = TOTAL * D_AXIS

    /** Elements of the [MAX_PATCHES] x [PATCH_DIM] patch tensor. */
    const val PATCH_ELEMS = MAX_PATCHES * PATCH_DIM

    /** Elements of the [MAX_PATCHES] x [PATCH_DIM] position tensor. */
    const val POS_ELEMS = MAX_PATCHES * PATCH_DIM

    /** Elements of the 1 x 1 x [TOTAL] x [TOTAL] prefill attention mask. */
    const val PREFILL_MASK_ELEMS = TOTAL * TOTAL

    /**
     * Highest number of generated tokens. Bounded by the RoPE table: the text block
     * starts at [MAX_PATCHES] and holds [MAX_TEXT] rows, so the last position that
     * can be fed to the decode graph is `MAX_PATCHES + MAX_TEXT - 1`.
     */
    const val MAX_NEW_TOKENS = MAX_TEXT

    private const val ROPE_THETA = 10000.0

    /**
     * Additive attention mask floor. Matches the reference's `-1e9`: large enough
     * to vanish under the softmax, small enough not to overflow to NaN if a whole
     * row ends up masked.
     */
    private const val MASK_BLOCKED = -1e9f

    private const val EPS = 1e-5

    /** Inverse RoPE wavelengths, `theta^(-2k/D_AXIS)` for k in 0 until D_AXIS/2. */
    private val freqs = DoubleArray(D_AXIS / 2) { ROPE_THETA.pow(-(2.0 * it) / D_AXIS) }

    // ------------------------------------------------------------------
    // 1. Target size
    // ------------------------------------------------------------------

    /**
     * Largest patch-aligned size whose patch grid still fits [MAX_PATCHES], as
     * `[targetHeight, targetWidth]`.
     *
     * Aspect ratio is preserved (both sides are scaled by the *same* factor) and
     * each is rounded up to a multiple of [PATCH_SIZE], so even a 10x10 input comes
     * back as a full 16x16 grid — the reference deliberately upscales small crops
     * rather than under-filling the encoder.
     *
     * Port of `_get_scaled_size` in `hayai_ocr/litert.py`.
     */
    fun targetSize(height: Int, width: Int): IntArray {
        require(height > 0 && width > 0) { "Empty image: ${width}x$height" }
        fun scaled(scale: Double, size: Int): Int =
            maxOf(ceil(size * scale / PATCH_SIZE).toInt() * PATCH_SIZE, PATCH_SIZE)

        var low = EPS / 10
        var high = 100.0
        while (high - low >= EPS) {
            val mid = (low + high) / 2
            val th = scaled(mid, height)
            val tw = scaled(mid, width)
            if ((th / PATCH_SIZE) * (tw / PATCH_SIZE) <= MAX_PATCHES) low = mid else high = mid
        }
        return intArrayOf(scaled(low, height), scaled(low, width))
    }

    // ------------------------------------------------------------------
    // 2. Patchification
    // ------------------------------------------------------------------

    /**
     * Writes the [MAX_PATCHES] x [PATCH_DIM] patch tensor for an image already
     * resized to [targetHeight] x [targetWidth], read from [pixels] in ARGB_8888
     * order (what `Bitmap.getPixels` produces).
     *
     * Padding rows are zeroed, matching upstream's `np.zeros(...)`.
     *
     * Within a patch the order is row, then column, then channel — the result of
     * upstream's
     * `arr.reshape(ph,16,pw,16,3).transpose(0,2,1,3,4).reshape(n,768)` — so patch
     * `p` covers grid cell (p / pw, p % pw).
     *
     * Normalisation is `(v / 255 - 0.5) / 0.5`, evaluated as a reciprocal multiply
     * and a `* 2` (both exact in binary floating point) so it tracks the
     * reference's float32 arithmetic.
     */
    fun patchify(pixels: IntArray, targetWidth: Int, targetHeight: Int, out: FloatArray) {
        require(out.size >= PATCH_ELEMS) { "Patch tensor too small: ${out.size}" }
        require(targetWidth % PATCH_SIZE == 0 && targetHeight % PATCH_SIZE == 0) {
            "Target is not patch-aligned: ${targetWidth}x$targetHeight"
        }
        require(pixels.size >= targetWidth * targetHeight) {
            "Pixel buffer too small: ${pixels.size} < ${targetWidth * targetHeight}"
        }
        java.util.Arrays.fill(out, 0, PATCH_ELEMS, 0f)

        val cols = targetWidth / PATCH_SIZE
        val rows = targetHeight / PATCH_SIZE
        val patches = rows * cols
        require(patches <= MAX_PATCHES) { "Patch grid exceeds $MAX_PATCHES: ${rows}x$cols" }

        val inv255 = 1f / 255f
        var patch = 0
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                var index = patch * PATCH_DIM
                for (y in 0 until PATCH_SIZE) {
                    val srcRow = (row * PATCH_SIZE + y) * targetWidth + col * PATCH_SIZE
                    for (x in 0 until PATCH_SIZE) {
                        val argb = pixels[srcRow + x]
                        out[index++] = ((argb shr 16 and 0xFF) * inv255 - 0.5f) * 2f
                        out[index++] = ((argb shr 8 and 0xFF) * inv255 - 0.5f) * 2f
                        out[index++] = ((argb and 0xFF) * inv255 - 0.5f) * 2f
                    }
                }
                patch++
            }
        }
    }

    // ------------------------------------------------------------------
    // 3. RoPE
    // ------------------------------------------------------------------

    /**
     * Fills [cosOut] and [sinOut] with the [TOTAL] x [D_AXIS] rotary tables for a
     * [patchRows] x [patchCols] grid.
     *
     * Rows `0 until patchRows * patchCols` carry the 2D mRoPE frequencies as
     * `gy‖gx` (16 columns of row frequency, then 16 of column frequency). Rows
     * [MAX_PATCHES] until [TOTAL] carry the 1D text frequencies, duplicated into
     * both halves. Rows in between are unused and left as `cos=1, sin=0`, which is
     * what upstream writes and what a position of 0 would give anyway.
     */
    fun rope(patchRows: Int, patchCols: Int, cosOut: FloatArray, sinOut: FloatArray) {
        require(cosOut.size >= ROPE_ELEMS && sinOut.size >= ROPE_ELEMS) {
            "RoPE tables too small: ${cosOut.size}/${sinOut.size}"
        }
        java.util.Arrays.fill(cosOut, 0, ROPE_ELEMS, 1f)
        java.util.Arrays.fill(sinOut, 0, ROPE_ELEMS, 0f)

        val half = D_AXIS / 2
        for (row in 0 until patchRows) {
            for (col in 0 until patchCols) {
                val base = (row * patchCols + col) * D_AXIS
                for (k in 0 until half) {
                    val gy = row * freqs[k]
                    val gx = col * freqs[k]
                    cosOut[base + k] = cos(gy).toFloat()
                    cosOut[base + half + k] = cos(gx).toFloat()
                    sinOut[base + k] = sin(gy).toFloat()
                    sinOut[base + half + k] = sin(gx).toFloat()
                }
            }
        }
        for (t in 0 until MAX_TEXT) {
            val base = (MAX_PATCHES + t) * D_AXIS
            for (k in 0 until half) {
                val angle = t * freqs[k]
                cosOut[base + k] = cos(angle).toFloat()
                cosOut[base + half + k] = cos(angle).toFloat()
                sinOut[base + k] = sin(angle).toFloat()
                sinOut[base + half + k] = sin(angle).toFloat()
            }
        }
    }

    // ------------------------------------------------------------------
    // 4. Position embeddings
    // ------------------------------------------------------------------

    /**
     * Fills the [MAX_PATCHES] x [PATCH_DIM] position tensor for a
     * [patchRows] x [patchCols] grid from the shipped [base] grid
     * ([BASE_GRID] * [BASE_GRID] * [PATCH_DIM] floats, row-major).
     *
     * A grid of exactly 16x16 is the shipped grid verbatim — the reference
     * short-circuits that case, and doing the same keeps the most common case free
     * of 768 resamples. Anything else is bilinearly resampled per channel.
     *
     * The unused tail is a **copy of the first row**, not zeros. This is the one
     * detail most likely to be "fixed" by mistake: padded visual positions are
     * masked out of attention but are still fed through the patch embedding, so
     * changing them changes the encoder output for every non-256-patch crop.
     */
    fun positionEmbeds(base: FloatArray, patchRows: Int, patchCols: Int, out: FloatArray) {
        require(base.size >= POS_ELEMS) { "Base grid too small: ${base.size}" }
        require(out.size >= POS_ELEMS) { "Position tensor too small: ${out.size}" }

        if (patchRows == BASE_GRID && patchCols == BASE_GRID) {
            System.arraycopy(base, 0, out, 0, POS_ELEMS)
            return
        }

        val patches = patchRows * patchCols
        val h = axisTaps(BASE_GRID, patchRows)
        val w = axisTaps(BASE_GRID, patchCols)

        for (channel in 0 until PATCH_DIM) {
            var patch = 0
            for (row in 0 until patchRows) {
                val rowTaps = h.span[row]
                for (col in 0 until patchCols) {
                    val colTaps = w.span[col]
                    var acc = 0f
                    for (ty in 0 until rowTaps) {
                        val wy = h.weightAt(row, ty)
                        val srcRow = h.sourceIndex(row, ty) * BASE_GRID
                        for (tx in 0 until colTaps) {
                            acc += wy * w.weightAt(col, tx) *
                                base[(srcRow + w.sourceIndex(col, tx)) * PATCH_DIM + channel]
                        }
                    }
                    out[patch * PATCH_DIM + channel] = acc
                    patch++
                }
            }
        }
        // Padded positions repeat the first row (upstream `pos[0, n:] = out[0:1]`).
        var at = patches * PATCH_DIM
        while (at < POS_ELEMS) {
            val end = minOf(at + PATCH_DIM, POS_ELEMS)
            System.arraycopy(out, 0, out, at, end - at)
            at = end
        }
    }

/**
 * One axis of PIL's separable bilinear filter, precomputed so [positionEmbeds]
 * does not re-derive it for each of the 768 channels.
 *
 * The kernel was reverse-engineered from PIL's actual output rather than from its
 * source, and reproduces it to ~3e-8 (float32 noise) for every destination size
 * from 1 to 64 in both directions. The rules that matter, each of which differs
 * from the "obvious" formulation:
 *
 *  - `scale = src / dst` and `support = max(1, scale)`: when *minifying*, the
 *    kernel widens with the ratio instead of aliasing.
 *  - `centre = (j + 0.5) * scale - 0.5`, PIL's half-pixel convention with the
 *    trailing `- 0.5` — not `align_corners`.
 *  - The window is the **open** interval `|x - centre| < support`, clipped to
 *    `[0, src)`. A closed interval, or a rounded `xmin`, shifts every tap by one
 *    and is visibly wrong on magnification.
 *  - Weights are `1 - |x - centre| / support` and are then **renormalised**. PIL
 *    renormalises, so an edge sample whose taps were clipped still sums to 1
 *    rather than dimming; dropping the renormalisation breaks every border patch.
 */
private fun axisTaps(srcSize: Int, dstSize: Int): AxisTaps {
    val first = IntArray(dstSize)
    val span = IntArray(dstSize)
    val weight = FloatArray(dstSize * MAX_TAPS)

    val scale = srcSize.toDouble() / dstSize
    val support = maxOf(BILINEAR_SUPPORT, scale)

    for (j in 0 until dstSize) {
        val centre = (j + 0.5) * scale - 0.5
        // The window is the run of x whose distance from centre is under support.
        var from = 0
        while (from < srcSize && abs(from - centre) >= support) from++
        var count = 0
        var sum = 0f
        var x = from
        while (x < srcSize && abs(x - centre) < support && count < MAX_TAPS) {
            val w = (1.0 - abs(x - centre) / support).toFloat()
            weight[j * MAX_TAPS + count] = w
            sum += w
            count++
            x++
        }
        first[j] = from
        span[j] = count
        if (sum > 0f) {
            val row = j * MAX_TAPS
            for (t in 0 until count) weight[row + t] /= sum
        }
    }
    return AxisTaps(span, first, weight)
}

/**
 * Taps the widest case needs. The window is at most the whole source grid, which
 * is [BASE_GRID] wide, because `centre` always stays inside the grid.
 */
private const val MAX_TAPS = BASE_GRID

/** Filter support of a PIL `BILINEAR` kernel, before the minification widening. */
private const val BILINEAR_SUPPORT = 1.0

private class AxisTaps(
    val span: IntArray,
    private val first: IntArray,
    private val weight: FloatArray
) {
    fun sourceIndex(axis: Int, tap: Int): Int = first[axis] + tap

    fun weightAt(axis: Int, tap: Int): Float = weight[axis * MAX_TAPS + tap]
}

    // ------------------------------------------------------------------
    // 5. Attention masks
    // ------------------------------------------------------------------

    /**
     * Fills the block-causal prefill mask, [TOTAL] x [TOTAL] row-major.
     *
     * Visual tokens attend to every visual token (bidirectional — the SigLIP2 half
     * of the block-causal scheme) and to no text. The single text row present at
     * prefill (BOS, at absolute position [MAX_PATCHES]) sees the whole visual block
     * and itself. Later rows are padding queries that are never read back, and
     * leaving them fully masked matches upstream.
     */
    fun prefillMask(out: FloatArray) {
        require(out.size >= PREFILL_MASK_ELEMS) { "Mask too small: ${out.size}" }
        java.util.Arrays.fill(out, 0, PREFILL_MASK_ELEMS, MASK_BLOCKED)
        // [:MAX_PATCHES, :MAX_PATCHES] -> 0
        for (row in 0 until MAX_PATCHES) {
            java.util.Arrays.fill(out, row * TOTAL, row * TOTAL + MAX_PATCHES, 0f)
        }
        // [MAX_PATCHES, :MAX_PATCHES] -> 0, then [MAX_PATCHES, MAX_PATCHES] -> 0
        val bosRow = MAX_PATCHES * TOTAL
        java.util.Arrays.fill(out, bosRow, bosRow + MAX_PATCHES + 1, 0f)
    }

    /**
     * Fills the decode mask for a token fed at absolute [position]: 1 x 1 x 1 x
     * [TOTAL], open through [position] and blocked after it.
     */
    fun decodeMask(position: Int, out: FloatArray) {
        require(position in 0 until TOTAL) { "Position out of range: $position" }
        require(out.size >= TOTAL) { "Mask too small: ${out.size}" }
        java.util.Arrays.fill(out, 0, TOTAL, MASK_BLOCKED)
        java.util.Arrays.fill(out, 0, position + 1, 0f)
    }
}