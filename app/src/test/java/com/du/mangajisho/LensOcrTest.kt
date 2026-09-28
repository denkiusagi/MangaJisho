package com.du.mangajisho

import com.du.mangajisho.ocr.LensProto
import com.du.mangajisho.ocr.OcrTextPostprocessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Regression tests for the hand-rolled Lens protobuf codec.
 *
 * Golden vectors (`src/test/resources/ocr/`) are a real captured pair: a
 * request built by the reference Python encoder for manga-ocr's `00.jpg`
 * (99x178) plus the live `v1/crupload` HTTP 200 response to it
 * (paragraphs: すなお / 素直に / ―あやまるしか).
 */
class LensOcrTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/ocr/$name")!!.use { it.readBytes() }

    // ------------------------------------------------------------------
    // varint
    // ------------------------------------------------------------------

    private fun varintBytes(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        LensProto.encodeVarint(value, out)
        return out.toByteArray()
    }

    @Test
    fun varintVectors() {
        assertArrayEquals(byteArrayOf(0x00), varintBytes(0))
        assertArrayEquals(byteArrayOf(0x01), varintBytes(1))
        assertArrayEquals(byteArrayOf(0x7F), varintBytes(127))
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x01), varintBytes(128))
        assertArrayEquals(byteArrayOf(0xAC.toByte(), 0x02), varintBytes(300))
        // Long.MAX_VALUE = 63 bits set -> 9 groups of 7 bits.
        assertArrayEquals(
            ByteArray(8) { 0xFF.toByte() } + byteArrayOf(0x7F),
            varintBytes(Long.MAX_VALUE)
        )
    }

    // ------------------------------------------------------------------
    // request building
    // ------------------------------------------------------------------

    /** Field-number walk: find first nested message along a path of field numbers. */
    private fun walk(root: List<LensProto.ProtoField>, vararg path: Int): LensProto.ProtoField? {
        var current: List<LensProto.ProtoField>? = root
        var field: LensProto.ProtoField? = null
        for (number in path) {
            field = current?.firstOrNull { it.number == number } ?: return null
            val bytes = (field.value as? LensProto.ProtoValue.Bytes)?.bytes ?: return null
            current = LensProto.parseFields(bytes)
        }
        return field
    }

    private fun varintAt(root: List<LensProto.ProtoField>, vararg path: Int, field: Int): Long {
        val parent = walk(root, *path) ?: error("missing path ${path.toList()}")
        val bytes = (parent.value as LensProto.ProtoValue.Bytes).bytes
        return ((LensProto.parseFields(bytes).firstOrNull { it.number == field }?.value
            as? LensProto.ProtoValue.Varint)?.value) ?: error("missing varint $field")
    }

    private fun stringAt(root: List<LensProto.ProtoField>, vararg path: Int, field: Int): String {
        val parent = walk(root, *path) ?: error("missing path ${path.toList()}")
        val bytes = (parent.value as LensProto.ProtoValue.Bytes).bytes
        val raw = ((LensProto.parseFields(bytes).firstOrNull { it.number == field }?.value
            as? LensProto.ProtoValue.Bytes)?.bytes) ?: error("missing string $field")
        return raw.toString(Charsets.UTF_8)
    }

    @Test
    fun requestShape() {
        val image = byteArrayOf(1, 2, 3, 4)
        val uuid = 123456789L
        val root = LensProto.parseFields(LensProto.buildRequest(image, 99, 178, uuid))

        // request ids
        assertEquals(uuid, varintAt(root, 1, 1, 3, field = 1))
        assertEquals(1L, varintAt(root, 1, 1, 3, field = 2))
        assertEquals(1L, varintAt(root, 1, 1, 3, field = 3))
        // client context: platform WEB(3), surface CHROMIUM(4)
        assertEquals(3L, varintAt(root, 1, 1, 4, field = 1))
        assertEquals(4L, varintAt(root, 1, 1, 4, field = 2))
        // locale + filter + rendering environment
        assertEquals("ja", stringAt(root, 1, 1, 4, 4, field = 1))
        assertEquals("JP", stringAt(root, 1, 1, 4, 4, field = 2))
        assertEquals(7L, varintAt(root, 1, 1, 4, 17, 1, field = 1))
        assertEquals(14L, varintAt(root, 1, 1, 4, 20, field = 2))
        // image payload + metadata
        val payload = walk(root, 1, 3, 1)!!
        assertArrayEquals(
            image,
            ((LensProto.parseFields((payload.value as LensProto.ProtoValue.Bytes).bytes)
                .firstOrNull { it.number == 1 }?.value as LensProto.ProtoValue.Bytes).bytes)
        )
        assertEquals(99L, varintAt(root, 1, 3, 3, field = 1))
        assertEquals(178L, varintAt(root, 1, 3, 3, field = 2))
    }

    @Test
    fun requestMatchesGoldenBytes() {
        // Rebuild the captured request from its own embedded image bytes +
        // uuid: the Kotlin encoder must be byte-identical to the reference.
        val golden = resource("lens_req_golden.bin")
        val root = LensProto.parseFields(golden)
        val objects = LensProto.parseFields(
            (root.first { it.number == 1 }.value as LensProto.ProtoValue.Bytes).bytes
        )
        val context = LensProto.parseFields(
            (objects.first { it.number == 1 }.value as LensProto.ProtoValue.Bytes).bytes
        )
        val requestId = LensProto.parseFields(
            (context.first { it.number == 3 }.value as LensProto.ProtoValue.Bytes).bytes
        )
        val uuid = (requestId.first { it.number == 1 }.value as LensProto.ProtoValue.Varint).value
        val imageData = objects.first { it.number == 3 }
        val imageFields = LensProto.parseFields(
            (imageData.value as LensProto.ProtoValue.Bytes).bytes
        )
        val imageBytes = ((imageFields.first { it.number == 1 }.let {
            LensProto.parseFields((it.value as LensProto.ProtoValue.Bytes).bytes)
        }.first { it.number == 1 }.value as LensProto.ProtoValue.Bytes).bytes)
        val meta = LensProto.parseFields(
            (imageFields.first { it.number == 3 }.value as LensProto.ProtoValue.Bytes).bytes
        )
        val width = (meta.first { it.number == 1 }.value as LensProto.ProtoValue.Varint).value.toInt()
        val height = (meta.first { it.number == 2 }.value as LensProto.ProtoValue.Varint).value.toInt()

        assertArrayEquals(golden, LensProto.buildRequest(imageBytes, width, height, uuid))
    }

    // ------------------------------------------------------------------
    // response parsing (golden live response)
    // ------------------------------------------------------------------

    @Test
    fun parseGoldenResponse() {
        val paragraphs = LensProto.parseResponse(resource("lens_resp_golden.bin"))
        assertEquals(3, paragraphs.size)

        val p1 = paragraphs[0].lines
        assertEquals(1, p1.size)
        assertEquals(listOf("すなお" to ""), p1[0].words.map { it.text to it.separator })

        val p2 = paragraphs[1].lines
        assertEquals(1, p2.size)
        assertEquals(
            listOf("素直" to "", "に" to " "),
            p2[0].words.map { it.text to it.separator }
        )

        val p3 = paragraphs[2].lines
        assertEquals(1, p3.size)
        assertEquals(
            listOf("―" to "", "あやまる" to "", "しか" to ""),
            p3[0].words.map { it.text to it.separator }
        )

        assertEquals("すなお\n素直に \n―あやまるしか", LensProto.fullText(paragraphs))
    }

    // ------------------------------------------------------------------
    // multi-line paragraphs (soft wraps must not become newlines)
    // ------------------------------------------------------------------

    /**
     * Live `v1/crupload` responses for the two `screenshots/example_crop_*.jpg`
     * regressions. Both images render one sentence over two visual lines, but
     * Lens groups those lines into a single *paragraph*; the lines must be
     * concatenated, not newline-separated, or the OCR output is cut at the
     * first wrap ("氷の姫は小さな陽だま").
     */
    @Test
    fun joinedSoftWrappedLines() {
        val postprocessor = OcrTextPostprocessor()

        // Tight crop: 1 paragraph, 2 soft-wrapped lines -> one sentence.
        val crop1 = LensProto.parseResponse(resource("lens_crop1_resp.bin"))
        assertEquals(1, crop1.size)
        assertEquals(2, crop1[0].lines.size)
        assertEquals("氷の姫は小さな陽だまりでとかされたい", LensProto.fullText(crop1))
        assertEquals(
            "氷の姫は小さな陽だまりでとかされたい",
            postprocessor.postprocess(LensProto.fullText(crop1))
        )

        // Padded crop: same paragraph plus a separate English paragraph, which
        // stays a newline (distinct text block) but must not be dropped.
        val crop2 = LensProto.parseResponse(resource("lens_crop2_resp.bin"))
        assertEquals(2, crop2.size)
        assertEquals(2, crop2[0].lines.size)
        assertEquals(1, crop2[1].lines.size)
        assertEquals("氷の姫は小さな陽だまりでとかされたい \nUnknown author", LensProto.fullText(crop2))
        assertEquals(
            "氷の姫は小さな陽だまりでとかされたい\nUnknown author",
            postprocessor.postprocess(LensProto.fullText(crop2))
        )
    }

    @Test
    fun emptyAndErrorResponses() {
        assertTrue(LensProto.parseResponse(ByteArray(0)).isEmpty())
        // objects_response present but no text subtree
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x12, 0x00)) // field 2 (objects_response), length 0
        assertTrue(LensProto.parseResponse(out.toByteArray()).isEmpty())
        assertNull(LensProto.serverErrorType(out.toByteArray()))

        // error envelope with non-zero error_type
        val err = ByteArrayOutputStream()
        val inner = ByteArrayOutputStream()
        inner.write(byteArrayOf(0x08, 0x02)) // field 1 (error_type) = 2
        val innerBytes = inner.toByteArray()
        err.write(byteArrayOf(0x0A, innerBytes.size.toByte())) // field 1 (error)
        err.write(innerBytes)
        assertEquals(2L, LensProto.serverErrorType(err.toByteArray()))
    }
}
