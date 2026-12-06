package app.mangajisho.ocr

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A rectangle in image coordinates (plain, so the cleanup is JVM-testable). */
data class OcrBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** One recognized text line: the box it came from and its recognized text. */
data class OcrLine(val box: OcrBox, val text: String)

/**
 * Dictionary hooks the [FuriganaCleanup] needs: segmenting a run of kanji into
 * words, and looking up a word's readings. Backed by the app's dictionaries at
 * runtime and by a fake in unit tests. Both are suspend because the real
 * implementation queries hoshidicts.
 */
interface FuriganaDictionary {
    /** Longest-match segmentation of a run of kanji into words, left to right. */
    suspend fun segmentKanjiRun(run: String): List<String>

    /** All known readings (kana) of [word]; empty when unknown. */
    suspend fun readingsOf(word: String): List<String>
}

/**
 * Post-OCR furigana cleanup: the raw OCR lines contain the main text and the
 * small furigana lines next to it. This re-associates the furigana with the
 * kanji it annotates and emits the reading **after** the word in the user's
 * bracket style, giving e.g. `全校(ぜんこう)朝礼(ちょうれい)を`.
 *
 * The reading is taken from the OCR'd furigana (the true reading, which often
 * differs from the dictionary's preferred one, e.g. 人前 → ひとまえ not
 * にんまえ). The dictionary is used only to split one merged furigana string across
 * several kanji words (e.g. `ぜんこうちょうれい` → 全校 + 朝礼) and to know the
 * word boundaries inside a run of kanji.
 *
 * Furigana lines are matched to a main line by the geometry rules in
 * [isFuriganaPair] (kana-only, thinner, adjacent, right/above). A running furigana
 * is routinely detected as a stack of boxes, so those are re-joined where they
 * continue each other ([mergeContiguous]) before the reading is divided across
 * the words it covers.
 *
 * Returns both displayable forms (see [FuriganaSentence]) rather than a bare
 * string: the host shows one of them and always queries the dictionary with
 * [FuriganaSentence.plain].
 */
object FuriganaCleanup {

    private val DIALOGUE_PUNCTUATION = setOf(
        '「', '」', '『', '』', '！', '？', '!', '?', '…', '。', '、', '—', '―', 'ー'
    )

    /**
     * How much of a main-line character's cell a furigana box must cover for that
     * character to count as annotated, when the box's centre test misses it.
     * Low enough to absorb a few pixels of detector jitter, high enough that a
     * box merely grazing its neighbour does not claim it.
     */
    private const val CELL_BITE = 0.25f

    /**
     * Two furigana boxes merge when the gap between them along the reading axis is
     * under this fraction of the shorter box's extent. Fractions, not pixels:
     * selection crops arrive at whatever resolution the screen is.
     */
    private const val MERGE_GAP = 0.5f

    private class Span(val start: Int, val end: Int, val text: String)

    /** A furigana line mapped onto the character range of the main line it annotates. */
    private class PlacedFurigana(val first: Int, val last: Int, val reading: String)

    /**
     * One detected furigana box.
     *
     * [ownBox]/[ownText] are never mutated; [box]/[text] are the merged view. That
     * matters because a merge may have to be undone (see [clean]): if merging had
     * overwritten this box's own text there would be nothing left to fall back to.
     */
    private class FuriganaBox(val ownBox: OcrBox, val ownText: String) {
        /** Boxes merged into this one by [mergeContiguous]. */
        val absorbed = ArrayList<FuriganaBox>(2)

        /** Union geometry of this box and everything absorbed into it. */
        val box: OcrBox
            get() = absorbed.fold(ownBox) { acc, r -> union(acc, r.box) }

        /** This box's reading followed by every reading absorbed into it. */
        val text: String
            get() = absorbed.fold(ownText) { acc, r -> acc + r.text }

        fun absorb(other: FuriganaBox) {
            absorbed.add(other)
        }

        private companion object {
            fun union(a: OcrBox, b: OcrBox): OcrBox = OcrBox(
                min(a.left, b.left),
                min(a.top, b.top),
                max(a.right, b.right),
                max(a.bottom, b.bottom)
            )
        }
    }

