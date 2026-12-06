package app.mangajisho.ocr

import java.io.ByteArrayOutputStream
import java.io.EOFException

/**
 * Minimal protobuf codec for the Google Lens `v1/crupload` OCR call.
 *
 * No protobuf dependency: the request is a small fixed-shape message and the
 * response is only scanned for the text-layout subtree, so a tiny
 * hand-rolled varint/length-delimited codec is enough (and keeps the APK
 * lean). Field numbers come from Chromium's `third_party/lens_server_proto`
 * (see `references/lens-protos/README.md`); the request shape mirrors what
 * Chromium's Lens overlay sends and what owocr replicates.
 *
 * Verified live 2026-09-28: a request built by [buildRequest] gets HTTP 200
 * with plain-text OCR results from a non-Chrome HTTP client.
 */
object LensProto {
    const val ENDPOINT = "https://lensfrontend-pa.googleapis.com/v1/crupload"

    /**
     * Public Chromium Lens-frontend key, shipped in Chromium and reused by
     * owocr/chrome-lens-py. Identifies the client to the backend; it is not
     * a secret.
     */
    const val API_KEY = "AIzaSyDr2UxVnv_U85AbhhY8XSHSIavUW0DC-sY"

    // -- ServerRequest -------------------------------------------------------
    private const val F_REQ_OBJECTS = 1

    // -- LensOverlayObjectsRequest -------------------------------------------
    private const val F_OBJECTS_CONTEXT = 1
    private const val F_OBJECTS_IMAGE = 3

    // -- LensOverlayRequestContext -------------------------------------------
    private const val F_CTX_REQUEST_ID = 3
    private const val F_CTX_CLIENT = 4

    // -- LensOverlayRequestId -----------------------------------------------
    private const val F_RID_UUID = 1
    private const val F_RID_SEQUENCE = 2
    private const val F_RID_IMAGE_SEQUENCE = 3

    // -- LensOverlayClientContext -------------------------------------------
    private const val F_CLIENT_PLATFORM = 1
    private const val F_CLIENT_SURFACE = 2
    private const val F_CLIENT_LOCALE = 4
    private const val F_CLIENT_FILTERS = 17
    private const val F_CLIENT_RENDERING = 20

    private const val PLATFORM_WEB = 3
    private const val SURFACE_CHROMIUM = 4

    // -- LocaleContext -------------------------------------------------------
    private const val F_LOCALE_LANGUAGE = 1
    private const val F_LOCALE_REGION = 2

    // -- AppliedFilters / AppliedFilter --------------------------------------
    private const val F_FILTERS_FILTER = 1
    private const val F_FILTER_TYPE = 1
    private const val FILTER_AUTO = 7

    // -- RenderingContext ----------------------------------------------------
    private const val F_RENDERING_ENV = 2
    private const val RENDERING_ENV_LENS_OVERLAY = 14

    // -- ImageData / ImagePayload / ImageMetadata -----------------------------
    private const val F_IMAGE_PAYLOAD = 1
    private const val F_IMAGE_METADATA = 3
    private const val F_PAYLOAD_BYTES = 1
    private const val F_META_WIDTH = 1
    private const val F_META_HEIGHT = 2

    // -- LensOverlayServerResponse --------------------------------------------
    private const val F_RESP_ERROR = 1
    private const val F_RESP_OBJECTS = 2
    private const val F_ERROR_TYPE = 1

    // -- LensOverlayObjectsResponse / Text / TextLayout -----------------------
    private const val F_OBJECTS_TEXT = 3
    private const val F_TEXT_LAYOUT = 1
    private const val F_LAYOUT_PARAGRAPHS = 1
    private const val F_PARAGRAPH_LINES = 2
    private const val F_PARAGRAPH_WRITING_DIRECTION = 4
    private const val F_LINE_WORDS = 1
    private const val F_LINE_GEOMETRY = 2
    private const val F_WORD_TEXT = 2
    private const val F_WORD_SEPARATOR = 3

    // -- Geometry / CenterRotatedBox (lens_overlay_geometry.proto) ------------
    private const val F_GEOMETRY_BOUNDING_BOX = 1
    private const val F_BOX_CENTER_X = 1
    private const val F_BOX_CENTER_Y = 2
    private const val F_BOX_WIDTH = 3
    private const val F_BOX_HEIGHT = 4
    private const val F_BOX_COORDINATE_TYPE = 6

    /**
     * `CoordinateType.COORDINATE_TYPE_IMAGE` — the box is in pixel units of the
     * uploaded image. The other defined value (1, `NORMALIZED`) means 0..1
     * fractions, which is what every live capture has returned so far; both are
     * handled, with the flag recorded in [LensBox.normalized] so the caller can
     * scale by whichever dimensions apply.
     */
    private const val COORDINATE_TYPE_IMAGE = 2

