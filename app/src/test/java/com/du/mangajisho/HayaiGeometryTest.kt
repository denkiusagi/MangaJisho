package com.du.mangajisho

import com.du.mangajisho.ocr.hayai.HayaiGeometry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Pins [HayaiGeometry] against vectors produced by the reference implementation
 * (`hayai_ocr` 2.1.0, `hayai_ocr/litert.py`) and its exporter's
 * `inference_kv.py`, running the real NumPy/PIL code and the real exported graphs.
 *
 * Every value below is a captured output of that code, not a hand-derived
 * expectation. That matters because the whole port is a set of index arithmetic
 * and magic offsets: a plausible-looking implementation that transposes one block
 * or fills the padding with zeros instead of repeating row 0 still compiles, still
 * loads the model, and still emits fluent, wrong Japanese. Only exact agreement
 * with the reference catches that.
 */
class HayaiGeometryTest {

    /** Float compare: the port uses double trig where NumPy uses float32. */
    private fun assertClose(expected: Double, actual: Float, tolerance: Double = 2e-4, what: String = "") {
        assertTrue(
            "$what expected $expected but was $actual",
            abs(expected - actual.toDouble()) <= tolerance
        )
    }

    private fun assertClose(expected: Float, actual: Float, what: String = "") {
        assertTrue("$what expected $expected but was $actual", expected == actual)
    }

    private fun assertClose(expected: List<Double>, actual: FloatArray, offset: Int = 0, what: String = "") {
        expected.forEachIndexed { i, e -> assertClose(e, actual[offset + i], what = "$what[$i]") }
    }

    /**
     * Sums in double precision. `FloatArray.sum()` accumulates in float, and over
     * ~200k values that alone drifts from the reference's pairwise summation by
     * enough to fail a tight check while saying nothing about correctness.
     */
    private fun doubleSum(values: FloatArray, from: Int = 0, until: Int = values.size): Double {
        var total = 0.0
        for (i in from until until) total += values[i].toDouble()
        return total
    }

    // ------------------------------------------------------------------
    // Target size
    // ------------------------------------------------------------------

    @Test
    fun `target size matches the reference binary search`() {
        // (height, width) -> [targetHeight, targetWidth], captured from
        // `_get_scaled_size`. These are the non-obvious ones: the search converges
        // on a discontinuity, so e.g. a 640x48 crop lands on 64x864 rather than the
        // proportionally "obvious" 48x640.
        val expected = mapOf(
            (48 to 640) to intArrayOf(64, 864),
            (48 to 200) to intArrayOf(128, 512),
            (30 to 400) to intArrayOf(64, 864),
            (2000 to 50) to intArrayOf(1360, 48),
            (1263 to 623) to intArrayOf(368, 176),
            (48 to 32) to intArrayOf(304, 208),
            (64 to 64) to intArrayOf(256, 256),
            (100 to 100) to intArrayOf(256, 256),
            (224 to 224) to intArrayOf(256, 256),
            (10 to 10) to intArrayOf(256, 256),
            (999 to 999) to intArrayOf(256, 256)
        )
        for ((input, want) in expected) {
            assertArrayEquals(
                "targetSize(${input.first}x${input.second})",
                want,
                HayaiGeometry.targetSize(input.first, input.second)
            )
        }
    }

    @Test
    fun `target size always fits the patch budget and preserves aspect`() {
        val shapes = listOf(1 to 1, 37 to 53, 100 to 900, 900 to 100, 48 to 640, 45 to 700)
        for ((h, w) in shapes) {
            val target = HayaiGeometry.targetSize(h, w)
            val th = target[0]
            val tw = target[1]
            assertTrue("$h x $w -> $th x $tw is not patch aligned", th % 16 == 0 && tw % 16 == 0)
            assertTrue("$h x $w -> $th x $tw undershoots", th >= 16 && tw >= 16)
            val patches = (th / 16) * (tw / 16)
            assertTrue("$h x $w -> $th x $tw overflows the budget ($patches)", patches <= 256)
            // Same scale on both sides, so the aspect ratio survives to within the
            // rounding to a patch grid.
            val expected = h.toDouble() / w
            val actual = th.toDouble() / tw
            assertTrue(
                "$h x $w distorted: $expected -> $actual",
                abs(expected - actual) / expected < 0.05
            )
        }
    }