    /**
     * Re-associates furigana with its words across [lines].
     *
     * [vertical] picks the reading axis and is the only orientation input: every
     * geometric decision here is a comparison along that axis, so a
     * "which way is the page oriented" flag would only ever be a fallback the
     * caller has already applied.
     */
    suspend fun clean(
        lines: List<OcrLine>,
        vertical: Boolean,
        dictionary: FuriganaDictionary?,
        brackets: FuriganaBrackets = FuriganaBrackets.DEFAULT
    ): FuriganaSentence {
        if (lines.isEmpty()) return FuriganaSentence.plain("")
        val texts = lines.map { it.text }
        val n = lines.size

        // Every (sub, main) geometry verdict, computed once. Classification and
        // association used to each run the whole O(n^2) loop independently, so
        // every pair was classified twice on the hottest path in OCR.
        val pairs = Array(n) { i -> BooleanArray(n) }
        for (i in 0 until n) {
            for (j in 0 until n) {
                if (i != j) pairs[i][j] =
                    isFuriganaPair(lines[i].box, lines[j].box, texts[i], texts[j], vertical)
            }
        }

        // A line is furigana when it is the smaller half of *any* pair. Note this
        // cannot mark a kanji-bearing line (a pair always needs kanji in its
        // main), so furigana and main lines are disjoint and the classification is
        // order-independent.
        val isFurigana = BooleanArray(n)
        for (i in 0 until n) {
            for (j in 0 until n) {
                if (i != j && pairs[i][j]) {
                    isFurigana[i] = true
                    break
                }
            }
        }

        // Associate each furigana line with the closest main line it annotates.
        val assoc = HashMap<Int, MutableList<FuriganaBox>>()
        for (i in 0 until n) {
            if (!isFurigana[i]) continue
            var best = -1
            var bestDistance = Float.MAX_VALUE
            for (j in 0 until n) {
                if (j == i || isFurigana[j] || !pairs[i][j]) continue
                val d = if (vertical) {
                    max(0f, lines[i].box.left - lines[j].box.right.toFloat())
                } else {
                    max(0f, lines[j].box.top - lines[i].box.bottom.toFloat())
                }
                if (d < bestDistance) {
                    bestDistance = d
                    best = j
                }
            }
            if (best >= 0) assoc.getOrPut(best) { mutableListOf() }
                .add(FuriganaBox(lines[i].box, texts[i]))
        }
        // Re-join furigana boxes that continue each other along the reading axis.
        // A furigana spanning several kanji is routinely detected as a stack of
        // separate boxes — `かじょう` + `ち` over 過剰値 in ocr_example_4 — and
        // where that split falls is arbitrary: the trailing box's geometry often
        // overshoots the last character (here it lands on the trailing ASCII
        // dots), so it covers no kanji at all and is silently dropped. As one
        // box the reading is placed once and the dictionary splits it back
        // apart, which is the information we actually have.
        for (j in assoc.keys) mergeContiguous(assoc.getValue(j), vertical, texts[j], lines[j].box)

        val out = ArrayList<FuriganaSentence>(n)
        for (j in 0 until n) {
            if (isFurigana[j]) continue
            val mainText = texts[j]
            val furigana = assoc[j]
            if (!hasKanji(mainText) || furigana.isNullOrEmpty()) {
                out.add(FuriganaSentence.plain(mainText))
                continue
            }
            val box = lines[j].box
            var line = annotateLine(mainText, box, furigana, dictionary, vertical, brackets)
            // A merge is only a guess about where one reading ends and the next
            // begins, so undo it when the dictionary cannot account for the
            // combined text: absorbing a stray box then corrupts a reading that
            // was already right. `かじょう`+`ち` over 過剰値 is explained
            // (ka jou | chi, both real readings) and keeps the merge; a detected
            // `をよ` next to `ぜんこうちょうれい` is not, and gets dropped the way
            // it would have been without merging.
            if (line.orphanMerge && !line.explained) {
                line = annotateLine(mainText, box, unmerged(furigana), dictionary, vertical, brackets)
            }
            out.add(line.sentence)
        }
        return FuriganaSentence.joinLines(out)
    }