    /** `WritingDirection.WRITING_DIRECTION_TOP_TO_BOTTOM` (vertical text). */
    const val WRITING_DIRECTION_TOP_TO_BOTTOM = 2

    // -- wire types ------------------------------------------------------------
    private const val WIRE_VARINT = 0
    private const val WIRE_FIXED64 = 1
    private const val WIRE_LENGTH_DELIMITED = 2
    private const val WIRE_FIXED32 = 5

    // ------------------------------------------------------------------
    // Encoding
    // ------------------------------------------------------------------

    /** Unsigned LEB128. Only non-negative values are used by this codec. */
    fun encodeVarint(value: Long, out: ByteArrayOutputStream) {
        require(value >= 0) { "negative varint: $value" }
        var v = value
        while (true) {
            val bits = (v and 0x7F).toInt()
            v = v ushr 7
            if (v == 0L) {
                out.write(bits)
                return
            }
            out.write(bits or 0x80)
        }
    }

    private fun varintField(field: Int, value: Long, out: ByteArrayOutputStream) {
        encodeVarint(((field shl 3) or WIRE_VARINT).toLong(), out)
        encodeVarint(value, out)
    }

    private fun bytesField(field: Int, payload: ByteArray, out: ByteArrayOutputStream) {
        encodeVarint(((field shl 3) or WIRE_LENGTH_DELIMITED).toLong(), out)
        encodeVarint(payload.size.toLong(), out)
        out.write(payload)
    }

    private fun messageField(field: Int, build: (ByteArrayOutputStream) -> Unit, out: ByteArrayOutputStream) {
        val nested = ByteArrayOutputStream()
        build(nested)
        bytesField(field, nested.toByteArray(), out)
    }

    private fun stringField(field: Int, value: String, out: ByteArrayOutputStream) {
        bytesField(field, value.toByteArray(Charsets.UTF_8), out)
    }

    /**
     * Builds a `LensOverlayServerRequest` carrying one JPEG image for OCR.
     * Each lookup uses a fresh random [uuid] with sequence ids of 1, exactly
     * like a new Chromium Lens overlay session (single-shot: no follow-up
     * requests, so no cluster/routing state is kept).
     */
    fun buildRequest(
        imageBytes: ByteArray,
        width: Int,
        height: Int,
        uuid: Long
    ): ByteArray {
        val out = ByteArrayOutputStream()
        messageField(F_REQ_OBJECTS, { objects ->
            messageField(F_OBJECTS_CONTEXT, { ctx ->
                messageField(F_CTX_REQUEST_ID, { rid ->
                    varintField(F_RID_UUID, uuid, rid)
                    // A single-shot session always reports sequence 1/1.
                    varintField(F_RID_SEQUENCE, 1L, rid)
                    varintField(F_RID_IMAGE_SEQUENCE, 1L, rid)
                }, ctx)
                messageField(F_CTX_CLIENT, { client ->
                    varintField(F_CLIENT_PLATFORM, PLATFORM_WEB.toLong(), client)
                    varintField(F_CLIENT_SURFACE, SURFACE_CHROMIUM.toLong(), client)
                    messageField(F_CLIENT_LOCALE, { locale ->
                        stringField(F_LOCALE_LANGUAGE, "ja", locale)
                        stringField(F_LOCALE_REGION, "JP", locale)
                    }, client)
                    messageField(F_CLIENT_FILTERS, { filters ->
                        messageField(F_FILTERS_FILTER, { filter ->
                            varintField(F_FILTER_TYPE, FILTER_AUTO.toLong(), filter)
                        }, filters)
                    }, client)
                    messageField(F_CLIENT_RENDERING, { rendering ->
                        varintField(F_RENDERING_ENV, RENDERING_ENV_LENS_OVERLAY.toLong(), rendering)
                    }, client)
                }, ctx)
            }, objects)
            messageField(F_OBJECTS_IMAGE, { image ->
                messageField(F_IMAGE_PAYLOAD, { payload ->
                    bytesField(F_PAYLOAD_BYTES, imageBytes, payload)
                }, image)
                messageField(F_IMAGE_METADATA, { meta ->
                    varintField(F_META_WIDTH, width.toLong(), meta)
                    varintField(F_META_HEIGHT, height.toLong(), meta)
                }, image)
            }, objects)
        }, out)
        return out.toByteArray()
    }

    // ------------------------------------------------------------------
    // Decoding
    // ------------------------------------------------------------------