    /**
     * Beyond roughly 256:1 the patch budget binds before the aspect ratio can: a
     * 333:1 crop needs 333 patches along one side, which does not fit. The
     * reference clamps the same way, so this pins the *documented* behaviour rather
     * than pretending it does not exist.
     */
    @Test
    fun `extreme aspect ratios are clamped by the patch budget`() {
        val target = HayaiGeometry.targetSize(1000, 3)
        val th = target[0]
        val tw = target[1]
        // A 333:1 crop cannot keep its ratio inside 256 patches, so the long side
        // saturates at 16 * 256 and the short side falls back to a single patch.
        assertEquals(4096, th)
        assertEquals(16, tw)
        assertEquals(256, (th / 16) * (tw / 16))
    }

    // ------------------------------------------------------------------
    // Patchification
    // ------------------------------------------------------------------

    /**
     * Feeds a resize-free buffer, so this isolates the patch layout from any
     * resampling difference between PIL and `Bitmap.createScaledBitmap`. Values are
     * the reference's own NumPy output for the same synthetic pixels.
     */
    @Test
    fun `patchify matches the reference layout and normalisation`() {
        val rows = 11
        val cols = 22
        val height = rows * HayaiGeometry.PATCH_SIZE
        val width = cols * HayaiGeometry.PATCH_SIZE
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            fun channel(c: Int) = (x * 7 + y * 11 + c * 37) and 0xFF
            (0xFF shl 24) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
        }

        val out = FloatArray(HayaiGeometry.PATCH_ELEMS)
        HayaiGeometry.patchify(pixels, width, height, out)

        val patches = rows * cols
        val used = out.copyOf(patches * HayaiGeometry.PATCH_DIM)

        assertClose(104.4185791015625, doubleSum(used).toFloat(), 1e-3, "sum")
        var absSum = 0.0
        for (v in used) absSum += abs(v).toDouble()
        assertClose(93272.515625, absSum.toFloat(), 1e-2, "abs")

        // Patch 0 is grid cell (0,0): its first pixel values in row/col/channel order.
        assertClose(
            listOf(
                -1.0, -0.7098039388656616, -0.41960781812667847,
                -0.9450980424880981, -0.6549019813537598, -0.3647058606147766,
                -0.8901960849761963, -0.5999999642372131, -0.30980390310287476
            ),
            used,
            0,
            "patch0"
        )
        // Patch 1 is the *next column* (p % cols), not the next row: a row-major
        // transposed layout would land on a different pixel entirely.
        assertClose(
            listOf(
                -0.12156856060028076, 0.16862750053405762, 0.458823561668396,
                -0.0666666030883789, 0.22352945804595947, 0.5137256383895874,
                -0.01176464557647705, 0.27843141555786133, 0.5686275959014893
            ),
            used,
            HayaiGeometry.PATCH_DIM,
            "patch1"
        )
        // The last patch is grid cell (rows-1, cols-1); its last three values are the
        // bottom-right pixel's RGB, which pins both the final index and the order.
        assertClose(
            listOf(-0.7647058963775635, -0.4745097756385803, -0.18431365489959717),
            used,
            patches * HayaiGeometry.PATCH_DIM - 3,
            "lastCorner"
        )