    /** One main line's annotated output, plus how much to trust it. */
    private class LineResult(
        val sentence: FuriganaSentence,
        /**
         * True when the line absorbed a furigana box that covered no kanji of its
         * own — a merge made on geometric evidence alone, which is the only kind
         * worth reconsidering when the reading does not add up.
         */
        val orphanMerge: Boolean,
        /** True when every reading the line carries is a real dictionary reading. */
        val explained: Boolean
    )

    /**
     * The original boxes with any merge undone. The leading box is rebuilt from
     * its own geometry and text ([FuriganaBox] keeps those separate from the merged
     * view), so a rejected merge really does place each box as the detector
     * found it rather than re-placing the combined reading a second time.
     */
    private fun unmerged(furiganaBoxes: List<FuriganaBox>): List<FuriganaBox> =
        furiganaBoxes.flatMap { f -> listOf(FuriganaBox(f.ownBox, f.ownText)) + f.absorbed }

    /**
     * Attaches [furiganaBoxes] to [mainText] and returns the annotated sentence.
     *
     * [explained] is reported so the caller can reject a merge the dictionary
     * does not support: a furigana box that covered no kanji of its own was absorbed
     * on geometric evidence alone, and that evidence is only as good as the
     * resulting reading turning out to be real.
     */
    private suspend fun annotateLine(
        mainText: String,
        mainBox: OcrBox,
        furiganaBoxes: List<FuriganaBox>,
        dictionary: FuriganaDictionary?,
        vertical: Boolean,
        brackets: FuriganaBrackets
    ): LineResult {
        // Map each furigana box to the character span it covers first, so the word
        // segmentation below can be restricted to the runs that some furigana
        // actually touches (most lines have furigana over one region only).
        val placed = ArrayList<PlacedFurigana>(furiganaBoxes.size)
        for (f in furiganaBoxes) {
            val idxs = coveredKanji(mainText, mainBox, f.box, vertical)
            if (idxs.isEmpty()) continue
            val reading = toHiragana(f.text)
            placed.add(PlacedFurigana(idxs.min(), idxs.max(), reading))
        }
        if (placed.isEmpty()) {
            return LineResult(FuriganaSentence.plain(mainText), false, true)
        }
        val spans = wordSpans(mainText, dictionary, placed.map { it.first..it.last })
        val wordReadings = HashMap<Int, String>()
        var explained = true
        for (furiganaHit in placed.sortedBy { it.first }) {
            val covered = spans.indices.filter {
                !(spans[it].end <= furiganaHit.first || spans[it].start > furiganaHit.last)
            }
            if (covered.isEmpty()) continue
            // One covered word: the whole furigana belongs to it, no splitting.
            if (covered.size == 1) {
                val only = covered[0]
                wordReadings[only] = wordReadings.getOrDefault(only, "") + furiganaHit.reading
                continue
            }
            // Several words under one furigana box. Hand it to the DP whatever
            // their sizes: single-kanji words still carry readings in any real
            // dictionary, so `しんぱく` splits 心拍 from 拍 even when the
            // segmenter only ever produced one character per word.
            val split = splitReading(covered.map { spans[it].text }, furiganaHit.reading, dictionary)
            val lastCovered = covered.last()
            val placedChars = split.parts.sumOf { it.length }
            val leftover = furiganaHit.reading.length - placedChars
            val next = lastCovered + 1
            // Furigana the DP could not place belongs to the word immediately after:
            // `かじょうち` detected over 度過剰 keeps ち for the 値 that follows.
            val handOff = leftover > 0 && next < spans.size &&
                    !wordReadings.containsKey(next) &&
                    spans[next].start == spans[lastCovered].end

            // **Do not trust a split nothing corroborates, and never drop kana.**
            //
            // Every slice the DP handed to a word must be one the dictionary
            // explains (exactly, or as a sub-part of a reading the recognizer
            // truncated). When one is unexplained the boundaries are the DP's
            // invention and the furigana box itself is the better answer: attach the
            // whole reading to the last covered word, the one placement the
            // geometry is certain about. That is what keeps 四皇(よんこう) from
            // becoming 四(よ)皇(んこう) (四 does read よ, but 皇 has no んこう),
            // and it covers the no-dictionary case where nothing can match.
            //
            // The second half is what produced 間(ま)違い for まちが over [間][違]:
            // the DP placed the one kana it knew (ま), called the rest spare, and
            // had nowhere to put ち - a reading both mangled and incomplete. Any
            // unplaceable leftover collapses the same way.
            if (!split.allExplained || (leftover > 0 && !handOff)) {
                explained = false
                wordReadings[lastCovered] =
                    wordReadings.getOrDefault(lastCovered, "") + furiganaHit.reading
                continue
            }
            covered.forEachIndexed { k, wi ->
                val part = split.parts[k]
                if (part.isNotEmpty()) {
                    wordReadings[wi] = wordReadings.getOrDefault(wi, "") + part
                }
            }
            if (handOff) {
                wordReadings[next] = furiganaHit.reading.takeLast(leftover)
            }
        }
        val sentence = annotate(mainText, spans, wordReadings, brackets)
        // Only an *orphan* merge is worth reconsidering: one where an absorbed box
        // sat over no kanji of its own, which is exactly the case merging exists
        // to rescue. Merging boxes that each cover kanji (per-character furigana over
        // 番外, say) is unambiguously an improvement and is kept even when the
        // dictionary cannot fully explain the result — rejecting it there would
        // give back 番(ばん)外(がい)編 instead of 番外(ばんがい)編.
        val orphan = furiganaBoxes.any { f ->
            f.absorbed.any { coveredKanji(mainText, mainBox, it.ownBox, vertical).isEmpty() }
        }
        return LineResult(sentence, orphan, explained)
    }