    /** One parsed field: varint / fixed32 / fixed64 / raw bytes. */
    data class ProtoField(val number: Int, val value: ProtoValue)

    sealed interface ProtoValue {
        data class Varint(val value: Long) : ProtoValue
        data class Fixed32(val bits: Int) : ProtoValue
        data class Fixed64(val long: Long) : ProtoValue
        data class Bytes(val bytes: ByteArray) : ProtoValue
    }

    private class Reader(val buf: ByteArray) {
        var pos = 0

        fun readVarint(): Long {
            var shift = 0
            var result = 0L
            while (true) {
                if (pos >= buf.size) throw EOFException("truncated varint")
                val b = buf[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift >= 64) throw IllegalArgumentException("varint overflow")
            }
        }

        fun readBytes(length: Int): ByteArray {
            if (length < 0 || pos + length > buf.size) throw EOFException("truncated bytes")
            val out = buf.copyOfRange(pos, pos + length)
            pos += length
            return out
        }

        fun readFixed32(): Int {
            val b = readBytes(4)
            return (b[0].toInt() and 0xFF) or
                ((b[1].toInt() and 0xFF) shl 8) or
                ((b[2].toInt() and 0xFF) shl 16) or
                ((b[3].toInt() and 0xFF) shl 24)
        }

        fun readFixed64(): Long {
            val b = readBytes(8)
            var v = 0L
            for (i in 0 until 8) v = v or ((b[i].toLong() and 0xFF) shl (8 * i))
            return v
        }
    }