        // Padding past the real patches stays zero, exactly like np.zeros(...).
        for (i in patches * HayaiGeometry.PATCH_DIM until out.size) {
            assertTrue("padding[$i] was ${out[i]}", out[i] == 0f)
        }
    }

    @Test
    fun `patchify maps every channel of white to the normalised maximum`() {
        val size = HayaiGeometry.PATCH_SIZE
        val white = IntArray(size * size) { 0xFFFFFFFF.toInt() }
        val out = FloatArray(HayaiGeometry.PATCH_ELEMS)
        HayaiGeometry.patchify(white, size, size, out)
        for (i in 0 until HayaiGeometry.PATCH_DIM) {
            assertClose(1.0, out[i], what = "white[$i]")
        }
        // Pure black is the -1 floor of (v/255 - 0.5) / 0.5.
        val black = IntArray(size * size) { 0xFF000000.toInt() }
        HayaiGeometry.patchify(black, size, size, out)
        for (i in 0 until HayaiGeometry.PATCH_DIM) {
            assertClose(-1.0, out[i], what = "black[$i]")
        }
    }

    // ------------------------------------------------------------------
    // RoPE
    // ------------------------------------------------------------------

    @Test
    fun `rope matches the reference tables`() {
        val rows = 11
        val cols = 22
        val cos = FloatArray(HayaiGeometry.ROPE_ELEMS)
        val sin = FloatArray(HayaiGeometry.ROPE_ELEMS)
        HayaiGeometry.rope(rows, cols, cos, sin)

        assertClose(7242.66162109375, doubleSum(cos).toFloat(), 1e-2, "cos checksum")
        assertClose(1533.1240234375, doubleSum(sin).toFloat(), 1e-2, "sin checksum")

        // Position 0 is all-zero angles, in both blocks.
        assertClose(List(6) { 1.0 }, cos, 0, "cos[0]")
        assertClose(List(6) { 0.0 }, sin, 0, "sin[0]")
        // Patch 1 is grid cell (row 0, col 1). Its gy half uses the *row* (0 -> all ones)
        // and its gx half the *column* (1 -> cos/sin of one wavelength). Swapping
        // the two halves is the easy mistake, and only shows up here.
        assertClose(List(6) { 1.0 }, cos, HayaiGeometry.D_AXIS, "cos[row1 gy]")
        assertClose(List(6) { 0.0 }, sin, HayaiGeometry.D_AXIS, "sin[row1 gy]")
        assertClose(
            listOf(
                0.5403022766113281, 0.8460091352462769, 0.9504152536392212,
                0.9842302203178406, 0.9950041770935059, 0.9984192848205566
            ),
            cos,
            HayaiGeometry.D_AXIS + HayaiGeometry.D_AXIS / 2,
            "cos[row1 gx]"
        )
        assertClose(
            listOf(
                0.8414710164070129, 0.5331684350967407, 0.3109835982322693,
                0.17689219117164612, 0.0998334214091301, 0.05620449408888817
            ),
            sin,
            HayaiGeometry.D_AXIS + HayaiGeometry.D_AXIS / 2,
            "sin[row1 gx]"
        )
        // The last visual row (row 10, col 21) takes its gy half from the row.
        assertClose(
            listOf(
                -0.83907151222229, 0.7901318669319153, -0.9997860789299011,
                -0.20599763095378876, 0.5403022766113281, 0.8460091352462769
            ),
            cos,
            (rows * cols - 1) * HayaiGeometry.D_AXIS,
            "cos[last gy]"
        )
        // Text row 0 (absolute position MAX_PATCHES) is all zeros; text row 1 is
        // angle 1. The text block must live at MAX_PATCHES, not after the real rows.
        assertClose(List(6) { 1.0 }, cos, HayaiGeometry.MAX_PATCHES * HayaiGeometry.D_AXIS, "cos[text0]")
        assertClose(
            listOf(
                0.5403022766113281, 0.8460091352462769, 0.9504152536392212,
                0.9842302203178406, 0.9950041770935059, 0.9984192848205566
            ),
            cos,
            (HayaiGeometry.MAX_PATCHES + 1) * HayaiGeometry.D_AXIS,
            "cos[text1]"
        )
    }

    @Test
    fun `rope leaves the gap between the visual and text blocks neutral`() {
        val cos = FloatArray(HayaiGeometry.ROPE_ELEMS)
        val sin = FloatArray(HayaiGeometry.ROPE_ELEMS)
        val rows = 11
        HayaiGeometry.rope(rows, 22, cos, sin)
        // Rows 242..255 are padding positions: cos=1, sin=0, which is what a
        // zero angle gives and what upstream writes.
        for (row in rows * 22 until HayaiGeometry.MAX_PATCHES) {
            for (k in 0 until HayaiGeometry.D_AXIS) {
                assertClose(1.0, cos[row * HayaiGeometry.D_AXIS + k], what = "cos[$row][$k]")
                assertClose(0.0, sin[row * HayaiGeometry.D_AXIS + k], what = "sin[$row][$k]")
            }
        }
    }

    // ------------------------------------------------------------------
    // Position embeddings
    // ------------------------------------------------------------------

    @Test
    fun `position embeddings match the reference resample`() {
        val rows = 11
        val cols = 22
        val base = referenceBaseGrid()
        val out = FloatArray(HayaiGeometry.POS_ELEMS)
        HayaiGeometry.positionEmbeds(base, rows, cols, out)

        assertClose(2289.355224609375, doubleSum(out).toFloat(), 1e-2, "pos sum")
        var posAbs = 0.0
        for (v in out) posAbs += abs(v).toDouble()
        assertClose(63242.71484375, posAbs.toFloat(), 1e-2, "pos abs")

        // First two patches, first six channels.
        assertClose(
            listOf(
                0.5775429606437683, -0.6850737929344177, 0.3854333162307739,
                -0.0642566978931427, -0.2689038813114166, 0.2119806557893753
            ),
            out,
            0,
            "pos[0]"
        )
        assertClose(
            listOf(
                0.6787170171737671, -0.5601766109466553, 0.3646813929080963,
                -0.10173141956329346, -0.13769057393074036, -0.05029869079589844
            ),
            out,
            HayaiGeometry.PATCH_DIM,
            "pos[1]"
        )
        // The last *real* patch, which is the one just before the padding.
        assertClose(
            listOf(0.9014493823051453, -0.4794684648513794, 0.16477596759796143),
            out,
            (rows * cols - 1) * HayaiGeometry.PATCH_DIM,
            "pos[last]"
        )
    }

    @Test
    fun `padding positions repeat the first row rather than being zero`() {
        val rows = 11
        val cols = 22
        val patches = rows * cols
        val out = FloatArray(HayaiGeometry.POS_ELEMS)
        HayaiGeometry.positionEmbeds(referenceBaseGrid(), rows, cols, out)

        // Upstream does `pos[0, n:] = out[0:1]`. Zeros here would be the natural
        // mistake and would silently change every encoder output.
        var nonZeroInPadding = 0
        for (i in patches * HayaiGeometry.PATCH_DIM until HayaiGeometry.POS_ELEMS) {
            if (out[i] != 0f) nonZeroInPadding++
            assertClose(out[i % HayaiGeometry.PATCH_DIM], out[i], what = "tail[$i]")
        }
        assertTrue(
            "padding was all zeros, so the repeat rule is not being exercised",
            nonZeroInPadding > 0
        )
    }

    @Test
    fun `a 16x16 grid passes the base grid through unchanged`() {
        // The reference short-circuits this case; the shipped grid is 16x16, so this
        // is the only shape where the two paths must agree exactly.
        val base = referenceBaseGrid()
        val out = FloatArray(HayaiGeometry.POS_ELEMS)
        HayaiGeometry.positionEmbeds(base, 16, 16, out)
        assertTrue("16x16 must pass the base grid through unchanged", base.contentEquals(out))
    }

    @Test
    fun `position embedding resampling reproduces the reference on other shapes`() {
        val base = referenceBaseGrid()
        val out = FloatArray(HayaiGeometry.POS_ELEMS)
        // Captured for 3x5 and 1x1: exercises both magnification and the
        // single-patch case, where the whole tensor is one resampled row repeated.
        HayaiGeometry.positionEmbeds(base, 3, 5, out)
        assertClose(2023.295654296875, doubleSum(out).toFloat(), 1e-2, "3x5 sum")
        assertClose(
            listOf(0.4027291, -0.6905132, 0.28121433), out, 0, "3x5 patch0"
        )

        HayaiGeometry.positionEmbeds(base, 1, 1, out)
        assertClose(611.79052734375, doubleSum(out).toFloat(), 1e-2, "1x1 sum")
        assertClose(
            listOf(0.78373176, -0.7558259, 0.27467138), out, 0, "1x1 patch0"
        )
    }

    // ------------------------------------------------------------------
    // Attention masks
    // ------------------------------------------------------------------

    @Test
    fun `prefill mask is block causal`() {
        val mask = FloatArray(HayaiGeometry.PREFILL_MASK_ELEMS)
        HayaiGeometry.prefillMask(mask)
        val total = HayaiGeometry.TOTAL
        val visual = HayaiGeometry.MAX_PATCHES

        // Visual rows: bidirectional over the visual block, blind to all text.
        for (row in intArrayOf(0, 1, 127, 255)) {
            for (col in 0 until visual) {
                assertEquals("[$row][$col]", 0f, mask[row * total + col], 0f)
            }
            for (col in visual until total) {
                assertEquals("[$row][$col]", -1e9f, mask[row * total + col], 0f)
            }
        }
        // BOS row (absolute position MAX_PATCHES): sees the visual block and itself.
        val bos = visual * total
        for (col in 0..visual) {
            assertEquals("[bos][$col]", 0f, mask[bos + col], 0f)
        }
        for (col in visual + 1 until total) {
            assertEquals("[bos][$col]", -1e9f, mask[bos + col], 0f)
        }
        // Rows after BOS are padding queries and are never read.
        assertEquals("row 257, col 0", -1e9f, mask[(visual + 1) * total], 0f)
        assertEquals("last cell", -1e9f, mask[mask.size - 1], 0f)
    }

    @Test
    fun `decode mask opens through the current position only`() {
        val mask = FloatArray(HayaiGeometry.TOTAL)
        HayaiGeometry.decodeMask(HayaiGeometry.MAX_PATCHES, mask)
        assertEquals("bos position opens itself", 0f, mask[HayaiGeometry.MAX_PATCHES], 0f)
        assertEquals("next position blocked", -1e9f, mask[HayaiGeometry.MAX_PATCHES + 1], 0f)
        assertEquals("before bos", 0f, mask[0], 0f)

        HayaiGeometry.decodeMask(HayaiGeometry.MAX_PATCHES + 7, mask)
        for (i in 0..7) assertEquals("open[$i]", 0f, mask[HayaiGeometry.MAX_PATCHES + i], 0f)
        assertEquals("blocked", -1e9f, mask[HayaiGeometry.MAX_PATCHES + 8], 0f)
    }

    @Test
    fun `the text block bounds the decode loop`() {
        // The loop feeds one token per position starting at MAX_PATCHES + 1, so the
        // last usable position is TOTAL - 1. If MAX_NEW_TOKENS ever exceeded
        // MAX_TEXT the loop would index off the end of the RoPE table.
        assertTrue(
            "MAX_NEW_TOKENS ${HayaiGeometry.MAX_NEW_TOKENS} exceeds the text block",
            HayaiGeometry.MAX_NEW_TOKENS <= HayaiGeometry.MAX_TEXT
        )
        assertTrue(HayaiGeometry.MAX_PATCHES + HayaiGeometry.MAX_TEXT == HayaiGeometry.TOTAL)
    }

    // ------------------------------------------------------------------
    // The shipped base grid
    // ------------------------------------------------------------------

    /**
     * Loads the real `position_base.npy` from the bundled model directory when the
     * working tree has it, so these checks run against the artifact that actually
     * ships. Skipped when absent (a release checkout has no bundled weights).
     */
    private fun referenceBaseGrid(): FloatArray {
        val file = java.io.File("src/models/assets/ocr_hayai/position_base.npy")
        assumeTrue(
            "bundled position_base.npy not present at ${file.absolutePath}",
            file.isFile
        )
        val raw = file.readBytes()
        val headerLength = (raw[8].toInt() and 0xFF) or ((raw[9].toInt() and 0xFF) shl 8)
        val offset = 10 + headerLength
        val floats = FloatArray(HayaiGeometry.POS_ELEMS)
        java.nio.ByteBuffer.wrap(raw, offset, floats.size * 4)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer()
            .get(floats)
        return floats
    }

    @Test
    fun `the shipped base grid has the shape the position embedding expects`() {
        val base = referenceBaseGrid()
        assertEquals(HayaiGeometry.POS_ELEMS, base.size)
        // Captured from NumPy on the shipped file.
        assertClose(963.5404052734375, doubleSum(base).toFloat(), 1e-2, "base sum")
        var baseHead = 0.0
        for (i in 0 until 5) baseHead += base[i].toDouble()
        assertClose(-0.4204898178577423, baseHead.toFloat(), 1e-5, "base[0..5]")
        assertTrue("base min", base.min() > -20f)
        assertTrue("base max", base.max() < 25f)
    }
}