    /**
     * Renders [mainText] with `reading` appended after each annotated word, and
     * builds the [FuriganaSentence] index maps in the same pass so the two
     * forms can never drift apart.
     */
    private fun annotate(
        mainText: String,
        spans: List<Span>,
        wordReadings: Map<Int, String>,
        brackets: FuriganaBrackets
    ): FuriganaSentence {
        val byStart = spans.withIndex()
            .filter { wordReadings.containsKey(it.index) }
            .associateBy({ it.value.start }, { it })
        val annotated = StringBuilder(mainText.length + wordReadings.size * 8)
        val forward = ArrayList<Int>(annotated.capacity())
        val furigana = ArrayList<IntRange>(wordReadings.size)
        var plainPos = 0
        var i = 0
        // One entry per annotated offset, `0..annotated.length`: the loop below
        // appends the mapping of each character as it is emitted (so offset 0 is
        // mapped by the first character's own append), and the trailing append
        // maps the end offset. A leading `forward += 0` used to be added here as
        // well, which shifted every entry by one and made
        // `annotatedIndexOf`/`annotatedSpanFor` point into the readings.
        while (i < mainText.length) {
            val indexed = byStart[i]
            if (indexed != null) {
                val span = indexed.value
                // The word comes first, then its reading: 全校(ぜんこう).
                for (c in span.text) {
                    forward += plainPos
                    annotated.append(c)
                    plainPos++
                }
                val wordStart = plainPos - span.text.length
                val wrapped = brackets.wrap(wordReadings.getValue(indexed.index))
                // Everything inside the reading (brackets included) points at the
                // word start, so tapping the kana anchors on the kanji.
                repeat(wrapped.length) { forward += wordStart }
                furigana += (annotated.length until annotated.length + wrapped.length)
                annotated.append(wrapped)
                i = span.end
            } else {
                forward += plainPos
                annotated.append(mainText[i])
                plainPos++
                i++
            }
        }
        forward += plainPos
        return FuriganaSentence.of(
            annotated = annotated.toString(),
            plain = mainText,
            furiganaRanges = furigana,
            plainOfAnnotated = forward
        )
    }