    /** Parses top-level fields of one message (no schema; unknown fields are kept as bytes). */
    fun parseFields(bytes: ByteArray): List<ProtoField> {
        val reader = Reader(bytes)
        val fields = ArrayList<ProtoField>()
        while (reader.pos < bytes.size) {
            val key = reader.readVarint()
            val number = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                WIRE_VARINT -> fields += ProtoField(number, ProtoValue.Varint(reader.readVarint()))
                WIRE_FIXED64 -> fields += ProtoField(number, ProtoValue.Fixed64(reader.readFixed64()))
                WIRE_LENGTH_DELIMITED -> {
                    val length = reader.readVarint()
                    if (length > Int.MAX_VALUE) throw IllegalArgumentException("oversize field")
                    fields += ProtoField(number, ProtoValue.Bytes(reader.readBytes(length.toInt())))
                }
                WIRE_FIXED32 -> fields += ProtoField(number, ProtoValue.Fixed32(reader.readFixed32()))
                else -> throw IllegalArgumentException("unsupported wire type ${key and 7}")
            }
        }
        return fields
    }

    private fun ProtoField.messageFields(): List<ProtoField> {
        val bytes = (value as? ProtoValue.Bytes)?.bytes ?: return emptyList()
        return parseFields(bytes)
    }

    private fun ProtoField.stringValue(): String? =
        ((value as? ProtoValue.Bytes)?.bytes)?.toString(Charsets.UTF_8)

    /**
     * A `float` field. `fixed32` is the wire type the protos use for every
     * `float`; `fixed64` is accepted as a fallback because proto2 encoders are
     * free to widen it and misreading a double as a float would silently
     * produce garbage geometry.
     */
    private fun List<ProtoField>.floatValue(number: Int): Float? =
        firstOrNull { it.number == number }?.value?.let {
            when (it) {
                is ProtoValue.Fixed32 -> Float.fromBits(it.bits)
                is ProtoValue.Fixed64 -> Double.fromBits(it.long).toFloat()
                else -> null
            }
        }

    /**
     * Parses a `Geometry` message into its bounding box, or null when the
     * message carries none. `rotation_z` is deliberately dropped: Lens returns
     * an axis-aligned box for vertical Japanese (verified on the live captures
     * — `writing_direction = TOP_TO_BOTTOM` with rotation ~0.000), so the
     * un-rotated extent is what we want. The segmentation polygon
     * (`Geometry.segmentation_polygon`) is not parsed; its bounding box is a
     * superset of the line box and would only blur furigana/main separation.
     */
    private fun parseGeometry(geometry: List<ProtoField>): LensBox? {
        val box = geometry.firstOrNull { it.number == F_GEOMETRY_BOUNDING_BOX }?.messageFields()
            ?: return null
        val cx = box.floatValue(F_BOX_CENTER_X) ?: return null
        val cy = box.floatValue(F_BOX_CENTER_Y) ?: return null
        val w = box.floatValue(F_BOX_WIDTH) ?: return null
        val h = box.floatValue(F_BOX_HEIGHT) ?: return null
        val coordinateType = (box.firstOrNull { it.number == F_BOX_COORDINATE_TYPE }
            ?.value as? ProtoValue.Varint)?.value?.toInt()
        return LensBox(cx, cy, w, h, normalized = coordinateType != COORDINATE_TYPE_IMAGE)
    }

    private fun List<ProtoField>.firstMessage(field: Int): List<ProtoField>? =
        firstOrNull { it.number == field }?.messageFields()

    /** Non-zero `error.error_type` from a `LensOverlayServerResponse`, or null when no error. */
    fun serverErrorType(response: ByteArray): Long? {
        val error = parseFields(response).firstMessage(F_RESP_ERROR) ?: return null
        val type = error.firstOrNull { it.number == F_ERROR_TYPE }?.value as? ProtoValue.Varint
        return if (type != null && type.value != 0L) type.value else null
    }

    /**
     * A `Geometry.bounding_box` (`CenterRotatedBox`): the box centre and extent,
     * either as 0..1 fractions of the image ([normalized]) or in pixels of the
     * uploaded image.
     */
    data class LensBox(
        val centerX: Float,
        val centerY: Float,
        val width: Float,
        val height: Float,
        val normalized: Boolean
    )

    /**
 * One word of a line. Word-level geometry (`Word.geometry`, field 4) is on the
 * wire but deliberately not parsed: furigana cleanup classifies furigana against
 * main text by comparing *line* boxes, so a box per word would be an extra parse
 * on every response for nothing.
 */
    data class LensWord(val text: String, val separator: String)

    data class LensLine(val words: List<LensWord>, val box: LensBox? = null)
    data class LensParagraph(
        val lines: List<LensLine>,
        val writingDirection: Int? = null
    ) {
        /** True when Lens reported this block as vertical (top-to-bottom) text. */
        val isVertical: Boolean get() = writingDirection == WRITING_DIRECTION_TOP_TO_BOTTOM
    }

    /**
     * A paragraph's words joined the way the proto documents: its lines are
     * soft-wrapped continuations and take no separator.
     */
    private fun paragraphText(paragraph: LensParagraph): String =
        paragraph.lines.joinToString("") { line ->
            line.words.joinToString("") { it.text + it.separator }
        }

    /**
     * Extracts `objects_response.text.text_layout` paragraphs from a
     * `LensOverlayServerResponse`, including each line's geometry and each
     * paragraph's writing direction. Unknown/newer fields (e.g. extra paragraph
     * metadata the server adds) are ignored.
     */
    fun parseResponse(response: ByteArray): List<LensParagraph> {
        val objects = parseFields(response).firstMessage(F_RESP_OBJECTS) ?: return emptyList()
        val text = objects.firstMessage(F_OBJECTS_TEXT) ?: return emptyList()
        val layout = text.firstMessage(F_TEXT_LAYOUT) ?: return emptyList()
        return layout.filter { it.number == F_LAYOUT_PARAGRAPHS }.map { paragraph ->
            val pf = paragraph.messageFields()
            val lines = pf
                .filter { it.number == F_PARAGRAPH_LINES }
                .map { line ->
                    val lf = line.messageFields()
                    val words = lf
                        .filter { it.number == F_LINE_WORDS }
                        .map { word ->
                            val wf = word.messageFields()
                            val plain = wf.firstOrNull { it.number == F_WORD_TEXT }?.stringValue() ?: ""
                            val sep = wf.firstOrNull { it.number == F_WORD_SEPARATOR }?.stringValue() ?: ""
                            LensWord(plain, sep)
                        }
                    LensLine(
                        words,
                        lf.firstOrNull { it.number == F_LINE_GEOMETRY }
                            ?.messageFields()?.let { parseGeometry(it) }
                    )
                }
            LensParagraph(
                lines,
                // Absent on some captures (the server only sets it when it has
                // made a judgement), so callers must treat null as "unknown"
                // rather than assuming horizontal.
                (pf.firstOrNull { it.number == F_PARAGRAPH_WRITING_DIRECTION }?.value
                    as? ProtoValue.Varint)?.value?.toInt()
            )
        }
    }

    /**
     * Assembles paragraphs into plain text. A Lens paragraph groups the
     * soft-wrapped *lines* of one text block, so its lines are concatenated
     * (each word already carries its `text_separator`, per the proto's
     * documented single-line join) instead of being separated by a newline —
     * otherwise a sentence wrapping mid-word (e.g. 氷の姫は小さな陽だま /
     * りでとかされたい) comes out broken. Only paragraph boundaries (distinct
     * text blocks) become newlines.
     */
    fun fullText(paragraphs: List<LensParagraph>): String =
        paragraphs.joinToString("\n") { paragraphText(it) }
}
