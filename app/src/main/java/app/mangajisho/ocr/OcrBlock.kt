package app.mangajisho.ocr

/**
 * One text block (a speech balloon, a narration box, a free caption): the unit
 * a multi-block page is read in. A block's lines are its detected lines in
 * reading order (vertical text: columns right-to-left, each top-to-bottom), so
 * joining them yields the passage a reader would voice — not the line-broken
 * fragments the detector emits.
 *
 * [box] is the union of the line boxes, i.e. the text's bounding box — not the
 * balloon outline. Blocks come from proximity clustering (the same grouping the
 * reading order has always used), not from a bubble-detection model.
 *
 * [furigana] is the per-block furigana-cleanup output, or null when the run
 * produced no readings (detection off, no furigana, or cleanup failure).
 */
data class OcrBlock(
    val box: OcrBox,
    val lines: List<OcrLine>,
    /** The block's lines stitched together the way [stitchOcrLines] joins. */
    val text: String,
    val furigana: FuriganaSentence? = null
) {
    /** Bare text the dictionary is queried with; [text] when never annotated. */
    val plainText: String get() = furigana?.plain ?: text
}

/**
 * Groups recognized lines into blocks (balloons) by the same proximity rule
 * the manga reading order uses — [DbPostProcess.groupItemsIntoBlocks] over the
 * line boxes — so every line source (shared detector, PP-OCRv6 Manga's own
 * detection, Google Lens geometry) gets identical block units with no engine
 * changes.
 *
 * Unlike the flat reading order, grouping merges **across directions**: a
 * balloon's furigana is horizontal over vertical kanji columns, and a block
 * that excluded it would hand the per-block furigana cleanup a main text with
 * its readings amputated. The bubble wall still separates neighbouring
 * balloons, which is what the units are for.
 *
 * Returns the line groups in reading order; lines within a group are ordered
 * exactly as the flat reading order would order their boxes. Returns [lines]
 * as a single group when detection produced no geometry to group by (a
 * whole-image engine) — the caller decides what no-blocks means for it.
 */
fun groupOcrLinesIntoBlocks(
    lines: List<OcrLine>,
    pagePortrait: Boolean
): List<List<OcrLine>> =
    DbPostProcess.groupItemsIntoBlocks(
        lines,
        boxOf = { it.box.toDbBox() },
        pagePortrait = pagePortrait,
        requireSameDirection = false
    ).blocks

internal fun OcrBox.toDbBox(): DbPostProcess.Box =
    DbPostProcess.Box(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), 1f)