    /**
     * Divides one merged [reading] across [words], returning one entry per word
     * (empty when that word gets no furigana).
     *
     * This is a small dynamic program over (word index × position in the furigana),
     * scored by:
     * - 0  — the word's reading *contains* the slice (see `explains`);
     * - 1  — the word is left uncovered (its furigana was missed by detection);
     * - 3  — the slice is not explained by any dictionary reading (a guess);
     * - plus one per unconsumed trailing character.
     *
     * A plain left-to-right assignment handles the well-formed case (`しんぱく…`
     * → 4/4/5/1), but when detection drops a furigana fragment the concatenated furigana
     * is too short to cover every word it overlaps — 度過剰値 with `かじょうち`
     * (the `ど` over 度 was never detected). Greedy slicing produced
     * `(かじ)度(じょう)過剰`; scoring a skipped word cheaper than a wrong slice
     * yields `度(かじょう)過剰(ち)値` instead, which is both shorter and correct.
     */
    private suspend fun splitReading(
        words: List<String>,
        reading: String,
        dictionary: FuriganaDictionary?
    ): ReadingSplit {
        val n = words.size
        val length = reading.length
        val readings = Array(n) { i ->
            if (dictionary == null) emptyList()
            else dictionary.readingsOf(words[i]).map { toHiragana(it) }.filter { it.isNotEmpty() }
                .distinct()
        }

        // The recognizer routinely drops a kana from furigana (ちょうれい -> ょうれい,
        // まちがう -> まちが), so demanding an exact match is too strict to judge
        // a slice by - it throws away correct splits. A slice counts as explained
        // when one of the dictionary's own readings *contains* it, which tolerates
        // a truncated reading while still rejecting a slice the dictionary has
        // never heard of.
        //
        // The reverse direction must not be allowed: a slice that merely *starts
        // with* a reading is not evidence. `よんこう` starts with 四's `よん`, and
        // accepting that placed 四(よんこう) instead of the box's own answer
        // 四皇(よんこう).
        fun explains(slice: String, readings: List<String>): Boolean =
            slice.isNotEmpty() && readings.any { it.contains(slice) }
        if (n == 1) {
            // Nothing to divide. Whether the caller may trust the single slice
            // still depends on it being a real reading.
            val only = listOf(reading)
            return ReadingSplit(only, listOf(readings[0]), explains(only[0], readings[0]))
        }

        // Characters covered by words[i]..n-1, for the proportional estimate.
        val suffixChars = IntArray(n + 1)
        for (i in n - 1 downTo 0) suffixChars[i] = suffixChars[i + 1] + words[i].length

        val memo = IntArray((n + 1) * (length + 1)) { -1 }
        val chosen = IntArray((n + 1) * (length + 1))

        fun solve(i: Int, p: Int): Int {
            if (i == n) return length - p
            val key = i * (length + 1) + p
            if (memo[key] >= 0) return memo[key]
            var best = Int.MAX_VALUE
            var bestLen = 0
            val remaining = length - p
            val candidates = LinkedHashSet<Int>()
            candidates.add(0)
            if (remaining > 0) {
                for (r in readings[i]) if (r.length <= remaining) candidates.add(r.length)
                val total = suffixChars[i]
                if (total > 0) {
                    val estimate = (remaining * words[i].length + total / 2) / total
                    candidates.add(estimate.coerceIn(1, remaining))
                }
                candidates.add(remaining)
            }
            for (take in candidates) {
                val slice = if (take == 0) "" else reading.substring(p, p + take)
                val cost = when {
                    take == 0 -> 1
                    explains(slice, readings[i]) -> 0
                    else -> 3
                }
                val total = cost + solve(i + 1, p + take)
                if (total < best) {
                    best = total
                    bestLen = take
                }
            }
            memo[key] = best
            chosen[key] = bestLen
            return best
        }

        solve(0, 0)
        val parts = ArrayList<String>(n)
        var i = 0
        var p = 0
        while (i < n) {
            val take = chosen[i * (length + 1) + p]
            parts.add(if (take == 0) "" else reading.substring(p, p + take))
            p += take
            i++
        }
        val allExplained = parts.indices.all { i ->
            // An empty slice is a word the furigana did not cover, which is fine.
            parts[i].isEmpty() || explains(parts[i], readings[i])
        }
        return ReadingSplit(parts, readings.toList(), allExplained)
    }

