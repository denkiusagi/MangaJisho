package app.mangajisho

import app.mangajisho.ocr.LensProto
import app.mangajisho.ocr.OcrBox
import app.mangajisho.ocr.OcrTextPostprocessor
import app.mangajisho.ocr.lensIsVertical
import app.mangajisho.ocr.lensLines
import app.mangajisho.ocr.stitchOcrLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Geometry handling for the Google Lens engine, pinned against the same
 * captured live responses [LensOcrTest] uses.
 *
 * These matter because furigana cleanup is *entirely* geometry-driven: without
 * line boxes, `FuriganaCleanup` never ran for Lens and the popup's kana toggle
 * was permanently unavailable for it.
 *
 * `lens_resp_golden.bin` is the response to a 99x178 upload, so its normalized
 * boxes are scaled by exactly those dimensions below.
 */
class LensGeometryTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/ocr/$name")!!.use { it.readBytes() }

    /** The image the golden response was captured from. */
    private val goldenWidth = 99
    private val goldenHeight = 178

    private fun golden() = LensProto.parseResponse(resource("lens_resp_golden.bin"))

    @Test
    fun parsesLineAndWordGeometryFromTheLiveResponse() {
        val paragraphs = golden()
        assertEquals(3, paragraphs.size)

        // First paragraph of the capture: a single line, 'すなお'.
        val box = paragraphs[0].lines[0].box
        assertNotNull("line geometry missing from the live response", box)
        assertEquals(0.8788f, box!!.centerX, 1e-4f)
        assertEquals(0.2022f, box.centerY, 1e-4f)
        assertEquals(0.101f, box.width, 1e-4f)
        assertEquals(0.236f, box.height, 1e-4f)
        assertTrue("boxes should be 0..1 fractions", box.normalized)

        // Word-level geometry is deliberately not parsed: furigana cleanup works
        // from line boxes, so a box per word would be a wasted parse.
        assertEquals(1, paragraphs[0].lines[0].words.size)
        assertTrue(paragraphs.all { p -> p.lines.all { l -> l.box != null } })
    }

    @Test
    fun parsesWritingDirectionAndKnowsWhenItIsAbsent() {
        // The manga capture: Lens stated vertical for all three blocks.
        val manga = golden()
        assertTrue(manga.all { it.writingDirection == LensProto.WRITING_DIRECTION_TOP_TO_BOTTOM })
        assertTrue(lensIsVertical(manga) == true)

        // The cropped-photo captures omit the field entirely, so the caller has
        // to fall back to its own heuristic rather than read "horizontal".
        val crops = LensProto.parseResponse(resource("lens_crop1_resp.bin"))
        assertTrue(crops.all { it.writingDirection == null })
        assertNull(lensIsVertical(crops))

        assertNull(lensIsVertical(emptyList()))
    }

    @Test
    fun denormalizesLineBoxesOntoTheOriginalBitmap() {
        val lines = lensLines(golden(), goldenWidth, goldenHeight)
        assertEquals(3, lines.size)
        assertEquals("すなお", lines[0].text)

        // cx=0.8788 w=0.101 -> x in [0.8283, 0.9293]; cy=0.2022 h=0.236 ->
        // y in [0.0842, 0.3202], scaled by the 99x178 upload.
        assertEquals(OcrBox(left = 82, top = 15, right = 92, bottom = 57), lines[0].box)
        // A tall, narrow box: vertical text, which is what we expect of manga.
        assertTrue(
            "vertical line box should be taller than wide",
            lines[0].box.height() > lines[0].box.width()
        )

        for (line in lines) {
            assertTrue(line.box.left >= 0 && line.box.top >= 0)
            assertTrue(line.box.right <= goldenWidth && line.box.bottom <= goldenHeight)
            assertTrue("inverted x extent", line.box.right >= line.box.left)
            assertTrue("inverted y extent", line.box.bottom >= line.box.top)
        }
    }

    /**
     * A normalized box is a fraction of the *uploaded* image, and the upload may
     * have been downscaled, so its size must not depend on what was sent —
     * otherwise a large selection would come back with every box offset.
     */
    @Test
    fun normalizedBoxesIgnoreTheUploadedDimensions() {
        val original = lensLines(golden(), 990, 1780)
        // What a downscale to 1600px-long-side would have sent for that bitmap.
        val downscaled = lensLines(golden(), 990, 1780, sentWidth = 1600, sentHeight = 1000)
        assertEquals(original, downscaled)
    }

    /**
     * Pixel-unit boxes are in the *sent* image's units, so they do need
     * rescaling — and are exercised here through a hand-built layout, since
     * every live capture so far has been normalized.
     */
    @Test
    fun pixelBoxesAreRescaledFromTheUploadedImage() {
        val half = LensProto.LensBox(50f, 50f, 20f, 20f, normalized = false)
        val paragraph = LensProto.LensParagraph(
            lines = listOf(LensProto.LensLine(listOf(LensProto.LensWord("猫", "")), half))
        )
        // Sent at 100x100, original is 200x200: everything doubles.
        val lines = lensLines(listOf(paragraph), 200, 200, sentWidth = 100, sentHeight = 100)
        assertEquals(OcrBox(left = 80, top = 80, right = 120, bottom = 120), lines[0].box)
    }

    /**
     * Lines, not paragraphs. This is the case that decides the whole mapping: a Lens
     * paragraph can hold a word *and* its reading, and only per-line geometry keeps
     * them separable.
     */
    @Test
    fun furiganaInsideOneParagraphKeepsItsOwnLine() {
        val paragraph = LensProto.LensParagraph(
            lines = listOf(
                lineBox("しず", 0.477f, 0.716f, 0.042f, 0.059f),
                lineBox("かえ", 0.478f, 0.872f, 0.043f, 0.055f),
                lineBox("なんだか静まり返って", 0.401f, 0.746f, 0.101f, 0.518f),
                lineBox("べっせかい み", 0.320f, 0.608f, 0.053f, 0.249f)
            ),
            writingDirection = LensProto.WRITING_DIRECTION_TOP_TO_BOTTOM
        )
        val lines = lensLines(listOf(paragraph), 623, 1263)

        assertEquals("each Lens line must stay its own OcrLine", 4, lines.size)
        assertEquals(
            listOf("しず", "かえ", "なんだか静まり返って", "べっせかい み"),
            lines.map { it.text })
        // The furigana boxes are small and sit beside the tall main column: the exact
        // shape isFuriganaPair looks for. Collapsing these four into one union box
        // produced 'しずかえなんだか静まり返ってべっせかい み' with nothing to pair.
        for (furigana in listOf(lines[0], lines[1])) {
            assertTrue("furigana should be narrow", furigana.box.right - furigana.box.left < 50)
            assertTrue("furigana should sit right of its word", furigana.box.left >= lines[2].box.right - 4)
        }
        // べっせかい み reads the *next* column (別世界に見えた, a later paragraph),
        // so it belongs beside that one rather than beside line2.
        assertTrue("furigana reads a later column", lines[3].box.right <= lines[2].box.left + 4)
        assertTrue("main column should be tall", lines[2].box.bottom - lines[2].box.top > 500)
        // Distinct boxes: this is what lets the cleanup classify furigana vs main.
        assertEquals(4, lines.map { it.box }.distinct().size)
    }

    /** Every line keeps its own box, never a paragraph-wide union. */
    @Test
    fun eachLineKeepsItsOwnBox() {
        val crop1 = LensProto.parseResponse(resource("lens_crop1_resp.bin"))
        val lines = lensLines(crop1, goldenWidth, goldenHeight)
        assertEquals(2, lines.size)
        assertEquals("氷の姫は小さな陽だま", lines[0].text)
        assertEquals("りでとかされたい", lines[1].text)
        assertTrue("two lines must not share a box", lines[0].box != lines[1].box)
        // Distinct boxes stacked down the page, i.e. genuinely different.
        assertTrue(lines[1].box.top > lines[0].box.top)
    }

    /**
     * Furigana must stay separable from its word. A paragraph is expected to hold
     * one text block, so a word and its reading in the *same* paragraph would be
     * merged into a single box — the one shape the furigana cleanup cannot use. This
     * pins the boxes for that case as distinct inputs, which is what a live manga
     * response has to produce for furigana to be found at all.
     */
    @Test
    fun aWordAndItsReadingRemainDistinctBoxes() {
        val paragraph = LensProto.LensParagraph(
            lines = listOf(
                // Vertical manga: the word, then its furigana to the right, the two
                // sharing the same y-range.
                lineBox("全校", 0.30f, 0.50f, 0.08f, 0.30f),
                lineBox("ぜんこう", 0.42f, 0.50f, 0.05f, 0.24f)
            ),
            writingDirection = LensProto.WRITING_DIRECTION_TOP_TO_BOTTOM
        )
        val boxes = paragraph.lines.mapNotNull { it.box }
        assertEquals(2, boxes.size)
        val word = boxes[0]
        val furigana = boxes[1]
        // Furigana sits to the right of its word and shares its y-range: exactly the
        // geometry isFuriganaPair looks for.
        assertTrue(
            "furigana must be right of the word",
            word.centerX + word.width / 2 <= furigana.centerX - furigana.width / 2
        )
        assertTrue("furigana must be thinner than the word", furigana.height < word.height)
        assertTrue(
            "furigana and word must share the reading axis",
            kotlin.math.abs(word.centerY - furigana.centerY) < word.height
        )
    }

    /** Sequential lines that merely abut must not be read as one another. */
    @Test
    fun stackedLinesKeepDistinctBoxes() {
        val paragraph = LensProto.LensParagraph(
            lines = listOf(
                lineBox("上段", 0.20f, 0.10f, 0.05f, 0.20f),
                lineBox("下段", 0.20f, 0.40f, 0.05f, 0.20f)
            )
        )
        val boxes = paragraph.lines.mapNotNull { it.box }
        assertEquals(2, boxes.size)
        assertTrue(
            "stacked lines must not overlap",
            boxes[0].centerY + boxes[0].height / 2 <= boxes[1].centerY - boxes[1].height / 2
        )
    }

    /**
     * Without geometry there is nothing to box, and the engine must degrade to
     * the whole-image path rather than fabricate full-image boxes — those would
     * make every line look like it spans the page, and furigana detection would pair
     * unrelated lines.
     */
    @Test
    fun paragraphsWithoutGeometryProduceNoLines() {
        val noGeometry = LensProto.LensParagraph(
            lines = listOf(LensProto.LensLine(listOf(LensProto.LensWord("猫", "")), null))
        )
        assertTrue(lensLines(listOf(noGeometry), 100, 100).isEmpty())
        assertTrue(
            lensLines(
                golden().map { it.copy(lines = it.lines.map { l -> l.copy(box = null) }) },
                100,
                100
            ).isEmpty()
        )
        // Empty response and a text-less paragraph are equally unboxable.
        assertTrue(lensLines(emptyList(), 100, 100).isEmpty())
        assertTrue(
            lensLines(
                listOf(
                    LensProto.LensParagraph(
                        listOf(
                            LensProto.LensLine(
                                listOf(
                                    LensProto.LensWord(
                                        "  ",
                                        ""
                                    )
                                ), null
                            )
                        )
                    )
                ),
                100,
                100
            ).isEmpty()
        )
    }

    /** A degenerate box that rounds inward must not invert its own extent. */
    @Test
    fun degenerateBoxesStayOrderedAndInsideTheImage() {
        val tiny = LensProto.LensBox(0.0004f, 0.0004f, 0f, 0f, normalized = true)
        val paragraph = LensProto.LensParagraph(
            lines = listOf(LensProto.LensLine(listOf(LensProto.LensWord("猫", "")), tiny))
        )
        val box = lensLines(listOf(paragraph), 50, 50)[0].box
        assertTrue(box.right >= box.left)
        assertTrue(box.bottom >= box.top)
        assertTrue(box.right <= 50 && box.bottom <= 50)

        // A box overhanging the edge is clamped to the image, not to the page.
        val overhang = LensProto.LensBox(1.2f, 1.2f, 0.5f, 0.5f, normalized = true)
        val clipped = LensProto.LensParagraph(
            lines = listOf(LensProto.LensLine(listOf(LensProto.LensWord("猫", "")), overhang))
        )
        val cbox = lensLines(listOf(clipped), 50, 50)[0].box
        assertEquals(50, cbox.right)
        assertEquals(50, cbox.bottom)
        assertTrue(cbox.left < cbox.right && cbox.top < cbox.bottom)
    }

    /**
     * The per-line text must stitch back to exactly what the whole-image path
     * produced. This is the claim that makes emitting lines safe: the manager
     * joins them with newlines and runs [stitchOcrLines] over the result, which
     * must reconstruct `fullText`.
     */
    @Test
    fun lineTextStitchesBackToTheWholeImageText() {
        val postprocessor = OcrTextPostprocessor()
        for (golden in listOf(
            "lens_resp_golden.bin",
            "lens_crop1_resp.bin",
            "lens_crop2_resp.bin"
        )) {
            val paragraphs = LensProto.parseResponse(resource(golden))
            val perLine = lensLines(
                paragraphs,
                goldenWidth,
                goldenHeight,
                postprocess = postprocessor::postprocess
            )
                .joinToString("\n") { it.text }
            assertEquals(
                "per-line text did not stitch back for $golden",
                stitchOcrLines(postprocessor.postprocess(LensProto.fullText(paragraphs))),
                stitchOcrLines(perLine)
            )
        }
    }

    /**
     * Lens puts a word separator *inside* furigana strings — `べっせかい み` carries
     * the readings of 別世界 and 見 — and the furigana cleanup's dynamic program
     * cannot divide a string containing a space, so the whole run collapsed onto
     * the last word. The per-line postprocessor drops a space next to Japanese
     * script, which is what makes the split possible.
     */
    @Test
    fun furiganaSeparatorsAreStrippedBeforeTheyCanBreakASplit() {
        val paragraph = LensProto.LensParagraph(
            lines = listOf(separatorFuriganaLine()),
            writingDirection = LensProto.WRITING_DIRECTION_TOP_TO_BOTTOM
        )
        val postprocessor = OcrTextPostprocessor()
        val lines =
            lensLines(listOf(paragraph), 623, 1263, postprocess = postprocessor::postprocess)
        assertEquals(1, lines.size)
        assertEquals("べっせかいみ", lines[0].text)
        assertTrue("no space may survive next to kana", lines[0].text.none { it.isWhitespace() })
    }

    /** The default (no postprocessor) keeps the raw separator, so tests can see it. */
    @Test
    fun rawSeparatorIsVisibleWithoutPostprocessing() {
        val lines =
            lensLines(listOf(LensProto.LensParagraph(listOf(separatorFuriganaLine()))), 623, 1263)
        assertEquals("べっせかい み", lines[0].text)
    }

    private fun separatorFuriganaLine() = LensProto.LensLine(
        words = listOf(LensProto.LensWord("べっせかい", " "), LensProto.LensWord("み", "")),
        box = LensProto.LensBox(0.320f, 0.608f, 0.053f, 0.249f, normalized = true)
    )

    private fun OcrBox.width() = right - left
    private fun OcrBox.height() = bottom - top

    /** A one-word line with a normalized geometry box, as Lens would return it. */
    private fun lineBox(
        text: String,
        centerX: Float,
        centerY: Float,
        width: Float,
        height: Float
    ) = LensProto.LensLine(
        words = listOf(LensProto.LensWord(text, "")),
        box = LensProto.LensBox(centerX, centerY, width, height, normalized = true)
    )
}
