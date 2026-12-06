package app.mangajisho

import app.mangajisho.ocr.FuriganaSentence
import app.mangajisho.ocr.OcrLine
import app.mangajisho.ocr.SentenceSplitter
import app.mangajisho.ocr.DbPostProcess
import app.mangajisho.ocr.groupOcrLinesIntoBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The block units behind multi-balloon OCR: proximity grouping (the block
 * structure the reading order always computed but used to flatten away),
 * sentence splitting within a block, and the sentence slices the popup field
 * shows.
 */
class OcrBlocksTest {

    private fun box(left: Int, top: Int, right: Int, bottom: Int) = DbPostProcess.Box(
        left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), 1f
    )

    // ------------------------------------------------------------------
    // Grouping: block structure + flat-order equivalence
    // ------------------------------------------------------------------

    @Test
    fun distantBubblesFormSeparateBlocks() {
        // Two vertical columns far apart (two balloons, one line each).
        val boxes = listOf(box(900, 100, 940, 500), box(100, 100, 140, 500))
        val page = DbPostProcess.groupMangaBlocks(boxes, pagePortrait = true)
        assertEquals(2, page.blocks.size)
        // Vertical page: right column (higher x) reads first.
        assertEquals(900f, page.blocks[0].minX, 0.001f)
        assertEquals(100f, page.blocks[1].minX, 0.001f)
        assertEquals(100f, page.blocks[0].minY, 0.001f)
        assertEquals(500f, page.blocks[0].maxY, 0.001f)
    }

    @Test
    fun multiLineBalloonIsOneBlockWithUnionBounds() {
        // Three stacked lines close together: one balloon.
        val boxes = listOf(
            box(100, 100, 300, 140),
            box(100, 150, 300, 190),
            box(100, 200, 300, 240)
        )
        val page = DbPostProcess.groupMangaBlocks(boxes, pagePortrait = true)
        assertEquals(1, page.blocks.size)
        val block = page.blocks[0]
        assertEquals(3, block.lines.size)
        assertEquals(100f, block.minY, 0.001f)
        assertEquals(240f, block.maxY, 0.001f)
    }

    @Test
    fun flatReadingOrderEqualsConcatenatedBlocks() {
        // A mixed page: two vertical balloons + a horizontal caption. The
        // refactor must not move a single box.
        val boxes = listOf(
            box(700, 100, 740, 500),
            box(700, 520, 740, 800),
            box(400, 100, 440, 400),
            box(100, 100, 300, 130),
            box(100, 140, 300, 170)
        )
        val flat = DbPostProcess.sortMangaReadingOrder(boxes, pagePortrait = true)
        val grouped = DbPostProcess.groupMangaBlocks(boxes, pagePortrait = true)
        assertEquals(flat, grouped.blocks.flatMap { it.lines })
    }

    /** Regression: the refactored flat order is byte-identical to the old one. */
    @Test
    fun sortMangaReadingOrderOutputIsUnchangedByTheRefactor() {
        // Vertical page: columns right-to-left, each top-to-bottom, blocks in
        // page bands.
        val boxes = listOf(
            box(100, 100, 120, 140),   // left bubble, line 1
            box(100, 150, 120, 190),   // left bubble, line 2
            box(800, 100, 820, 140),   // right bubble, line 1
            box(800, 150, 820, 190)    // right bubble, line 2
        )
        val flat = DbPostProcess.sortMangaReadingOrder(boxes, pagePortrait = true)
        // Vertical: right bubble first (800s), then left (100s); within each,
        // top-to-bottom.
        assertEquals(
            listOf(800, 800, 100, 100),
            flat.map { it.left.toInt() }
        )
        assertEquals(
            listOf(100, 150, 100, 150),
            flat.map { it.top.toInt() }
        )
    }

    @Test
    fun ocrLinesGroupWithIdentityPreserved() {
        val lineA = OcrLine(app.mangajisho.ocr.OcrBox(800, 100, 820, 190), "右")
        val lineB = OcrLine(app.mangajisho.ocr.OcrBox(100, 100, 120, 190), "左")
        val groups = groupOcrLinesIntoBlocks(listOf(lineA, lineB), pagePortrait = true)
        assertEquals(2, groups.size)
        // Same instances, reading order: right (A) first.
        assertEquals(listOf(lineA), groups[0])
        assertEquals(listOf(lineB), groups[1])
    }

    @Test
    fun singleLineIsOneBlockWithoutRegression() {
        val line = OcrLine(app.mangajisho.ocr.OcrBox(10, 10, 60, 200), "一")
        val groups = groupOcrLinesIntoBlocks(listOf(line), pagePortrait = true)
        assertEquals(1, groups.size)
        assertEquals(line, groups[0][0])
    }

    /** Furigana over a vertical column is horizontal: the block must span both. */
    @Test
    fun horizontalFuriganaJoinsItsVerticalColumn() {
        // Vertical main column (tall, thin) with a horizontal furigana beside it
        // — the standard vertical-text layout.
        val main = OcrLine(app.mangajisho.ocr.OcrBox(500, 100, 540, 500), "人前では")
        val furigana = OcrLine(app.mangajisho.ocr.OcrBox(455, 150, 497, 166), "ひとまえ")
        val groups = groupOcrLinesIntoBlocks(listOf(main, furigana), pagePortrait = true)
        assertEquals(1, groups.size)
        // Both lines in the one block, so the per-block cleanup can pair them.
        assertEquals(2, groups[0].size)
    }

    /** The wider cross-direction reach still never bridges a far neighbour. */
    @Test
    fun aFarHorizontalLineStaysItsOwnBlock() {
        val main = OcrLine(app.mangajisho.ocr.OcrBox(500, 100, 540, 500), "人前では")
        // SFX / another balloon's text: 40px away, far past any furigana gap.
        val other = OcrLine(app.mangajisho.ocr.OcrBox(400, 150, 440, 170), "ドンドン")
        val groups = groupOcrLinesIntoBlocks(listOf(main, other), pagePortrait = true)
        assertEquals(2, groups.size)
    }

    // ------------------------------------------------------------------
    // Sentence splitting
    // ------------------------------------------------------------------

    @Test
    fun terminatorsSplitAndStayAttached() {
        val text = "そうよ。行こうか！"
        assertEquals(listOf(0..3, 4..8), SentenceSplitter.split(text))
        assertEquals("そうよ。", text.substring(SentenceSplitter.split(text)[0]))
        assertEquals("行こうか！", text.substring(SentenceSplitter.split(text)[1]))
    }

    @Test
    fun closingBracketsAfterATerminatorBelongToTheSentence() {
        val text = "「そうよ。」と彼女は言った。"
        val ranges = SentenceSplitter.split(text)
        assertEquals(2, ranges.size)
        assertEquals("「そうよ。」", text.substring(ranges[0]))
        assertEquals("と彼女は言った。", text.substring(ranges[1]))
    }

    @Test
    fun anEllipsisRunIsOneTerminator() {
        val text = "まさか……うそだ"
        val ranges = SentenceSplitter.split(text)
        assertEquals(2, ranges.size)
        assertEquals("まさか……", text.substring(ranges[0]))
        assertEquals("うそだ", text.substring(ranges[1]))
    }

    /** Manga dialogue often has no period at all: the balloon is one utterance. */
    @Test
    fun aPassageWithoutTerminatorsIsOneSentence() {
        val text = "そんなことあるか"
        assertEquals(listOf(0..(text.length - 1)), SentenceSplitter.split(text))
    }

    @Test
    fun rangesCoverTheWholeTextAndDoNotOverlap() {
        val text = "一つ目。二つ目?三つ目」四つ目"
        val ranges = SentenceSplitter.split(text)
        assertEquals(text.length, ranges.sumOf { it.count() })
        ranges.zipWithNext { a, b ->
            assertTrue(b.first > a.last)
        }
        assertEquals(text, ranges.joinToString("") { text.substring(it) })
    }

    @Test
    fun sentenceIndexAtFindsTheContainingSentence() {
        val text = "一つ目。二つ目。三つ目。"
        val ranges = SentenceSplitter.split(text)
        assertEquals(0, SentenceSplitter.sentenceIndexAt(ranges, 0))
        assertEquals(0, SentenceSplitter.sentenceIndexAt(ranges, 3))
        assertEquals(1, SentenceSplitter.sentenceIndexAt(ranges, 4))
        assertEquals(2, SentenceSplitter.sentenceIndexAt(ranges, 8))
        assertEquals(2, SentenceSplitter.sentenceIndexAt(ranges, 99))
    }

    @Test
    fun emptyTextHasNoSentences() {
        assertTrue(SentenceSplitter.split("").isEmpty())
    }

    // ------------------------------------------------------------------
    // Sentence slices (the popup's read unit)
    // ------------------------------------------------------------------

    @Test
    fun sliceOfAPlainSentenceIsIdentity() {
        val sentence = FuriganaSentence.plain("一つ目。二つ目。")
        val slice = FuriganaSentence.slice(sentence, 4, 8)
        assertEquals("二つ目。", slice.plain)
        assertEquals("二つ目。", slice.annotated)
        assertEquals(0, slice.annotatedIndexOf(0))
        assertEquals(3, slice.annotatedIndexOf(3))
    }

    @Test
    fun sliceKeepsTheReadingsInsideIt() {
        val built = buildAnnotated(
            "全校" to "ぜんこう",
            "朝礼" to "ちょうれい",
            "を始める。" to null,
            "それから。" to null
        )
        // Second sentence starts at plain index 9 ("それから。").
        val slice = FuriganaSentence.slice(built, 9, 14)
        assertEquals("それから。", slice.plain)
        assertEquals("それから。", slice.annotated)
        assertEquals(false, slice.hasFurigana)
        // Anchors re-based: plain 0..4 -> annotated 0..4.
        assertEquals(0, slice.annotatedIndexOf(0))
        assertEquals(4, slice.annotatedIndexOf(4))
    }

    @Test
    fun sliceWithinAnAnnotatedSentenceMapsAnchorsBack() {
        val built = buildAnnotated(
            "全校" to "ぜんこう",
            "朝礼を始める。" to null
        )
        // Slice from the very start through the end: everything preserved.
        val whole = FuriganaSentence.slice(built, 0, built.plain.length)
        assertEquals(built.annotated, whole.annotated)
        assertEquals(built.plain, whole.plain)
        assertEquals(
            built.furiganaRanges.map { it.toList() },
            whole.furiganaRanges.map { it.toList() }
        )
        // A word with a reading keeps its span extension in the slice.
        val span = whole.annotatedSpanFor(0, 2)
        assertEquals("全校(ぜんこう)", whole.annotated.substring(span))
    }

    /**
     * Builds a sentence the way [app.mangajisho.ocr.FuriganaCleanup.annotate]
     * does: readings appended after each annotated word, one plain-offset
     * entry per **annotated** character (reading offsets map to the word
     * start — the convention `FuriganaSentence.of` documents), brackets
     * inside the furigana range.
     */
    private fun buildAnnotated(vararg parts: Pair<String, String?>): FuriganaSentence {
        val annotated = StringBuilder()
        val plain = StringBuilder()
        val forward = ArrayList<Int>()
        val furigana = ArrayList<IntRange>()
        for ((text, reading) in parts) {
            val wordStart = plain.length
            for (c in text) {
                forward += plain.length
                plain.append(c)
                annotated.append(c)
            }
            if (reading != null) {
                val furiganaStart = annotated.length
                annotated.append('(').append(reading).append(')')
                repeat(reading.length + 2) { forward += wordStart }
                furigana += furiganaStart..(annotated.length - 1)
            }
        }
        forward += plain.length
        return FuriganaSentence.of(annotated.toString(), plain.toString(), furigana, forward)
    }
}