    /**
     * Result of [splitReading].
     *
     * [allExplained] is what the caller acts on: true when every slice the DP
     * handed to a word is explained by that word's known readings, i.e. the
     * dictionary corroborates the whole division rather than part of it.
     */
    private class ReadingSplit(
        val parts: List<String>,
        /** Known readings per word, kept so callers can re-check without a lookup. */
        val readings: List<List<String>>,
        val allExplained: Boolean
    )

    /**
     * Words annotatable in [text]: each maximal kanji run segmented into words.
     * Runs that no furigana in [touched] overlaps are left whole, which avoids a
     * dictionary lookup for regions that cannot be annotated anyway.
     */
    private suspend fun wordSpans(
        text: String,
        dictionary: FuriganaDictionary?,
        touched: List<IntRange>
    ): List<Span> {
        val spans = ArrayList<Span>()
        var i = 0
        while (i < text.length) {
            if (!isKanji(text[i])) {
                i++
                continue
            }
            var j = i
            while (j < text.length && isKanji(text[j])) j++
            val run = text.substring(i, j)
            val needed = touched.any { it.first < j && it.last >= i }
            val words = if (!needed) {
                listOf(run)
            } else {
                dictionary?.segmentKanjiRun(run)
                    ?.filter { it.isNotEmpty() }
                    ?.takeIf { it.isNotEmpty() }
                    ?: listOf(run)
            }
            var off = i
            for (w in words) {
                spans.add(Span(off, off + w.length, w))
                off += w.length
            }
            i = j
        }
        return spans
    }

    /**
     * Collapses [furiganaBoxes] (one main line's worth) in place so boxes that abut or
     * overlap along the reading axis become a single box spanning both.
     *
     * The gap allowance is relative to the boxes themselves rather than a fixed
     * pixel count, because screen-resolution crops are arbitrarily larger than the
     * scan-resolution crops the demo was tuned on. Two boxes separated by less than
     * half of the shorter one's extent read as one furigana run; anything wider is
     * treated as two separate words' readings and left alone for the DP to split.
     *
     * [mainText]/[mainBox] are the annotated line and are used for one guard:
     * a merge only happens when the main-line characters *between* the two boxes
     * are kanji. A furigana run continues over kanji; a kana character in between
     * means these are two separate things, and merging them corrupts both. That
     * guard is what stops a spurious box over a trailing particle (a detected
     * `をよ` sitting next to a real reading) from being glued onto it.
     */
    private fun mergeContiguous(
        furiganaBoxes: MutableList<FuriganaBox>,
        vertical: Boolean,
        mainText: String,
        mainBox: OcrBox
    ) {
        if (furiganaBoxes.size < 2) return
        furiganaBoxes.sortBy { if (vertical) it.box.top else it.box.left }
        var write = 0
        for (read in 1 until furiganaBoxes.size) {
            val cur = furiganaBoxes[read]
            val prev = furiganaBoxes[write]
            val prevLen =
                if (vertical) prev.box.bottom - prev.box.top else prev.box.right - prev.box.left
            val curLen =
                if (vertical) cur.box.bottom - cur.box.top else cur.box.right - cur.box.left
            val gap = if (vertical) cur.box.top - prev.box.bottom else cur.box.left - prev.box.right
            val continues =
                gap <= max(2f, min(prevLen, curLen) * MERGE_GAP) &&
                        onlyKanjiBetween(
                            mainText,
                            mainBox,
                            if (vertical) prev.box.bottom else prev.box.right,
                            if (vertical) cur.box.top else cur.box.left,
                            vertical
                        )
            if (continues) {
                prev.absorb(cur)
            } else {
                write++
                furiganaBoxes[write] = cur
            }
        }
        while (furiganaBoxes.size > write + 1) furiganaBoxes.removeAt(furiganaBoxes.size - 1)
    }

