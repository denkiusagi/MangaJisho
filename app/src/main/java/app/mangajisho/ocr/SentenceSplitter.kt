package app.mangajisho.ocr

/**
 * Splits a passage of Japanese text into sentence ranges — the unit the popup
 * reads and the Anki `{sentence}` marker receives when the OCR passage spans
 * several sentences.
 *
 * Japanese sentences end at 。！？ (and their ASCII twins), with …/‥ runs and
 * the double marks ‼ ⁉ treated as one terminator. A run of closing quotes or
 * brackets that immediately follows a terminator belongs to the sentence, so
 * `「そうよ。」` ends after 」. Manga dialogue frequently omits the period — a
 * passage with no terminator at all is one sentence, which for a balloon is
 * simply the truth: it is one utterance.
 *
 * Purely a text-level rule: no dictionary, no tokenizer. Ranges index the
 * exact input string (they are used to slice both its plain and its annotated
 * forms), are ascending, non-overlapping, and cover it fully.
 */
object SentenceSplitter {

    /** Characters that end a sentence. 、 is a clause comma, deliberately not here. */
    private val TERMINATORS = setOf(
        '。', '！', '？', '!', '?', '.', '‼', '⁉', '‥', '…'
    )

    /**
     * Closing quotes/brackets that may trail a terminator; `「そうよ。」` ends
     * after the 」, and a `…」」` run closes with both brackets.
     */
    private val CLOSERS = setOf(
        '」', '』', '）', ')', '】', '］', ']', '｝', '}', '》', '〉', '”', '’', '"', '\''
    )

    /**
     * Sentence ranges of [text] as `IntRange`s (inclusive both ends, since a
     * slice needs [last] anyway). Empty input yields no sentences.
     */
    fun split(text: String): List<IntRange> {
        if (text.isEmpty()) return emptyList()
        val ranges = ArrayList<IntRange>(4)
        var start = 0
        var i = 0
        fun isTerminatorRun(index: Int): Boolean =
            index < text.length && text[index] in TERMINATORS
        while (i < text.length) {
            if (isTerminatorRun(i)) {
                // Extend over trailing closers (a terminator followed by 」…).
                var end = i
                while (end + 1 < text.length &&
                    (text[end + 1] in TERMINATORS || text[end + 1] in CLOSERS)
                ) {
                    end++
                }
                ranges.add(start..end)
                start = end + 1
                i = start
            } else {
                i++
            }
        }
        if (start < text.length) {
            ranges.add(start..text.length - 1)
        } else if (ranges.isEmpty()) {
            // Degenerate: the whole text was one terminator run.
            ranges.add(0..text.length - 1)
        }
        return ranges
    }

    /**
     * Index of the sentence containing [offset], or the last one when [offset]
     * is past the end, 0 when there are no sentences.
     */
    fun sentenceIndexAt(ranges: List<IntRange>, offset: Int): Int {
        if (ranges.isEmpty()) return 0
        ranges.forEachIndexed { i, r -> if (offset in r) return i }
        return ranges.lastIndex
    }
}
