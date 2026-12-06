package app.mangajisho.ocr

/**
 * One OCR passage in both of its displayable forms — the main text with its
 * furigana attached ([annotated], e.g. `全校(ぜんこう)朝礼(ちょうれい)を`) and
 * the bare main text ([plain], `全校朝礼を`) — plus enough bookkeeping to move a
 * character index between them.
 *
 * Why this exists instead of a `stripAnnotations` regex: the brackets are
 * user-selectable and several of them (`「」`, `『』`, `〔〕`) are ordinary
 * Japanese dialogue punctuation, so pattern-stripping real text would silently
 * delete `「そう」` along with our readings. The mappings are built while the
 * annotated string is assembled, so removing a reading is exact.
 *
 * Offsets inside an inserted reading map to the **word start** in the other
 * form: tapping the kana over 全校 anchors the lookup on 全校 rather than on a
 * position that only exists in the annotated string.
 */
class FuriganaSentence internal constructor(
    /** Main text with readings attached after each annotated word. */
    val annotated: String,
    /** Main text only — this is what the dictionary engine is queried with. */
    val plain: String,
    /** Offsets of the inserted readings, in [annotated] coordinates. */
    val furiganaRanges: List<IntRange>,
    /** For each [annotated] offset (`0..annotated.length`), the [plain] offset. */
    private val plainOfAnnotated: IntArray,
    /** For each [plain] offset (`0..plain.length`), the [annotated] offset. */
    private val annotatedOfPlain: IntArray
) {
    /** True when at least one reading was attached. */
    val hasFurigana: Boolean get() = furiganaRanges.isNotEmpty()

    /** The form to display for the given furigana visibility. */
    fun text(showFurigana: Boolean): String = if (showFurigana) annotated else plain

    /** [annotatedIndex] expressed in [plain] coordinates (clamped). */
    fun plainIndexOf(annotatedIndex: Int): Int =
        plainOfAnnotated[annotatedIndex.coerceIn(0, plainOfAnnotated.size - 1)]

    /** [plainIndex] expressed in [annotated] coordinates (clamped). */
    fun annotatedIndexOf(plainIndex: Int): Int =
        annotatedOfPlain[plainIndex.coerceIn(0, annotatedOfPlain.size - 1)]

    /**
     * Display span for the plain-text word `[plainStart, plainEnd)`.
     *
     * Extended over any reading that directly follows the word, so a highlight
     * covers the whole kanji+reading unit (`全校(ぜんこう)`) instead of stopping
     * between the kanji and its kana. Because [furiganaRanges] is ascending, a word
     * run with readings on several words cascades across all of them.
     */
    fun annotatedSpanFor(plainStart: Int, plainEnd: Int): IntRange {
        val start = annotatedIndexOf(plainStart)
        var end = annotatedIndexOf(plainEnd)
        for (r in furiganaRanges) {
            if (r.first in start..end) end = maxOf(end, r.last + 1)
        }
        return start until end
    }

    companion object {
        /** Both forms are the same string; used when nothing was annotated. */
        fun plain(text: String): FuriganaSentence = FuriganaSentence(
            annotated = text,
            plain = text,
            furiganaRanges = emptyList(),
            plainOfAnnotated = identity(text.length),
            annotatedOfPlain = identity(text.length)
        )
        /**
         * Builds a sentence from a one-way annotated→plain map (one entry per
         * annotated offset, `0..annotated.length`), deriving the reverse by
         * inversion.
         *
         * Every offset inside a reading maps back to the **word start**, so a
         * plain offset is first reached by the word's own first character (which
         * is emitted before its reading). "First wins" therefore makes
         * [annotatedIndexOf] land on that real character rather than on a kana
         * of the reading that follows it, so `annotatedSpanFor` covers exactly
         * the kanji it was asked about plus the reading that annotates it.
         */
        fun of(
            annotated: String,
            plain: String,
            furiganaRanges: List<IntRange>,
            plainOfAnnotated: List<Int>
        ): FuriganaSentence {
            val forward = plainOfAnnotated.toIntArray()
            val inverse = IntArray(plain.length + 1) { -1 }
            for (a in forward.indices) {
                val p = forward[a]
                if (p in 0..plain.length && inverse[p] < 0) inverse[p] = a
            }
            return FuriganaSentence(annotated, plain, furiganaRanges, forward, inverse)
        }

        /**
         * Concatenates per-line sentences with [separator] into one passage,
         * re-basing every index map onto the joined string so the offsets a
         * host gets back refer to the text it actually shows.
         */
        fun join(parts: List<FuriganaSentence>, separator: String = " "): FuriganaSentence {
            if (parts.isEmpty()) return plain("")
            if (parts.size == 1) return parts[0]
            val annotated = StringBuilder()
            val plain = StringBuilder()
            val forward = ArrayList<Int>()
            val furigana = ArrayList<IntRange>()
            parts.forEachIndexed { i, part ->
                if (i > 0) {
                    annotated.append(separator)
                    plain.append(separator)
                    // The separator is one-for-one in both forms, so its first
                    // character is where it starts in `plain` too.
                    repeat(separator.length) {
                        forward += plain.length - 1
                    }
                }
                val annotatedBase = annotated.length
                val plainBase = plain.length
                annotated.append(part.annotated)
                plain.append(part.plain)
                for (a in 0 until part.annotated.length) {
                    forward += plainBase + part.plainIndexOf(a)
                }
                for (r in part.furiganaRanges) {
                    furigana += (r.first + annotatedBase)..(r.last + annotatedBase)
                }
            }
            forward += plain.length
            return of(annotated.toString(), plain.toString(), furigana, forward)
        }

        private fun identity(length: Int): IntArray = IntArray(length + 1) { it }

        /**
         * Joins per-line sentences the way [stitchOcrLines] joins raw lines: no
         * separator at all between ordinary lines, and a single space only where
         * the previous line ended on sentence punctuation.
         *
         * This is what makes the cleaned text identical to the un-cleaned one.
         * The cleanup used to join with a blanket space, which showed up as
         * `人前では やめてって` where the recognised text had no space at all —
         * and for Japanese, where a line break is not a word break, that space
         * breaks the popup's dictionary lookup of a word spanning the boundary.
         */
        fun joinLines(parts: List<FuriganaSentence>): FuriganaSentence {
            if (parts.size < 2) return parts.firstOrNull() ?: plain("")
            return join(parts) { i, _ ->
                if (parts[i - 1].plain.lastOrNull() in STITCH_PUNCTUATION) " " else ""
            }
        }

        private fun join(
            parts: List<FuriganaSentence>,
            separatorAt: (index: Int, part: FuriganaSentence) -> String
        ): FuriganaSentence {
            if (parts.isEmpty()) return plain("")
            if (parts.size == 1) return parts[0]
            val annotated = StringBuilder()
            val plain = StringBuilder()
            val forward = ArrayList<Int>()
            val furigana = ArrayList<IntRange>()
            parts.forEachIndexed { i, part ->
                if (i > 0) {
                    val separator = separatorAt(i, part)
                    annotated.append(separator)
                    plain.append(separator)
                    // The separator is one-for-one in both forms, so its first
                    // character is where it starts in `plain` too.
                    repeat(separator.length) {
                        forward += plain.length - 1
                    }
                }
                val annotatedBase = annotated.length
                val plainBase = plain.length
                annotated.append(part.annotated)
                plain.append(part.plain)
                for (a in 0 until part.annotated.length) {
                    forward += plainBase + part.plainIndexOf(a)
                }
                for (r in part.furiganaRanges) {
                    furigana += (r.first + annotatedBase)..(r.last + annotatedBase)
                }
            }
            forward += plain.length
            return of(annotated.toString(), plain.toString(), furigana, forward)
        }

        /**
         * The sub-passage `[plainStart, plainEndExclusive)` of [sentence] in
         * both of its forms, with every index map re-based onto the slice —
         * the popup's sentence unit shows one sentence of a longer block while
         * the host keeps anchors in block coordinates ([app.mangajisho.overlay.OcrSelectionView]
         * adds [plainStart] back to the anchors a slice reports).
         *
         * A boundary that cuts through a word+reading unit maps the reading's
         * offsets to the clamped word start, the same "first wins" convention
         * [of] builds the inverse map with.
         */
        fun slice(
            sentence: FuriganaSentence,
            plainStart: Int,
            plainEndExclusive: Int
        ): FuriganaSentence {
            val s = plainStart.coerceIn(0, sentence.plain.length)
            val e = plainEndExclusive.coerceIn(s, sentence.plain.length)
            val annotatedStart = sentence.annotatedIndexOf(s)
            val annotatedEnd = sentence.annotatedIndexOf(e)
            val annotated = sentence.annotated.substring(annotatedStart, annotatedEnd)
            val plain = sentence.plain.substring(s, e)
            val forward = IntArray(annotated.length + 1) { i ->
                if (i < annotated.length) {
                    (sentence.plainIndexOf(annotatedStart + i) - s).coerceIn(0, plain.length)
                } else {
                    plain.length
                }
            }
            val furigana = sentence.furiganaRanges
                .filter { it.first >= annotatedStart && it.last < annotatedEnd }
                .map { (it.first - annotatedStart)..(it.last - annotatedStart) }
            return of(annotated, plain, furigana, forward.toList())
        }
    }
}