    /** True when every main-line character between [from] and [to] is kanji. */
    private fun onlyKanjiBetween(
        mainText: String,
        mainBox: OcrBox,
        from: Int,
        to: Int,
        vertical: Boolean
    ): Boolean {
        val n = mainText.length
        if (n == 0 || to <= from) return true
        val a0 = if (vertical) mainBox.top.toFloat() else mainBox.left.toFloat()
        val a1 = if (vertical) mainBox.bottom.toFloat() else mainBox.right.toFloat()
        val pitch = (a1 - a0) / n
        if (pitch <= 0f) return true
        for (i in 0 until n) {
            val centre = a0 + (i + 0.5f) * pitch
            if (centre < from || centre > to) continue
            if (!isKanji(mainText[i])) return false
        }
        return true
    }

    /**
     * Kanji character indices of [mainText] that the furigana box [furiganaBox] sits
     * over.
     *
     * A character counts as covered when its centre lies inside the box, or
     * when the box takes a real bite out of the character's cell. The second
     * clause matters because the two boxes come from different detector
     * passes and their edges do not line up: in `ocr_example_4` the furigana
     * `かじょう` is shifted a few pixels low, and a pure centre test drops the
     * `過` it plainly covers (and then loses `ち` entirely, since its box lands
     * on the trailing ASCII dots). Anchoring on the box instead of guessing
     * keeps the geometry honest; the dictionary then decides the split.
     */
    private fun coveredKanji(
        mainText: String,
        mainBox: OcrBox,
        furiganaBox: OcrBox,
        vertical: Boolean
    ): List<Int> {
        val n = mainText.length
        if (n == 0) return emptyList()
        val a0 = if (vertical) mainBox.top.toFloat() else mainBox.left.toFloat()
        val a1 = if (vertical) mainBox.bottom.toFloat() else mainBox.right.toFloat()
        val length = a1 - a0
        if (length <= 0f) return emptyList()
        val f0 = if (vertical) furiganaBox.top.toFloat() else furiganaBox.left.toFloat()
        val f1 = if (vertical) furiganaBox.bottom.toFloat() else furiganaBox.right.toFloat()
        val pitch = length / n
        val idxs = ArrayList<Int>()
        for (i in 0 until n) {
            if (!isKanji(mainText[i])) continue
            val cellStart = a0 + i * pitch
            val centre = cellStart + pitch / 2f
            val bite = min(cellStart + pitch, f1) - max(cellStart, f0)
            if (centre in f0..f1 || bite >= pitch * CELL_BITE) idxs.add(i)
        }
        if (idxs.isEmpty()) {
            val kanji = (0 until n).filter { isKanji(mainText[it]) }
            if (kanji.isNotEmpty()) {
                val mid = (f0 + f1) / 2f
                val best = kanji.minByOrNull { abs(a0 + (it + 0.5f) * pitch - mid) }!!
                if (abs(a0 + (best + 0.5f) * pitch - mid) < pitch) idxs.add(best)
            }
        }
        return idxs
    }

