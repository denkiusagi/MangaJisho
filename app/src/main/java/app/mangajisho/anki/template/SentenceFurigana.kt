package app.mangajisho.anki.template

import app.mangajisho.dictionary.JapaneseText
import de.manhhao.hoshi.LookupResult

/**
 * Sentence furigana for the `{sentence-furigana}` / `{sentence-furigana-plain}`
 * markers — a port of Yomitan's scanning-parser path (`backend.js`
 * `_textParseScanning` + `anki-note-builder.js` `createFuriganaHtml` /
 * `createFuriganaPlain`).
 *
 * Yomitan tokenizes the cloze sentence with dictionary lookups (longest match
 * at each offset, deinflected), distributes each hit's reading over the
 * matched surface with `distributeFuriganaInflected`, and merges consecutive
 * misses into ungrouped plain segments. Previously this app left
 * `media.textFurigana` empty, so `hasMedia "textFurigana"` was always false
 * and the markers fell back to the plain sentence (no furigana) — while
 * Yomitan showed furigana. Populating the entries fixes that; the template itself
 * was already a verbatim copy and needed no change.
 */
data class SentenceToken(
    /** Surface slice of the sentence. */
    val surface: String,
    /** Dictionary form of the matched headword ("" when ungrouped). */
    val term: String,
    /** Dictionary reading of the matched headword ("" when ungrouped). */
    val reading: String
)

/**
 * Segments sentences via a prefix-lookup function (hoshidicts only matches
 * prefixes, so callers pass `{ dictionaryManager.lookup(it, 1).firstOrNull() }`).
 * Full-sentence token lists are cached (keyed by sentence) so the duplicate
 * probe can share one segmentation across all entries of a lookup.
 */
class SentenceFuriganaResolver(
    private val lookupPrefix: suspend (String) -> LookupResult?
) {
    private val cache = LinkedHashMap<String, List<SentenceToken>>()

    suspend fun tokens(sentence: String): List<SentenceToken> {
        cache[sentence]?.let { return it }
        val out = segment(sentence)
        if (cache.size >= 16) cache.remove(cache.keys.first())
        cache[sentence] = out
        return out
    }

    private suspend fun segment(sentence: String): List<SentenceToken> {
        val out = mutableListOf<SentenceToken>()
        val ungrouped = StringBuilder()
        var i = 0
        while (i < sentence.length) {
            val cp = sentence.codePointAt(i)
            val charLen = Character.charCount(cp)
            val character = sentence.substring(i, i + charLen)
            val hit = runCatching { lookupPrefix(sentence.substring(i)) }.getOrNull()
            val matched = hit?.matched.orEmpty()
            // Yomitan parity: a single non-Japanese character never counts as a
            // dictionary hit (it falls through to the ungrouped segment).
            val useDict = hit != null && matched.isNotEmpty() &&
                (matched.length != character.length || JapaneseText.isCodePointJapanese(cp))
            if (useDict) {
                if (ungrouped.isNotEmpty()) {
                    out.add(SentenceToken(ungrouped.toString(), "", ""))
                    ungrouped.clear()
                }
                val term = hit.term.expression.ifEmpty { matched }
                out.add(SentenceToken(matched, term, hit.term.reading))
                i += matched.length
            } else {
                ungrouped.append(character)
                i += charLen
            }
        }
        if (ungrouped.isNotEmpty()) out.add(SentenceToken(ungrouped.toString(), "", ""))
        return out
    }
}

/** Reading modes Yomitan pre-renders per sentence (null = dictionary reading as-is). */
val SENTENCE_READING_MODES: List<String?> = listOf(null, "hiragana", "katakana")

private fun convertSentenceReading(reading: String, readingMode: String?): String = when (readingMode) {
    "hiragana" -> JapaneseText.convertKatakanaToHiragana(reading)
    "katakana" -> JapaneseText.convertHiraganaToKatakana(reading)
    else -> reading
}

/**
 * Per-segment reading with the note headword override (port of Yomitan's
 * `getReading`: when a segment's text equals the card's term, the card's
 * reading wins).
 */
private fun segmentReading(
    text: String,
    reading: String,
    readingMode: String?,
    overrideTerm: String,
    overrideReading: String
): String {
    val base = if (overrideTerm.isNotEmpty() && overrideReading.isNotEmpty() && text == overrideTerm) {
        overrideReading
    } else {
        reading
    }
    return convertSentenceReading(base, readingMode)
}

private fun tokenSegments(
    token: SentenceToken,
    readingMode: String?,
    overrideTerm: String,
    overrideReading: String
): List<JapaneseText.FuriganaSegment> {
    if (token.term.isEmpty()) return listOf(JapaneseText.FuriganaSegment(token.surface, ""))
    return JapaneseText.distributeFuriganaInflected(token.term, token.reading, token.surface).map { seg ->
        seg.copy(reading = segmentReading(seg.text, seg.reading, readingMode, overrideTerm, overrideReading))
    }
}

/** Port of Yomitan's `createFuriganaHtml` (no escaping — verbatim parity). */
fun renderSentenceFuriganaHtml(
    tokens: List<SentenceToken>,
    readingMode: String?,
    overrideTerm: String,
    overrideReading: String
): String = buildString {
    tokens.forEach { token ->
        append("<span class=\"term\">")
        tokenSegments(token, readingMode, overrideTerm, overrideReading).forEach { seg ->
            if (seg.reading.isNotEmpty()) {
                append("<ruby>").append(seg.text).append("<rt>").append(seg.reading).append("</rt></ruby>")
            } else {
                append(seg.text)
            }
        }
        append("</span>")
    }
}

/**
 * Port of Yomitan's `createFuriganaPlain` (`text[reading]`) — the segment
 * stream is joined by the shared [formatFuriganaPlain] so `{sentence-furigana-plain}`
 * and `{furigana-plain}` render identically, with the space boundaries Anki's
 * `{{furigana:}}` filter needs to keep ruby bases free of preceding kana.
 */
fun renderSentenceFuriganaPlain(
    tokens: List<SentenceToken>,
    readingMode: String?,
    overrideTerm: String,
    overrideReading: String
): String {
    val segments = tokens.flatMap { tokenSegments(it, readingMode, overrideTerm, overrideReading) }
    return formatFuriganaPlain(segments)
}

/**
 * Builds the `media.textFurigana` entries the engine's `hasMedia`/`getMedia`
 * resolve (one per reading mode). Empty when segmentation fails — the
 * markers then fall back to the plain sentence, as before.
 */
suspend fun buildSentenceFuriganaEntries(
    sentence: String,
    overrideTerm: String,
    overrideReading: String,
    resolver: SentenceFuriganaResolver
): List<Map<String, Any?>> {
    if (sentence.isEmpty()) return emptyList()
    return runCatching {
        val tokens = resolver.tokens(sentence)
        SENTENCE_READING_MODES.map { mode ->
            mapOf<String, Any?>(
                "text" to sentence,
                "readingMode" to mode,
                "furiganaHtml" to renderSentenceFuriganaHtml(tokens, mode, overrideTerm, overrideReading),
                "furiganaPlain" to renderSentenceFuriganaPlain(tokens, mode, overrideTerm, overrideReading)
            )
        }
    }.getOrDefault(emptyList())
}