    /**
     * Port of the PP-OCRv6 manga demo's `is_furigana_pair`: a kana-only line that
     * is thinner than, adjacent to (right for vertical / above for horizontal)
     * and overlapping a kanji-containing main line.
     */
    private fun isFuriganaPair(
        sub: OcrBox,
        main: OcrBox,
        subText: String,
        mainText: String,
        vertical: Boolean
    ): Boolean {
        val tSub = subText.trim()
        val tMain = mainText.trim()
        if (tSub.isEmpty() || tMain.isEmpty()) return false
        if (tSub == tMain) return false
        if (hasKanji(tSub)) return false
        if (tSub.any { it in DIALOGUE_PUNCTUATION }) return false
        if (tSub.length > 24) return false
        if (!hasKanji(tMain)) return false
        val subW = (sub.right - sub.left).toFloat()
        val subH = (sub.bottom - sub.top).toFloat()
        val mainW = (main.right - main.left).toFloat()
        val mainH = (main.bottom - main.top).toFloat()
        if (min(subW, subH) > min(mainW, mainH) * 0.70f) return false
        if (max(subW, subH) > max(mainW, mainH) * 1.05f) return false
        if (tSub.length >= 3) {
            if (max(subW, subH) / tSub.length >= max(
                    mainW,
                    mainH
                ) / tMain.length * 0.85f
            ) return false
        }
        val prox = min(16f, max(8f, min(mainW, mainH) * 0.35f))
        return if (vertical) {
            if ((sub.left + sub.right) / 2f <= (main.left + main.right) / 2f) return false
            val overlap = max(0f, (min(sub.bottom, main.bottom) - max(sub.top, main.top)).toFloat())
            if (overlap / max(0.001f, min(subH, mainH)) < 0.05f) return false
            max(0f, sub.left - main.right.toFloat()) <= prox
        } else {
            if ((sub.top + sub.bottom) / 2f >= (main.top + main.bottom) / 2f) return false
            val overlap = max(0f, (min(sub.right, main.right) - max(sub.left, main.left)).toFloat())
            if (overlap / max(0.001f, min(subW, mainW)) < 0.05f) return false
            max(0f, main.top - sub.bottom.toFloat()) <= prox
        }
    }

    /**
     * Removes furigana annotations written in [brackets] and returns the plain
     * main text.
     *
     * **Only a fallback.** Anything produced by [clean] must be stripped with
     * [FuriganaSentence.plain] instead, which is exact. This is pattern
     * matching on text the app can no longer vouch for — the user's own edits —
     * and the Japanese quotation pairs are ordinary dialogue punctuation, so
     * with those brackets a genuine `「そう」` is indistinguishable from a
     * reading. Used because a miss is a no-op (`if (!text.contains(open)) return
     * text`) rather than a wrong lookup.
     */
    fun stripAnnotations(
        text: String,
        brackets: FuriganaBrackets = FuriganaBrackets.DEFAULT
    ): String {
        val open = brackets.open
        if (open.isEmpty() || !text.contains(open)) return text
        val close = brackets.close
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text.startsWith(open, i)) {
                val after = i + open.length
                val closeAt = text.indexOf(close, after)
                if (closeAt > after) {
                    val inner = text.substring(after, closeAt)
                    if (inner.isNotEmpty() && inner.all { isKana(it) }) {
                        i = closeAt + close.length
                        continue
                    }
                }
            }
            sb.append(text[i])
            i++
        }
        return sb.toString()
    }

    private fun hasKanji(text: String): Boolean = text.any { isKanji(it) }

    private fun isKanji(ch: Char): Boolean {
        val c = ch.code
        return (c in 0x4E00..0x9FFF) || (c in 0x3400..0x4DBF) || (c in 0xF900..0xFAFF)
    }

    private fun isKana(ch: Char): Boolean {
        val c = ch.code
        return (c in 0x3040..0x309F) || (c in 0x30A0..0x30FF) ||
                (c in 0x31F0..0x31FF) || (c in 0xFF66..0xFF9F)
    }

    /** Katakana -> hiragana, for both full-width and half-width forms. */
    private fun toHiragana(text: String): String {
        if (text.none { isKatakana(it) }) return text
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val c = ch.code
            sb.append(
                when {
                    c in 0x30A1..0x30F6 -> (c - 0x60).toChar()
                    c in 0xFF66..0xFF9D -> (c - 0xFF66 + 0x3041).toChar()
                    // Half-width voiced marks combine with the preceding kana.
                    c == 0xFF9E || c == 0xFF9F ->
                        if (sb.isNotEmpty()) {
                            sb.setCharAt(
                                sb.length - 1,
                                (sb[sb.length - 1].code + 1).toChar()
                            )
                            continue
                        } else ch

                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    private fun isKatakana(ch: Char): Boolean {
        val c = ch.code
        return (c in 0x30A1..0x30F6) || (c in 0xFF66..0xFF9F)
    }
}
